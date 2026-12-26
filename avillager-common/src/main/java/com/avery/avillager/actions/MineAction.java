package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BlockRegion.BlockCoord;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.PluginConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Random;

/**
 * 選區逐格挖掘任務（慢速擬真模式）：
 * - 生存模式：自動從背包挑選最佳工具、依破壞速度等待 tick、扣耐久、收掉落物進背包。
 * - 創造模式：不消耗工具耐久，快速清理選區目標方塊。
 */
public class MineAction implements BotTask {

    private static final double MINE_REACH = 4.5;
    private static final double TELEPORT_THRESHOLD = 16.0;
    private static final int STUCK_TELEPORT_TICKS = 60;
    private static final int SAVE_EVERY_BLOCKS = 8;

    private final PluginConfig config;
    private final VersionAdapter adapter;
    private final BotManager botManager;
    private final BlockRegion region;
    private final @Nullable Material targetFilter;
    private final List<BlockCoord> queue;
    private final Random random = new Random();

    private int index = 0;
    private int minedCount = 0;
    private int stuckTicks = 0;
    private int remainingBreakTicks = -1;
    private int swingTimer = 0;
    private int currentToolSlot = -1;
    private ItemStack currentToolItem = null;
    private boolean warnedLowDurability = false;
    private boolean warnedUnloadedChunk = false;

    public MineAction(
            PluginConfig config,
            VersionAdapter adapter,
            BotManager botManager,
            BlockRegion region,
            @Nullable Material targetFilter
    ) {
        this.config = config;
        this.adapter = adapter;
        this.botManager = botManager;
        this.region = region;
        this.targetFilter = targetFilter;
        this.queue = region.toTopDownCoords();
    }

    @Override
    public void start(BotInstance bot) {
        this.index = 0;
        this.minedCount = 0;
        resetBlockState();
    }

    @Override
    public void tick(BotInstance bot) {
        Villager villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (villager == null || owner == null || !owner.isOnline()) {
            bot.setPaused(true);
            return;
        }

        World world = Bukkit.getWorld(region.getWorldUuid());
        if (world == null) {
            owner.sendMessage(Component.text("選區所在世界已卸載，已停止挖掘任務。", NamedTextColor.RED));
            bot.setTask(null);
            return;
        }

        Block targetBlock = findNextTargetBlock(world, owner);
        if (targetBlock == null) {
            if (index >= queue.size()) {
                adapter.setMainHandItem(villager, null);
                owner.sendMessage(Component.text(
                        "挖掘任務完成！共挖掘 " + minedCount + " 個方塊。",
                        NamedTextColor.GREEN
                ));
                botManager.saveAll();
                bot.setTask(null);
            }
            return;
        }

        Location blockCenter = targetBlock.getLocation().add(0.5, 0.5, 0.5);
        if (!villager.getWorld().equals(world)) {
            villager.teleport(findSafeStandLocation(blockCenter));
            return;
        }

        double distSq = villager.getLocation().distanceSquared(blockCenter);
        if (distSq > MINE_REACH * MINE_REACH) {
            stuckTicks++;
            if (distSq > TELEPORT_THRESHOLD * TELEPORT_THRESHOLD || stuckTicks >= STUCK_TELEPORT_TICKS) {
                villager.teleport(findSafeStandLocation(blockCenter));
                stuckTicks = 0;
            } else {
                villager.getPathfinder().moveTo(blockCenter, 1.15);
            }
            return;
        }

        stuckTicks = 0;
        villager.getPathfinder().stopPathfinding();

        if (remainingBreakTicks < 0) {
            beginMiningBlock(bot, villager, owner, targetBlock);
            if (remainingBreakTicks < 0) {
                index++;
                return;
            }
        }

        if (swingTimer <= 0) {
            villager.swingMainHand();
            swingTimer = 6;
        } else {
            swingTimer--;
        }

        remainingBreakTicks--;
        if (remainingBreakTicks <= 0) {
            finishMiningBlock(bot, villager, owner, targetBlock, world);
            index++;
            resetBlockState();
        }
    }

    private Block findNextTargetBlock(World world, Player owner) {
        while (index < queue.size()) {
            BlockCoord coord = queue.get(index);
            int chunkX = coord.x() >> 4;
            int chunkZ = coord.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                if (!warnedUnloadedChunk) {
                    owner.sendMessage(Component.text("目標區塊未載入，挖掘任務暫停等待中。", NamedTextColor.YELLOW));
                    warnedUnloadedChunk = true;
                }
                return null;
            }
            warnedUnloadedChunk = false;

            Block block = world.getBlockAt(coord.x(), coord.y(), coord.z());
            Material type = block.getType();
            if (type.isAir() || block.isLiquid()) {
                index++;
                continue;
            }
            if (targetFilter != null && type != targetFilter) {
                index++;
                continue;
            }
            if (type.getHardness() < 0.0f) {
                index++;
                continue;
            }
            return block;
        }
        return null;
    }

    private void beginMiningBlock(BotInstance bot, Villager villager, Player owner, Block block) {
        float hardness = block.getType().getHardness();
        if (hardness < 0.0f) {
            remainingBreakTicks = -1;
            return;
        }

        if (bot.getMode() == BotMode.CREATIVE) {
            currentToolSlot = -1;
            currentToolItem = null;
            adapter.setMainHandItem(villager, null);
            remainingBreakTicks = 2;
            return;
        }

        ToolSelector.SelectedTool selected = ToolSelector.selectBestTool(
                bot.getInventoryContents(),
                block,
                adapter,
                config.getToolMinDurabilityReserve()
        );

        if (selected.skippedLowDurability() && !selected.hasTool() && !warnedLowDurability) {
            owner.sendMessage(Component.text(
                    "隨從背包內的適用工具耐久已降至保護門檻（" + config.getToolMinDurabilityReserve() + "），將暫以空手繼續，請記得補充或修復工具。",
                    NamedTextColor.YELLOW
            ));
            warnedLowDurability = true;
        }

        currentToolSlot = selected.slot();
        currentToolItem = selected.item();
        adapter.setMainHandItem(villager, currentToolItem);

        boolean hasPreferred = selected.hasTool()
                && ToolSelector.getToolCategory(currentToolItem.getType())
                == ToolSelector.getPreferredToolCategory(block.getType());
        int effLevel = selected.hasTool()
                ? currentToolItem.getEnchantmentLevel(Enchantment.EFFICIENCY)
                : 0;

        remainingBreakTicks = ToolSelector.calculateBreakTicks(
                hardness,
                selected.destroySpeed(),
                hasPreferred,
                effLevel,
                config.getMineSpeedMultiplier()
        );
    }

    private void finishMiningBlock(BotInstance bot, Villager villager, Player owner, Block block, World world) {
        Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);
        world.playSound(dropLoc, block.getBlockSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.8f, 1.0f);

        if (bot.getMode() == BotMode.CREATIVE) {
            block.setType(Material.AIR, true);
            minedCount++;
            return;
        }

        ItemStack tool = (currentToolItem == null) ? new ItemStack(Material.AIR) : currentToolItem;
        Collection<ItemStack> drops = block.getDrops(tool, villager);
        block.setType(Material.AIR, true);
        minedCount++;

        for (ItemStack drop : drops) {
            ItemStack leftover = addToBotInventory(bot.getInventoryContents(), drop);
            if (leftover != null && leftover.getAmount() > 0) {
                world.dropItemNaturally(dropLoc, leftover);
            }
        }

        if (currentToolSlot >= 0) {
            boolean damaged = ToolSelector.applyDurabilityDamage(bot.getInventoryContents(), currentToolSlot, random);
            if (damaged) {
                ItemStack updated = bot.getInventoryContents()[currentToolSlot];
                adapter.setMainHandItem(villager, updated);
                int remaining = ToolSelector.getRemainingDurability(updated);
                if (remaining >= 0 && remaining <= config.getToolMinDurabilityReserve() && !warnedLowDurability) {
                    owner.sendMessage(Component.text(
                            "隨從工具（" + updated.getType().name() + "）耐久剩餘 " + remaining + "，已觸發保護機制。",
                            NamedTextColor.GOLD
                    ));
                    warnedLowDurability = true;
                }
            }
        }

        if (minedCount % SAVE_EVERY_BLOCKS == 0) {
            botManager.saveAll();
        }
    }

    private ItemStack addToBotInventory(ItemStack[] inventory, ItemStack toAdd) {
        if (toAdd == null || toAdd.getType().isAir() || toAdd.getAmount() <= 0) {
            return null;
        }
        ItemStack remaining = toAdd.clone();

        // 先疊加至現有相同物品格位
        for (int i = 0; i < inventory.length; i++) {
            ItemStack existing = inventory[i];
            if (existing == null || !existing.isSimilar(remaining)) {
                continue;
            }
            int maxStack = existing.getMaxStackSize();
            int space = maxStack - existing.getAmount();
            if (space <= 0) {
                continue;
            }
            int move = Math.min(space, remaining.getAmount());
            existing.setAmount(existing.getAmount() + move);
            remaining.setAmount(remaining.getAmount() - move);
            if (remaining.getAmount() <= 0) {
                return null;
            }
        }

        // 再填入空格位
        for (int i = 0; i < inventory.length; i++) {
            if (inventory[i] == null || inventory[i].getType().isAir()) {
                int maxStack = remaining.getMaxStackSize();
                int move = Math.min(maxStack, remaining.getAmount());
                ItemStack placed = remaining.clone();
                placed.setAmount(move);
                inventory[i] = placed;
                remaining.setAmount(remaining.getAmount() - move);
                if (remaining.getAmount() <= 0) {
                    return null;
                }
            }
        }
        return remaining;
    }

    private Location findSafeStandLocation(Location blockCenter) {
        return blockCenter.clone().add(0, 1.0, 0);
    }

    private void resetBlockState() {
        remainingBreakTicks = -1;
        swingTimer = 0;
        currentToolSlot = -1;
        currentToolItem = null;
    }

    @Override
    public void stop(BotInstance bot) {
        Villager villager = bot.getEntity();
        if (villager != null) {
            villager.getPathfinder().stopPathfinding();
            adapter.setMainHandItem(villager, null);
        }
        botManager.saveAll();
    }

    @Override
    public String getName() {
        return "MINE";
    }

    @Override
    public String getStatusText() {
        String filterText = (targetFilter == null) ? "全部方塊" : targetFilter.name();
        return "挖掘中（" + filterText + "，已完成 " + minedCount + " 格）";
    }
}
