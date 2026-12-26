package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.core.BlockRegion;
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
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * 逐格填充／建築藍圖放置任務：
 * - 支援選區統一填充與 {@link HouseBlueprint.PlannedBlock} 逐格蓋屋。
 * - 生存模式：依序檢查並扣除背包方塊，缺料時自動暫停並通知尚差數量。
 * - 創造模式：不檢查也不消耗背包物品，直接放置方塊。
 */
public class FillAction implements BotTask {

    private static final double PLACE_REACH = 4.5;
    private static final double TELEPORT_THRESHOLD = 16.0;
    private static final int STUCK_TELEPORT_TICKS = 60;
    private static final int SAVE_EVERY_BLOCKS = 8;

    private final PluginConfig config;
    private final VersionAdapter adapter;
    private final BotManager botManager;
    private final UUID worldUuid;
    private final List<HouseBlueprint.PlannedBlock> plan;
    private final String label;

    private int index = 0;
    private int placedCount = 0;
    private int cooldownTicks = 0;
    private int stuckTicks = 0;
    private boolean warnedUnloadedChunk = false;

    /**
     * 建構子 1：選區填充模式（由下往上填滿指定材質）。
     */
    public FillAction(
            PluginConfig config,
            VersionAdapter adapter,
            BotManager botManager,
            BlockRegion region,
            Material fillMaterial
    ) {
        this.config = config;
        this.adapter = adapter;
        this.botManager = botManager;
        this.worldUuid = region.getWorldUuid();
        this.label = "填充 " + fillMaterial.name();
        this.plan = buildRegionPlan(region, fillMaterial);
    }

    /**
     * 建構子 2：建築藍圖逐格放置模式。
     */
    public FillAction(
            PluginConfig config,
            VersionAdapter adapter,
            BotManager botManager,
            UUID worldUuid,
            List<HouseBlueprint.PlannedBlock> plan,
            String label
    ) {
        this.config = config;
        this.adapter = adapter;
        this.botManager = botManager;
        this.worldUuid = worldUuid;
        this.plan = (plan == null) ? List.of() : new ArrayList<>(plan);
        this.label = (label == null || label.isBlank()) ? "建築藍圖" : label;
    }

    private static List<HouseBlueprint.PlannedBlock> buildRegionPlan(BlockRegion region, Material fillMaterial) {
        List<BlockRegion.BlockCoord> coords = region.toTopDownCoords();
        List<HouseBlueprint.PlannedBlock> result = new ArrayList<>(coords.size());
        for (BlockRegion.BlockCoord coord : coords) {
            result.add(new HouseBlueprint.PlannedBlock(coord.x(), coord.y(), coord.z(), fillMaterial));
        }
        // 反轉為由下往上排序，確保地基先完成
        result.sort(Comparator.comparingInt(HouseBlueprint.PlannedBlock::y)
                .thenComparingInt(HouseBlueprint.PlannedBlock::x)
                .thenComparingInt(HouseBlueprint.PlannedBlock::z));
        return result;
    }

    @Override
    public void start(BotInstance bot) {
        this.index = 0;
        this.placedCount = 0;
        this.cooldownTicks = 0;
        this.stuckTicks = 0;
        this.warnedUnloadedChunk = false;
    }

    @Override
    public void tick(BotInstance bot) {
        Villager villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (villager == null || owner == null || !owner.isOnline()) {
            bot.setPaused(true);
            return;
        }

        World world = Bukkit.getWorld(worldUuid);
        if (world == null) {
            owner.sendMessage(Component.text("目標所在世界已卸載，已停止" + label + "任務。", NamedTextColor.RED));
            bot.setTask(null);
            return;
        }

        if (cooldownTicks > 0) {
            cooldownTicks--;
            return;
        }

        HouseBlueprint.PlannedBlock target = findNextTarget(world, owner, bot);
        if (target == null) {
            if (index >= plan.size()) {
                adapter.setMainHandItem(villager, null);
                owner.sendMessage(Component.text(
                        label + "任務完成！共放置 " + placedCount + " 個方塊。",
                        NamedTextColor.GREEN
                ));
                botManager.saveAll();
                bot.setTask(null);
            }
            return;
        }

        Block block = world.getBlockAt(target.x(), target.y(), target.z());
        Location blockCenter = block.getLocation().add(0.5, 0.5, 0.5);
        if (!villager.getWorld().equals(world)) {
            villager.teleport(findSafeStandLocation(blockCenter));
            return;
        }

        double distSq = villager.getLocation().distanceSquared(blockCenter);
        if (distSq > PLACE_REACH * PLACE_REACH) {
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

        Material material = target.material();
        if (material.isAir()) {
            block.setType(Material.AIR, true);
            villager.swingMainHand();
            placedCount++;
            index++;
            cooldownTicks = Math.max(1, config.getFillIntervalTicks());
            savePeriodically();
            return;
        }

        if (bot.getMode() == BotMode.SURVIVAL) {
            if (!consumeOneFromInventory(bot.getInventoryContents(), material)) {
                int remainingNeeded = countRemainingOfMaterial(world, material);
                adapter.setMainHandItem(villager, null);
                bot.setPaused(true);
                owner.sendMessage(Component.text(
                        "随從背包缺少「" + material.name() + "」，尚差 " + remainingNeeded
                                + " 個！已自動暫停，補料後請輸入 /avillager resume 或再次執行繼續。",
                        NamedTextColor.YELLOW
                ));
                botManager.saveAll();
                return;
            }
        }

        adapter.setMainHandItem(villager, new ItemStack(material));
        block.setType(material, true);
        villager.swingMainHand();
        world.playSound(blockCenter, block.getBlockSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.8f, 1.0f);

        placedCount++;
        index++;
        cooldownTicks = Math.max(1, config.getFillIntervalTicks());
        savePeriodically();
    }

    private HouseBlueprint.PlannedBlock findNextTarget(World world, Player owner, BotInstance bot) {
        while (index < plan.size()) {
            HouseBlueprint.PlannedBlock candidate = plan.get(index);
            int chunkX = candidate.x() >> 4;
            int chunkZ = candidate.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                if (!warnedUnloadedChunk) {
                    owner.sendMessage(Component.text("目標區塊未載入，已自動暫停" + label + "任務。", NamedTextColor.YELLOW));
                    warnedUnloadedChunk = true;
                }
                bot.setPaused(true);
                return null;
            }
            warnedUnloadedChunk = false;

            Block block = world.getBlockAt(candidate.x(), candidate.y(), candidate.z());
            Material current = block.getType();
            Material desired = candidate.material();

            if (desired.isAir() ? current.isAir() : current == desired) {
                index++;
                continue;
            }
            return candidate;
        }
        return null;
    }

    private boolean consumeOneFromInventory(ItemStack[] inventory, Material material) {
        for (int i = 0; i < inventory.length; i++) {
            ItemStack item = inventory[i];
            if (item == null || item.getType() != material || item.getAmount() <= 0) {
                continue;
            }
            if (item.getAmount() <= 1) {
                inventory[i] = null;
            } else {
                item.setAmount(item.getAmount() - 1);
            }
            return true;
        }
        return false;
    }

    private int countRemainingOfMaterial(World world, Material material) {
        int needed = 0;
        for (int i = index; i < plan.size(); i++) {
            HouseBlueprint.PlannedBlock p = plan.get(i);
            if (p.material() != material) {
                continue;
            }
            int chunkX = p.x() >> 4;
            int chunkZ = p.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)
                    || world.getBlockAt(p.x(), p.y(), p.z()).getType() != material) {
                needed++;
            }
        }
        return needed;
    }

    private Location findSafeStandLocation(Location blockCenter) {
        return blockCenter.clone().add(0, 1.0, 0);
    }

    private void savePeriodically() {
        if (placedCount % SAVE_EVERY_BLOCKS == 0) {
            botManager.saveAll();
        }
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
        return "FILL";
    }

    @Override
    public String getStatusText() {
        return label + "中（" + placedCount + "/" + plan.size() + "）";
    }
}
