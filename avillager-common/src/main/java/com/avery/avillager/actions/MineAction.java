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
import com.avery.avillager.core.MineJob;
import com.avery.avillager.core.PeerInventoryService;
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
import java.util.UUID;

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
    private final MineJob job;
    private final List<BlockCoord> queue;
    private final Random random = new Random();
    private final VillagerMover mover;
    private final TempObstacleManager tempObstacles = new TempObstacleManager();

    private int currentClaimedIndex = -1;
    private int remainingBreakTicks = -1;
    private int swingTimer = 0;
    private int losBlockedTicks = 0;
    private int currentToolSlot = -1;
    private UUID currentToolLockOwnerId = null;
    private BotInstance currentToolSourceBot = null;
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
        this(config, adapter, botManager, new MineJob(region, targetFilter));
    }

    public MineAction(
            PluginConfig config,
            VersionAdapter adapter,
            BotManager botManager,
            MineJob job
    ) {
        this.config = config;
        this.adapter = adapter;
        this.botManager = botManager;
        this.job = job;
        this.region = job.getRegion();
        this.targetFilter = job.getTargetFilter();
        this.queue = job.getQueue();
        this.mover = new VillagerMover(config.isAllowFreeScaffold());
    }

    public MineJob getJob() {
        return job;
    }

    @Override
    public void start(BotInstance bot) {
        job.addWorker(bot.getBotId());
        job.setPaused(false);
        this.currentClaimedIndex = -1;
        this.warnedPermission = false;
        resetBlockState(bot);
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
            if (job.isCompleted()) {
                restoreNonRegionTempObstacles(villager, owner, cp, prot);
                mover.cleanupAll(bot, owner, botManager, cp, prot);
                int reopened = verifyAndReopenRemaining(world, owner, prot);
                if (reopened > 0) {
                    return;
                }
                adapter.setMainHandItem(villager, null);
                if (job.tryMarkCompletedOnce()) {
                    String extra = (job.getSkippedProtectedCount() > 0)
                            ? "（已略過 " + job.getSkippedProtectedCount() + " 個受保護方塊）"
                            : "";
                    owner.sendMessage(Component.text(
                            "挖掘任務完成！共挖掘 " + job.getMinedCount() + " 個方塊" + extra + "。",
                            NamedTextColor.GREEN
                    ));
                    botManager.saveAll();
                }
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
                if (blocker != null && isInsideMineTarget(blocker)) {
                    int blockerIndex = job.indexOf(blocker.getX(), blocker.getY(), blocker.getZ());
                    if (blockerIndex >= 0 && !job.isClaimedByOther(blockerIndex, bot.getBotId())
                            && prot.canBreak(owner, blocker)) {
                        // 擋路方塊本身就屬於本次挖掘選區目標：直接改挖該方塊，絕不暫存後又放回造成回朔！
                        job.releaseClaim(currentClaimedIndex, bot.getBotId());
                        job.unresolveIndex(blockerIndex);
                        job.claimIndex(blockerIndex, bot.getBotId());
                        currentClaimedIndex = blockerIndex;
                        losBlockedTicks = 0;
                        return;
                    }
                }
                if (blocker != null && !isInsideMineTarget(blocker)
                        && tempObstacles.removeTemporarily(villager, owner, blocker, cp, prot)) {
                    losBlockedTicks = 0;
                    return;
                }
                losBlockedTicks++;
                if (losBlockedTicks >= 40) {
                    restoreNonRegionTempObstacles(villager, owner, cp, prot);
                    losBlockedTicks = 0;
                    // 視線受阻改為延後重試，超過重試上限後會自動略過避免無窮卡死
                    if (currentClaimedIndex >= 0) {
                        job.deferBlock(currentClaimedIndex, bot.getBotId(), 2500L, MineJob.DEFAULT_MAX_DEFER_RETRIES);
                        currentClaimedIndex = -1;
                    }
                    resetBlockState(bot);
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
                if (currentClaimedIndex >= 0) {
                    job.markSkipped(currentClaimedIndex);
                    currentClaimedIndex = -1;
                } else {
                    job.incrementSkippedProtectedCount();
                }
                return;
            }
            beginMiningBlock(bot, villager, owner, targetBlock);
            if (remainingBreakTicks < 0) {
                resolveCurrentBlock();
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
            resolveCurrentBlock();
            resetBlockState(bot);
        }
    }

    private void resolveCurrentBlock() {
        if (currentClaimedIndex >= 0) {
            job.markIndexResolved(currentClaimedIndex);
            currentClaimedIndex = -1;
        }
    }

    private Block findNextTargetBlock(BotInstance bot, World world, Player owner) {
        if (currentClaimedIndex >= 0 && currentClaimedIndex < queue.size()) {
            if (!job.isIndexResolved(currentClaimedIndex)) {
                BlockCoord claimed = queue.get(currentClaimedIndex);
                if (!world.isChunkLoaded(claimed.x() >> 4, claimed.z() >> 4)) {
                    if (!warnedUnloadedChunk) {
                        owner.sendMessage(Component.text("目標區塊未載入，挖掘任務暫停等待中。", NamedTextColor.YELLOW));
                        warnedUnloadedChunk = true;
                    }
                    job.setPaused(true);
                    bot.setPaused(true);
                    return null;
                }
                Block block = world.getBlockAt(claimed.x(), claimed.y(), claimed.z());
                Material type = block.getType();
                if (!type.isAir() && !block.isLiquid()
                        && (targetFilter == null || type == targetFilter)
                        && type.getHardness() >= 0.0f) {
                    return block;
                }
            }
            job.markIndexResolved(currentClaimedIndex);
            currentClaimedIndex = -1;
        }

        for (int i = job.getIndex(); i < queue.size(); i++) {
            if (job.isIndexResolved(i) || job.isClaimedByOther(i, bot.getBotId())) {
                continue;
            }
            BlockCoord coord = queue.get(i);
            int chunkX = coord.x() >> 4;
            int chunkZ = coord.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                if (!warnedUnloadedChunk) {
                    owner.sendMessage(Component.text("目標區塊未載入，挖掘任務暫停等待中。", NamedTextColor.YELLOW));
                    warnedUnloadedChunk = true;
                }
                job.setPaused(true);
                bot.setPaused(true);
                return null;
            }
            warnedUnloadedChunk = false;

            Block block = world.getBlockAt(coord.x(), coord.y(), coord.z());
            Material type = block.getType();
            if (type.isAir() || block.isLiquid()) {
                job.markIndexResolved(i);
                continue;
            }
            if (targetFilter != null && type != targetFilter) {
                job.markIndexResolved(i);
                continue;
            }
            if (type.getHardness() < 0.0f) {
                job.markIndexResolved(i);
                continue;
            }
            if (job.isDeferred(i)) {
                continue;
            }
            if (job.claimIndex(i, bot.getBotId())) {
                currentClaimedIndex = i;
                return block;
            }
        }
        // 若剩餘格皆處於延後冷卻，回傳 null 等待冷卻到期，避免無視冷卻反覆重試同一格
        return null;
    }

    /**
     * 判斷某方塊是否位於本次挖掘選區內且符合目標過濾條件（不應被暫存後放回）。
     */
    private boolean isInsideMineTarget(Block block) {
        if (block == null) {
            return false;
        }
        if (!region.contains(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ())) {
            return false;
        }
        Material type = block.getType();
        if (type.isAir() || block.isLiquid() || type.getHardness() < 0.0f) {
            return false;
        }
        return targetFilter == null || type == targetFilter;
    }

    /**
     * 僅還原位於選區之外（或不符合目標過濾）的暫時障礙方塊，防止把選區內已挖的方塊放回造成「回朔」。
     */
    private void restoreNonRegionTempObstacles(
            LivingEntity villager,
            Player owner,
            CoreProtectBridge cp,
            RegionProtectionBridge prot
    ) {
        tempObstacles.restoreAll(villager, owner, cp, prot, rb ->
                region.contains(rb.worldUuid(), rb.x(), rb.y(), rb.z())
                        && (targetFilter == null || rb.material() == targetFilter)
        );
    }

    /**
     * 宣告完成前掃描整個選區，將任何仍殘留的可挖掘方塊重新開啟補挖。
     */
    private int verifyAndReopenRemaining(World world, Player owner, RegionProtectionBridge prot) {
        int reopened = 0;
        for (int i = 0; i < queue.size(); i++) {
            if (job.isSkipped(i)) {
                continue;
            }
            BlockCoord coord = queue.get(i);
            if (!world.isChunkLoaded(coord.x() >> 4, coord.z() >> 4)) {
                continue;
            }
            Block block = world.getBlockAt(coord.x(), coord.y(), coord.z());
            Material type = block.getType();
            if (type.isAir() || block.isLiquid() || type.getHardness() < 0.0f) {
                continue;
            }
            if (targetFilter != null && type != targetFilter) {
                continue;
            }
            if (!prot.canBreak(owner, block)) {
                continue;
            }
            job.unresolveIndex(i);
            reopened++;
        }
        return reopened;
    }

    private void beginMiningBlock(BotInstance bot, LivingEntity villager, Player owner, Block block) {
        float hardness = block.getType().getHardness();
        if (hardness < 0.0f) {
            remainingBreakTicks = -1;
            return;
        }

        releaseCurrentToolLock(bot);
        if (bot.getMode() == BotMode.CREATIVE) {
            currentToolSlot = -1;
            currentToolLockOwnerId = null;
            currentToolSourceBot = null;
            currentToolItem = null;
            adapter.setMainHandItem(villager, null);
            remainingBreakTicks = 2;
            return;
        }

        PeerInventoryService.LockedToolRef selected = botManager.getPeerInventoryService().acquireBestTool(
                botManager,
                bot,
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
        currentToolLockOwnerId = selected.lockOwnerId();
        currentToolSourceBot = selected.sourceBot();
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
            job.incrementMinedCount();
            return;
        }

        ItemStack tool = (currentToolItem == null) ? new ItemStack(Material.AIR) : currentToolItem;
        Collection<ItemStack> drops = block.getDrops(tool, villager);
        block.setType(Material.AIR, true);
        cp.logRemoval(owner.getName(), block.getLocation(), oldType, oldData);
        job.incrementMinedCount();
        restoreNonRegionTempObstacles(villager, owner, cp, prot);

        for (ItemStack drop : drops) {
            ItemStack leftover = botManager.addItemToBot(bot, drop);
            if (leftover != null && leftover.getAmount() > 0) {
                world.dropItemNaturally(dropLoc, leftover);
            }
        }

        if (currentToolSlot >= 0 && currentToolItem != null && currentToolSourceBot != null && currentToolLockOwnerId != null) {
            final boolean[] applied = {false};
            boolean damaged = botManager.getPeerInventoryService().applyDurabilityDamage(
                    botManager,
                    currentToolLockOwnerId,
                    currentToolSourceBot,
                    bot,
                    currentToolSlot,
                    currentToolItem,
                    random,
                    updated -> {
                        applied[0] = true;
                        adapter.setMainHandItem(villager, updated);
                        if (updated != null && !updated.getType().isAir()) {
                            int remaining = ToolSelector.getRemainingDurability(updated);
                            if (remaining >= 0 && remaining <= config.getToolMinDurabilityReserve() && !warnedLowDurability) {
                                owner.sendMessage(Component.text("隨從工具（", NamedTextColor.GOLD)
                                        .append(InventoryHelper.itemName(updated.getType()).color(NamedTextColor.WHITE))
                                        .append(Component.text("）耐久剩餘 " + remaining + "，已觸發保護機制。", NamedTextColor.GOLD)));
                                warnedLowDurability = true;
                            }
                        }
                    }
            );
            if (!damaged && !applied[0]) {
                adapter.setMainHandItem(villager, null);
            }
            releaseCurrentToolLock(bot);
        }

        if (job.getMinedCount() % SAVE_EVERY_BLOCKS == 0) {
            botManager.markDirty();
        }
    }

    private void releaseCurrentToolLock(BotInstance bot) {
        if (bot != null && currentToolLockOwnerId != null && currentToolSlot >= 0) {
            botManager.getPeerInventoryService().release(currentToolLockOwnerId, currentToolSlot, bot.getBotId());
        }
        currentToolLockOwnerId = null;
        currentToolSourceBot = null;
        currentToolSlot = -1;
        currentToolItem = null;
    }

    private void resetBlockState(BotInstance bot) {
        remainingBreakTicks = -1;
        swingTimer = 0;
        releaseCurrentToolLock(bot);
    }

    @Override
    public void stop(BotInstance bot) {
        releaseCurrentToolLock(bot);
        if (currentClaimedIndex >= 0) {
            job.releaseClaim(currentClaimedIndex, bot.getBotId());
            currentClaimedIndex = -1;
        }
        job.removeWorker(bot.getBotId());
        LivingEntity villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        restoreNonRegionTempObstacles(villager, owner, botManager.getCoreProtect(), botManager.getProtection());
        mover.cleanupAll(bot, owner, botManager, botManager.getCoreProtect(), botManager.getProtection());
        if (villager != null) {
            BotNavigator.stop(villager);
            adapter.setMainHandItem(villager, null);
        }
        if (!job.isCompleted() && job.getActiveWorkerCount() == 0) {
            job.setPaused(true);
        }
        botManager.markDirty();
    }

    @Override
    public String getName() {
        return "MINE";
    }

    @Override
    public String getStatusText() {
        String filterText = (targetFilter == null) ? "全部方塊" : targetFilter.name();
        return "挖掘中（" + filterText + "，已完成 " + job.getMinedCount() + " 格）";
    }
}
