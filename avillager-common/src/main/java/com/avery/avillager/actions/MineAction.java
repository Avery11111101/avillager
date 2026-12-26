package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BlockRegion.BlockCoord;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.InventoryHelper;
import com.avery.avillager.core.PluginConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Random;

/**
 * 選區逐格挖掘任務（慢速擬真模式）：
 * - 不直接傳送村民到目標方塊，改由 {@link VillagerMover} 墊方塊移動並在結束後挖回。
 * - 挖掘前檢查擁有者的領地/世界保護權限，破壞後寫入 CoreProtect ({@code /co i}) 紀錄。
 * - 生存模式：自動從背包挑選最佳工具、依破壞速度等待 tick、扣耐久、收掉落物進背包。
 */
public class MineAction implements BotTask {

    private static final double MINE_REACH = 4.5;
    private static final int SAVE_EVERY_BLOCKS = 8;

    private final PluginConfig config;
    private final VersionAdapter adapter;
    private final BotManager botManager;
    private final BlockRegion region;
    private final @Nullable Material targetFilter;
    private final List<BlockCoord> queue;
    private final Random random = new Random();
    private final VillagerMover mover;
    private final TempObstacleManager tempObstacles = new TempObstacleManager();

    private int index = 0;
    private int minedCount = 0;
    private int remainingBreakTicks = -1;
    private int swingTimer = 0;
    private int losBlockedTicks = 0;
    private int currentToolSlot = -1;
    private ItemStack currentToolItem = null;
    private boolean warnedLowDurability = false;
    private boolean warnedUnloadedChunk = false;
    private boolean warnedPermission = false;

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
        this.mover = new VillagerMover(config.isAllowFreeScaffold());
    }

    @Override
    public void start(BotInstance bot) {
        this.index = 0;
        this.minedCount = 0;
        this.warnedPermission = false;
        resetBlockState();
    }

    @Override
    public void tick(BotInstance bot) {
        LivingEntity villager = bot.getEntity();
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

        CoreProtectBridge cp = botManager.getCoreProtect();
        RegionProtectionBridge prot = botManager.getProtection();

        Block targetBlock = findNextTargetBlock(bot, world, owner);
        if (targetBlock == null) {
            if (index >= queue.size()) {
                tempObstacles.restoreAll(villager, owner, cp, prot);
                mover.cleanupAll(bot, owner, botManager, cp, prot);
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
            owner.sendMessage(Component.text("隨從與挖掘選區不在同一世界，已暫停挖掘。", NamedTextColor.YELLOW));
            bot.setPaused(true);
            return;
        }

        double mineReach = config.getPlaceReach();
        boolean arrived = mover.moveToward(bot, owner, blockCenter, mineReach, 1.15, botManager, cp, prot);
        if (!arrived) {
            return;
        }

        // 先轉頭看向要挖掘的方塊，並確認無其他方塊遮擋視線
        LineOfSightChecker.lookAt(villager, blockCenter);
        if (config.isRequireLineOfSight() && remainingBreakTicks < 0) {
            LineOfSightChecker.SightResult sight = LineOfSightChecker.checkForBreak(villager, targetBlock, mineReach);
            if (!sight.visible()) {
                Block blocker = sight.blockingBlock();
                if (blocker != null && tempObstacles.removeTemporarily(villager, owner, blocker, cp, prot)) {
                    losBlockedTicks = 0;
                    return;
                }
                losBlockedTicks++;
                if (losBlockedTicks >= 40) {
                    tempObstacles.restoreAll(villager, owner, cp, prot);
                    losBlockedTicks = 0;
                    index++;
                }
                return;
            }
            losBlockedTicks = 0;
        }

        if (remainingBreakTicks < 0) {
            if (!prot.canBreak(owner, targetBlock)) {
                if (!warnedPermission) {
                    owner.sendMessage(Component.text("偵測到無領地或世界保護權限，隨從將跳過受保護的方塊。", NamedTextColor.RED));
                    warnedPermission = true;
                }
                index++;
                return;
            }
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
            finishMiningBlock(bot, villager, owner, targetBlock, world, cp, prot);
            index++;
            resetBlockState();
        }
    }

    private Block findNextTargetBlock(BotInstance bot, World world, Player owner) {
        while (index < queue.size()) {
            BlockCoord coord = queue.get(index);
            int chunkX = coord.x() >> 4;
            int chunkZ = coord.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                if (!warnedUnloadedChunk) {
                    owner.sendMessage(Component.text("目標區塊未載入，挖掘任務暫停等待中。", NamedTextColor.YELLOW));
                    warnedUnloadedChunk = true;
                }
                bot.setPaused(true);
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

    private void beginMiningBlock(BotInstance bot, LivingEntity villager, Player owner, Block block) {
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
                botManager.getEffectiveInventory(bot),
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

    private void finishMiningBlock(
            BotInstance bot,
            LivingEntity villager,
            Player owner,
            Block block,
            World world,
            CoreProtectBridge cp,
            RegionProtectionBridge prot
    ) {
        if (!prot.canBreak(owner, block)) {
            return;
        }
        Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);
        BlockData oldData = block.getBlockData();
        Material oldType = block.getType();
        world.playSound(dropLoc, block.getBlockSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.8f, 1.0f);

        if (bot.getMode() == BotMode.CREATIVE) {
            block.setType(Material.AIR, true);
            cp.logRemoval(owner.getName(), block.getLocation(), oldType, oldData);
            minedCount++;
            return;
        }

        ItemStack tool = (currentToolItem == null) ? new ItemStack(Material.AIR) : currentToolItem;
        Collection<ItemStack> drops = block.getDrops(tool, villager);
        block.setType(Material.AIR, true);
        cp.logRemoval(owner.getName(), block.getLocation(), oldType, oldData);
        minedCount++;
        tempObstacles.restoreAll(villager, owner, cp, prot);

        for (ItemStack drop : drops) {
            ItemStack leftover = botManager.addItemToBot(bot, drop);
            if (leftover != null && leftover.getAmount() > 0) {
                world.dropItemNaturally(dropLoc, leftover);
            }
        }

        if (currentToolSlot >= 0 && currentToolItem != null) {
            ItemStack[] liveInv = botManager.getEffectiveInventory(bot);
            int targetSlot = (currentToolSlot < liveInv.length
                    && liveInv[currentToolSlot] != null
                    && liveInv[currentToolSlot].isSimilar(currentToolItem))
                    ? currentToolSlot
                    : -1;
            if (targetSlot < 0) {
                for (int i = 0; i < liveInv.length; i++) {
                    if (liveInv[i] != null && liveInv[i].isSimilar(currentToolItem)) {
                        targetSlot = i;
                        break;
                    }
                }
            }
            if (targetSlot >= 0) {
                boolean damaged = ToolSelector.applyDurabilityDamage(liveInv, targetSlot, random);
                if (damaged) {
                    botManager.commitEffectiveInventory(bot, liveInv);
                    ItemStack updated = (targetSlot < liveInv.length) ? liveInv[targetSlot] : null;
                    adapter.setMainHandItem(villager, updated);
                    if (updated != null) {
                        int remaining = ToolSelector.getRemainingDurability(updated);
                        if (remaining >= 0 && remaining <= config.getToolMinDurabilityReserve() && !warnedLowDurability) {
                            owner.sendMessage(Component.text("隨從工具（", NamedTextColor.GOLD)
                                    .append(InventoryHelper.itemName(updated.getType()).color(NamedTextColor.WHITE))
                                    .append(Component.text("）耐久剩餘 " + remaining + "，已觸發保護機制。", NamedTextColor.GOLD)));
                            warnedLowDurability = true;
                        }
                    }
                }
            } else {
                adapter.setMainHandItem(villager, null);
            }
        }

        if (minedCount % SAVE_EVERY_BLOCKS == 0) {
            botManager.markDirty();
        }
    }

    private void resetBlockState() {
        remainingBreakTicks = -1;
        swingTimer = 0;
        currentToolSlot = -1;
        currentToolItem = null;
    }

    @Override
    public void stop(BotInstance bot) {
        LivingEntity villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        tempObstacles.restoreAll(villager, owner, botManager.getCoreProtect(), botManager.getProtection());
        mover.cleanupAll(bot, owner, botManager, botManager.getCoreProtect(), botManager.getProtection());
        if (villager != null) {
            BotNavigator.stop(villager);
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
