package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.BuildJob;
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
import org.bukkit.block.TileState;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 逐格填充／建築藍圖放置任務：
 * - 透過 {@link BuildJob} 保留進度，切換去跟隨或撿物後仍可在建築管理面板繼續施工。
 * - 不直接傳送村民到施工方塊，改用 {@link VillagerMover} 墊方塊並在離開/停止後挖回。
 * - 生存模式跨組自動切換背包同材質方塊；缺料時依玩家遊戲語言顯示所有缺少的物品名稱。
 * - 施工前檢查領地/世界保護權限，施工後寫入 CoreProtect ({@code /co i}) 紀錄。
 */
public class FillAction implements BotTask {

    private static final double PLACE_REACH = 4.5;
    private static final int SAVE_EVERY_BLOCKS = 8;
    private static final double MIN_WORKER_SEPARATION = 4.5;
    private static final int SPREAD_SCAN_LIMIT = 256;
    private static final int IDLE_WARN_TICKS = 40;
    private static final int MOVE_STUCK_RELEASE_TICKS = 100;
    private static final int MAX_MOVE_DEFER_RETRIES = 4;
    private static final long IDLE_WARN_COOLDOWN_MS = 10_000L;

    private final PluginConfig config;
    private final VersionAdapter adapter;
    private final BotManager botManager;
    private final BuildJob job;
    private final VillagerMover mover;
    private final TempObstacleManager tempObstacles = new TempObstacleManager();

    private int cooldownTicks = 0;
    private int losBlockedTicks = 0;
    private int idleWaitTicks = 0;
    private int moveAttemptsTicks = 0;
    private int lastClaimedIndexForMove = -1;
    private int currentClaimedIndex = -1;
    private boolean warnedUnloadedChunk = false;
    private boolean warnedPermission = false;
    private boolean warnedUnbreakable = false;
    private boolean warnedTileState = false;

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
        this(config, adapter, botManager, new BuildJob(
                region.getWorldUuid(),
                buildRegionPlan(region, fillMaterial),
                "填充 " + fillMaterial.name()
        ));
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
        this(config, adapter, botManager, new BuildJob(worldUuid, plan, label));
    }

    /**
     * 建構子 3：從既有的 {@link BuildJob} 接續施工（建築管理面板用）。
     */
    public FillAction(
            PluginConfig config,
            VersionAdapter adapter,
            BotManager botManager,
            BuildJob job
    ) {
        this.config = config;
        this.adapter = adapter;
        this.botManager = botManager;
        this.job = job;
        this.mover = new VillagerMover(config.isAllowFreeScaffold(), true);
        this.mover.setPersistScaffoldsInManager(true);
        this.mover.setTempObstacleManager(this.tempObstacles);
        this.mover.setKeepBlockChecker((worldUuid, x, y, z, material) -> {
            if (!job.getWorldUuid().equals(worldUuid)) {
                return false;
            }
            for (HouseBlueprint.PlannedBlock planned : job.getPlan()) {
                if (planned.x() == x && planned.y() == y && planned.z() == z && planned.material() == material) {
                    return true;
                }
            }
            return false;
        });
    }

    public BuildJob getJob() {
        return job;
    }

    private static List<HouseBlueprint.PlannedBlock> buildRegionPlan(BlockRegion region, Material fillMaterial) {
        List<BlockRegion.BlockCoord> coords = region.toTopDownCoords();
        List<HouseBlueprint.PlannedBlock> result = new ArrayList<>(coords.size());
        for (BlockRegion.BlockCoord coord : coords) {
            result.add(new HouseBlueprint.PlannedBlock(coord.x(), coord.y(), coord.z(), fillMaterial));
        }
        result.sort(Comparator.comparingInt(HouseBlueprint.PlannedBlock::y)
                .thenComparingInt(HouseBlueprint.PlannedBlock::x)
                .thenComparingInt(HouseBlueprint.PlannedBlock::z));
        return result;
    }

    @Override
    public void start(BotInstance bot) {
        bot.setBuildJob(job);
        botManager.setBuildJob(bot.getOwnerUuid(), job);
        job.addWorker(bot.getBotId());
        job.setPaused(false);
        this.currentClaimedIndex = -1;
        this.lastClaimedIndexForMove = -1;
        this.moveAttemptsTicks = 0;
        this.cooldownTicks = 0;
        this.losBlockedTicks = 0;
        this.idleWaitTicks = 0;
        this.warnedUnloadedChunk = false;
        this.warnedPermission = false;
        this.warnedUnbreakable = false;
        this.warnedTileState = false;
    }

    @Override
    public void tick(BotInstance bot) {
        LivingEntity villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (villager == null || owner == null || !owner.isOnline()) {
            botManager.pauseAllWorkersForBuild(bot.getOwnerUuid(), job);
            bot.setPaused(true);
            return;
        }

        if (job.isPaused()) {
            bot.setPaused(true);
            return;
        }

        World world = Bukkit.getWorld(job.getWorldUuid());
        if (world == null) {
            owner.sendMessage(Component.text("目標所在世界已卸載，已停止" + job.getLabel() + "任務。", NamedTextColor.RED));
            bot.setTask(null);
            return;
        }

        if (cooldownTicks > 0) {
            cooldownTicks--;
            return;
        }

        CoreProtectBridge cp = botManager.getCoreProtect();
        RegionProtectionBridge prot = botManager.getProtection();

        HouseBlueprint.PlannedBlock target = findNextTarget(world, owner, bot);
        if (target == null) {
            if (job.isCompleted()) {
                // 先還原暫時障礙方塊與墊腳方塊，再做最終完整性驗證，確保沒有遺留空洞或泥土
                tempObstacles.restoreAll(villager, owner, cp, prot);
                mover.cleanupAll(bot, owner, botManager, cp, prot);
                botManager.cleanupPersistedBuildScaffolds(owner, job);

                VerifyResult verify = verifyAndReopenMismatches(world, bot.getOwnerUuid());
                if (verify.skipped() > 0) {
                    owner.sendMessage(Component.text(
                            "建築「" + job.getLabel() + "」最終驗收有 " + verify.skipped()
                                    + " 格多次補建後仍受物理更新影響，已略過："
                                    + String.join("、", verify.skippedSamples()),
                            NamedTextColor.YELLOW
                    ));
                }
                if (verify.reopened() > 0) {
                    idleWaitTicks = 0;
                    botManager.markDirty();
                    return;
                }

                adapter.setMainHandItem(villager, null);
                if (job.tryMarkCompletedOnce()) {
                    int skipped = job.getSkippedCount();
                    Component msg = (skipped > 0)
                            ? Component.text(
                                    job.getLabel() + "任務完成（已保留專案）！共放置 " + job.getPlacedCount()
                                            + " 個方塊，另有 " + skipped + " 格因無權限或視線受阻略過。",
                                    NamedTextColor.YELLOW)
                            : Component.text(
                                    job.getLabel() + "任務完成（已保留專案）！共放置 " + job.getPlacedCount() + " 個方塊。",
                                    NamedTextColor.GREEN);
                    owner.sendMessage(msg);
                    // 完成後不自動移除專案，保留到使用者手動刪除
                    botManager.saveAll();
                }
                bot.setTask(null);
            } else if (!job.isPaused() && !bot.isPaused()) {
                BotNavigator.stop(villager);
                idleWaitTicks++;
                if (idleWaitTicks >= IDLE_WARN_TICKS) {
                    idleWaitTicks = 0;
                    int pruned = job.pruneStaleClaims();
                    if (pruned > 0) {
                        return;
                    }
                    BuildJob.PendingSummary summary = job.getPendingSummary(bot.getBotId(), job.getLowestUnresolvedLayerY());
                    if (summary.unresolved() == 0) {
                        job.markIndexResolved(job.getIndex());
                        return;
                    }
                    if (job.tryConsumeIdleWarnCooldown(IDLE_WARN_COOLDOWN_MS)) {
                        Integer lockedLayerY = job.getLowestUnresolvedLayerY();
                        String layerLabel = (lockedLayerY != null) ? ("第 " + lockedLayerY + " 層") : "目前";
                        owner.sendMessage(Component.text(
                                "建築「" + job.getLabel() + "」" + layerLabel + "尚有 " + summary.unresolved()
                                        + " 格待施工暫停分配（延後重試 " + summary.deferred()
                                        + " 格、其他隨從認領中 " + summary.claimedByOther()
                                        + " 格），已鎖定樓層等待補齊後再往上蓋。",
                                NamedTextColor.YELLOW
                        ));
                    }
                }
            }
            return;
        }
        idleWaitTicks = 0;

        Block block = world.getBlockAt(target.x(), target.y(), target.z());
        Location blockCenter = block.getLocation().add(0.5, 0.5, 0.5);
        if (!villager.getWorld().equals(world)) {
            owner.sendMessage(Component.text("隨從與建築工地不在同一世界，已暫停施工（請先召喚隨從到同一世界）。", NamedTextColor.YELLOW));
            job.setPaused(true);
            bot.setPaused(true);
            return;
        }

        if (currentClaimedIndex != lastClaimedIndexForMove) {
            moveAttemptsTicks = 0;
            lastClaimedIndexForMove = currentClaimedIndex;
        }

        double placeReach = config.getPlaceReach();
        boolean arrived = mover.moveToward(bot, owner, blockCenter, placeReach, 1.15, botManager, cp, prot);
        if (!arrived) {
            moveAttemptsTicks++;
            if (moveAttemptsTicks >= MOVE_STUCK_RELEASE_TICKS) {
                moveAttemptsTicks = 0;
                BotNavigator.stop(villager);
                mover.resetNavigation();
                if (currentClaimedIndex >= 0) {
                    // 長時間無法抵達（例如來回踱步或卡在坑洞），主動釋放認領並延後重試，避免鎖死整層樓
                    int stuckIndex = currentClaimedIndex;
                    boolean deferred = job.deferBlock(stuckIndex, bot.getBotId(), 2500L, MAX_MOVE_DEFER_RETRIES);
                    currentClaimedIndex = -1;
                    lastClaimedIndexForMove = -1;
                    if (job.tryConsumeIdleWarnCooldown(IDLE_WARN_COOLDOWN_MS)) {
                        String posText = "(" + target.x() + ", " + target.y() + ", " + target.z() + ")";
                        owner.sendMessage(Component.text(
                                deferred
                                        ? "方塊 " + posText + " 尋路逾時或來回卡住，已釋放認領並稍後重試。"
                                        : "方塊 " + posText + " 多次無法抵達，已暫時略過避免鎖死樓層。",
                                NamedTextColor.YELLOW
                        ));
                    }
                    if (!deferred) {
                        cooldownTicks = 1;
                    }
                } else {
                    job.advanceIndex();
                }
            }
            return;
        }
        moveAttemptsTicks = 0;

        // 先轉頭看向目標方塊，確保視角與真實玩家一致
        LineOfSightChecker.lookAt(villager, blockCenter);

        Material material = target.material();
        if (config.isRequireLineOfSight()) {
            LineOfSightChecker.SightResult sight = material.isAir()
                    ? LineOfSightChecker.checkForBreak(villager, block, placeReach)
                    : LineOfSightChecker.checkForPlace(villager, block, placeReach);
            if (!sight.visible()) {
                Block blocker = sight.blockingBlock();
                if (blocker != null && tempObstacles.removeTemporarily(villager, owner, blocker, cp, prot)) {
                    cooldownTicks = 2;
                    losBlockedTicks = 0;
                    return;
                }
                losBlockedTicks++;
                if (losBlockedTicks >= 40) {
                    tempObstacles.restoreAll(villager, owner, cp, prot);
                    losBlockedTicks = 0;
                    if (currentClaimedIndex >= 0) {
                        // 延後重試而非永久標記完成，避免留下空洞
                        int blockedIndex = currentClaimedIndex;
                        boolean deferred = job.deferBlock(blockedIndex, bot.getBotId(), 2500L, 4);
                        currentClaimedIndex = -1;
                        lastClaimedIndexForMove = -1;
                        moveAttemptsTicks = 0;
                        if (job.tryConsumeIdleWarnCooldown(IDLE_WARN_COOLDOWN_MS)) {
                            String posText = "(" + target.x() + ", " + target.y() + ", " + target.z() + ")";
                            owner.sendMessage(Component.text(
                                    deferred
                                            ? "方塊 " + posText + " 視線受阻，已暫緩並稍後重試。"
                                            : "方塊 " + posText + " 多次視線受阻，已暫時略過。",
                                    NamedTextColor.YELLOW
                            ));
                        }
                        if (!deferred) {
                            cooldownTicks = 1;
                        }
                    } else {
                        job.advanceIndex();
                    }
                }
                return;
            }
            losBlockedTicks = 0;
        }

        if (material.isAir()) {
            Material oldType = block.getType();
            // 禁止透過 fill air 瞬間破壞基岩、終界傳送門框架、指令方塊等不可破壞方塊
            if (oldType.getHardness() < 0.0f) {
                warnUnbreakable(owner);
                skipCurrentBlock(bot);
                return;
            }
            // 生存模式下禁止透過 fill air 直接清除容器或方塊實體，避免遺失物品與繞過挖掘時間
            if (bot.getMode() == BotMode.SURVIVAL && block.getState() instanceof TileState) {
                warnTileState(owner);
                skipCurrentBlock(bot);
                return;
            }
            if (!prot.canBreak(owner, block)) {
                warnNoPermission(owner);
                skipCurrentBlock(bot);
                return;
            }
            BlockData oldData = block.getBlockData();
            // 施工期間停用物理更新，避免相鄰雙格草、火把、告示牌等因更新而脫落造成驗收死迴圈
            block.setType(Material.AIR, false);
            cp.logRemoval(owner.getName(), block.getLocation(), oldType, oldData);
            villager.swingMainHand();
            tempObstacles.restoreAll(villager, owner, cp, prot);
            job.incrementPlacedCount();
            resolveCurrentBlock(bot);
            cooldownTicks = Math.max(1, config.getFillIntervalTicks());
            savePeriodically();
            return;
        }

        // 先檢查擁有者是否有放置權限
        if (!prot.canPlace(owner, block, material)) {
            warnNoPermission(owner);
            skipCurrentBlock(bot);
            return;
        }

        if (bot.getMode() == BotMode.SURVIVAL) {
            if (!botManager.consumeMaterialFromBot(bot, material)) {
                Map<Material, Integer> missing = job.calculateMissingMaterials(
                        world,
                        botManager.getCombinedInventorySnapshot(bot.getOwnerUuid(), bot)
                );
                adapter.setMainHandItem(villager, null);
                // 同步暫停所有執行同一建築專案的協作隨從，避免只有單一隻停止或重複跳缺料通知
                botManager.pauseAllWorkersForBuild(bot.getOwnerUuid(), job);
                bot.setPaused(true);

                Component msg = Component.text("隨從背包缺少：", NamedTextColor.YELLOW)
                        .append(missing.isEmpty()
                                ? InventoryHelper.itemName(material).color(NamedTextColor.WHITE)
                                : InventoryHelper.formatMissingMaterials(missing))
                        .append(Component.text("！已暫停並保留進度，補料後請於建築管理面板或輸入 /avillager resume 繼續。", NamedTextColor.YELLOW));
                owner.sendMessage(msg);
                botManager.saveAll();
                return;
            }
        }

        adapter.setMainHandItem(villager, toHandItem(material));
        placePlannedBlockNoPhysics(block, material);
        cp.logPlacement(owner.getName(), block.getLocation(), material, block.getBlockData());
        villager.swingMainHand();
        world.playSound(blockCenter, block.getBlockSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.8f, 1.0f);
        tempObstacles.restoreAll(villager, owner, cp, prot);

        job.incrementPlacedCount();
        resolveCurrentBlock(bot);
        cooldownTicks = Math.max(1, config.getFillIntervalTicks());
        savePeriodically();
    }

    private void resolveCurrentBlock(BotInstance bot) {
        moveAttemptsTicks = 0;
        lastClaimedIndexForMove = -1;
        if (currentClaimedIndex >= 0) {
            job.markIndexResolved(currentClaimedIndex);
            currentClaimedIndex = -1;
        } else {
            job.advanceIndex();
        }
    }

    private void skipCurrentBlock(BotInstance bot) {
        moveAttemptsTicks = 0;
        lastClaimedIndexForMove = -1;
        if (currentClaimedIndex >= 0) {
            job.markSkipped(currentClaimedIndex);
            currentClaimedIndex = -1;
        } else {
            job.markSkipped(job.getIndex());
        }
    }

    private static final int MAX_VERIFY_REOPENS = 3;
    private static final int MAX_VERIFY_SAMPLES = 3;

    private record VerifyResult(int reopened, int skipped, List<String> reopenedSamples, List<String> skippedSamples) {
    }

    /**
     * 最終完整性驗證：掃描所有已載入區塊中的藍圖座標，
     * 若發現仍缺少方塊或殘留錯誤方塊（如泥土洞），自動重新開啟並補建。
     */
    private VerifyResult verifyAndReopenMismatches(World world, UUID ownerUuid) {
        List<HouseBlueprint.PlannedBlock> plan = job.getPlan();
        int reopened = 0;
        int skipped = 0;
        List<String> reopenedSamples = new ArrayList<>();
        List<String> skippedSamples = new ArrayList<>();
        UUID worldUuid = job.getWorldUuid();
        for (int i = 0; i < plan.size(); i++) {
            if (job.isSkipped(i)) {
                continue;
            }
            HouseBlueprint.PlannedBlock planned = plan.get(i);
            if (!world.isChunkLoaded(planned.x() >> 4, planned.z() >> 4)) {
                continue;
            }
            if (botManager.isActiveTempObstacle(ownerUuid, worldUuid, planned.x(), planned.y(), planned.z())) {
                continue;
            }
            Material actual = world.getBlockAt(planned.x(), planned.y(), planned.z()).getType();
            Material desired = planned.material();
            boolean matches = isEquivalentForVerify(actual, desired);
            if (!matches) {
                String desc = formatMismatch(planned, actual, desired);
                if (job.reopenForVerify(i, MAX_VERIFY_REOPENS)) {
                    reopened++;
                    if (reopenedSamples.size() < MAX_VERIFY_SAMPLES) {
                        reopenedSamples.add(desc);
                    }
                } else {
                    skipped++;
                    if (skippedSamples.size() < MAX_VERIFY_SAMPLES) {
                        skippedSamples.add(desc);
                    }
                }
            }
        }
        return new VerifyResult(reopened, skipped, reopenedSamples, skippedSamples);
    }

    /**
     * 逐層即時驗收：檢查指定 Y 層已載入區塊內所有非略過方塊是否與藍圖一致。
     * 略過暫時墊腳方塊（鷹架）與其他隨從暫時挖開的障礙方塊，避免施工途中誤判與互相重開死鎖。
     */
    private VerifyResult verifyAndReopenLayer(World world, UUID ownerUuid, int layerY) {
        List<HouseBlueprint.PlannedBlock> plan = job.getPlan();
        int reopened = 0;
        int skipped = 0;
        List<String> reopenedSamples = new ArrayList<>();
        List<String> skippedSamples = new ArrayList<>();
        UUID worldUuid = job.getWorldUuid();
        for (int i = 0; i < plan.size(); i++) {
            HouseBlueprint.PlannedBlock planned = plan.get(i);
            if (planned.y() != layerY || job.isSkipped(i)) {
                continue;
            }
            if (!world.isChunkLoaded(planned.x() >> 4, planned.z() >> 4)) {
                continue;
            }
            if (botManager.isPersistedBuildScaffold(ownerUuid, worldUuid, planned.x(), planned.y(), planned.z())) {
                continue;
            }
            if (botManager.isActiveTempObstacle(ownerUuid, worldUuid, planned.x(), planned.y(), planned.z())) {
                continue;
            }
            Material actual = world.getBlockAt(planned.x(), planned.y(), planned.z()).getType();
            Material desired = planned.material();
            boolean matches = isEquivalentForVerify(actual, desired);
            if (!matches) {
                String desc = formatMismatch(planned, actual, desired);
                if (job.reopenForVerify(i, MAX_VERIFY_REOPENS)) {
                    reopened++;
                    if (reopenedSamples.size() < MAX_VERIFY_SAMPLES) {
                        reopenedSamples.add(desc);
                    }
                } else {
                    skipped++;
                    if (skippedSamples.size() < MAX_VERIFY_SAMPLES) {
                        skippedSamples.add(desc);
                    }
                }
            }
        }
        return new VerifyResult(reopened, skipped, reopenedSamples, skippedSamples);
    }

    private static String formatMismatch(HouseBlueprint.PlannedBlock planned, Material actual, Material desired) {
        return "(" + planned.x() + "," + planned.y() + "," + planned.z() + ") "
                + actual.name() + "→" + desired.name();
    }

    public boolean hasTempObstacle(UUID worldUuid, int x, int y, int z) {
        return tempObstacles.contains(worldUuid, x, y, z);
    }

    private HouseBlueprint.PlannedBlock findNextTarget(World world, Player owner, BotInstance bot) {
        List<HouseBlueprint.PlannedBlock> plan = job.getPlan();

        // 若目前已有認領的方塊，先確認它是否仍然需要施工
        if (currentClaimedIndex >= 0 && currentClaimedIndex < plan.size()) {
            if (!job.isIndexResolved(currentClaimedIndex)) {
                HouseBlueprint.PlannedBlock claimed = plan.get(currentClaimedIndex);
                if (world.isChunkLoaded(claimed.x() >> 4, claimed.z() >> 4)) {
                    Block block = world.getBlockAt(claimed.x(), claimed.y(), claimed.z());
                    Material desired = claimed.material();
                    if (isEquivalentForVerify(block.getType(), desired)) {
                        job.markIndexResolved(currentClaimedIndex);
                        currentClaimedIndex = -1;
                    } else {
                        return claimed;
                    }
                } else {
                    if (!warnedUnloadedChunk) {
                        owner.sendMessage(Component.text("目標區塊未載入，已自動暫停" + job.getLabel() + "任務。", NamedTextColor.YELLOW));
                        warnedUnloadedChunk = true;
                    }
                    job.setPaused(true);
                    bot.setPaused(true);
                    return null;
                }
            } else {
                currentClaimedIndex = -1;
            }
        }

        // 嚴格逐層鎖定：先找出目前最低尚未完成的 Y 層，並驗證所有較低樓層已真正完成
        Integer currentLayerY = job.getLowestUnresolvedLayerY();
        if (currentLayerY == null) {
            return null;
        }
        Integer unverifiedLayerY = job.getUnverifiedLayerBelow(currentLayerY);
        while (unverifiedLayerY != null) {
            VerifyResult verify = verifyAndReopenLayer(world, bot.getOwnerUuid(), unverifiedLayerY);
            if (verify.skipped() > 0) {
                owner.sendMessage(Component.text(
                        "建築「" + job.getLabel() + "」第 " + unverifiedLayerY + " 層有 " + verify.skipped()
                                + " 格多次補建後仍不符（可能受方塊物理或相鄰方塊影響），已略過避免卡死："
                                + String.join("、", verify.skippedSamples()),
                        NamedTextColor.YELLOW
                ));
                botManager.markDirty();
            }
            if (verify.reopened() > 0) {
                if (job.tryConsumeLayerWarnCooldown(IDLE_WARN_COOLDOWN_MS)) {
                    String detail = verify.reopenedSamples().isEmpty()
                            ? ""
                            : "（" + String.join("、", verify.reopenedSamples()) + "）";
                    owner.sendMessage(Component.text(
                            "建築「" + job.getLabel() + "」第 " + unverifiedLayerY + " 層驗收發現 "
                                    + verify.reopened() + " 格未完成或材質不符" + detail + "，已重新開啟並優先補齊。",
                            NamedTextColor.YELLOW
                    ));
                }
                botManager.markDirty();
                currentLayerY = job.getLowestUnresolvedLayerY();
                if (currentLayerY == null) {
                    return null;
                }
                break;
            }
            if (job.tryMarkLayerVerifiedOnce(unverifiedLayerY)) {
                owner.sendMessage(Component.text(
                        "建築「" + job.getLabel() + "」第 " + unverifiedLayerY + " 層已驗收通過，進入第 " + currentLayerY + " 層。",
                        NamedTextColor.GREEN
                ));
            }
            unverifiedLayerY = job.getUnverifiedLayerBelow(currentLayerY);
        }

        boolean spreadAcrossWorkers = job.getActiveWorkerCount() > 1;
        List<Integer> eligible = spreadAcrossWorkers ? new ArrayList<>() : null;
        int deferredLiquidIndex = -1;
        boolean hitUnloadedChunk = false;

        for (int i = job.getIndex(); i < plan.size(); i++) {
            if (job.isIndexResolved(i) || job.isClaimedByOther(i, bot.getBotId()) || job.isDeferredNow(i)) {
                continue;
            }
            HouseBlueprint.PlannedBlock candidate = plan.get(i);
            // 僅允許施工目前最低未完成層，禁止跨越到上一層把底層包住
            if (candidate.y() != currentLayerY) {
                continue;
            }
            if (spreadAcrossWorkers && eligible.size() >= SPREAD_SCAN_LIMIT) {
                break;
            }
            int chunkX = candidate.x() >> 4;
            int chunkZ = candidate.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                hitUnloadedChunk = true;
                if (spreadAcrossWorkers && !eligible.isEmpty()) {
                    break;
                }
                if (!spreadAcrossWorkers && deferredLiquidIndex >= 0) {
                    if (job.claimIndex(deferredLiquidIndex, bot.getBotId())) {
                        currentClaimedIndex = deferredLiquidIndex;
                        return plan.get(deferredLiquidIndex);
                    }
                    deferredLiquidIndex = -1;
                }
                if (!warnedUnloadedChunk) {
                    owner.sendMessage(Component.text("目標區塊未載入，已自動暫停" + job.getLabel() + "任務。", NamedTextColor.YELLOW));
                    warnedUnloadedChunk = true;
                }
                job.setPaused(true);
                bot.setPaused(true);
                return null;
            }
            warnedUnloadedChunk = false;

            Block block = world.getBlockAt(candidate.x(), candidate.y(), candidate.z());
            Material current = block.getType();
            Material desired = candidate.material();

            if (isEquivalentForVerify(current, desired)) {
                job.markIndexResolved(i);
                continue;
            }
            if (!spreadAcrossWorkers) {
                // 同層優先放置非液體方塊（牆體／地板／床），避免水在邊框完成前溢出平台
                if (isLiquidMaterial(desired)) {
                    if (deferredLiquidIndex < 0) {
                        deferredLiquidIndex = i;
                    }
                    continue;
                }
                if (job.claimIndex(i, bot.getBotId())) {
                    currentClaimedIndex = i;
                    return candidate;
                }
            } else {
                eligible.add(i);
            }
        }

        if (!spreadAcrossWorkers && deferredLiquidIndex >= 0) {
            if (job.claimIndex(deferredLiquidIndex, bot.getBotId())) {
                currentClaimedIndex = deferredLiquidIndex;
                return plan.get(deferredLiquidIndex);
            }
        }

        if (spreadAcrossWorkers && !eligible.isEmpty()) {
            // 多隨從協作時同樣優先分派同層非液體方塊，避免水流干擾尋路
            List<Integer> solidEligible = new ArrayList<>(eligible.size());
            for (int idx : eligible) {
                if (!isLiquidMaterial(plan.get(idx).material())) {
                    solidEligible.add(idx);
                }
            }
            List<Integer> pool = solidEligible.isEmpty() ? eligible : solidEligible;
            LivingEntity entity = bot.getEntity();
            double botX = entity != null ? entity.getLocation().getX() : 0.0;
            double botZ = entity != null ? entity.getLocation().getZ() : 0.0;
            int picked = job.pickSpreadCandidate(pool, bot.getBotId(), botX, botZ, MIN_WORKER_SEPARATION);
            if (picked >= 0 && job.claimIndex(picked, bot.getBotId())) {
                currentClaimedIndex = picked;
                return plan.get(picked);
            }
        }

        if (hitUnloadedChunk && !warnedUnloadedChunk) {
            owner.sendMessage(Component.text("目標區塊未載入，已自動暫停" + job.getLabel() + "任務。", NamedTextColor.YELLOW));
            warnedUnloadedChunk = true;
            job.setPaused(true);
            bot.setPaused(true);
        }
        return null;
    }

    private static boolean isAirMaterial(Material material) {
        return material == Material.AIR || material == Material.CAVE_AIR || material == Material.VOID_AIR;
    }

    private static boolean isLiquidMaterial(Material material) {
        return material == Material.WATER || material == Material.LAVA;
    }

    /**
     * 以停用物理更新（{@code applyPhysics = false}）方式放置方塊，避免相鄰植物、火把、告示牌等因更新脫落而死迴圈。
     * 若目標為雙格高植物（如 {@code TALL_GRASS}），自動依下方是否為同種植物設定上／下半部 {@link Bisected.Half}。
     */
    private static void placePlannedBlockNoPhysics(Block block, Material material) {
        block.setType(material, false);
        if (!isDoubleTallPlant(material)) {
            return;
        }
        BlockData data = block.getBlockData();
        if (data instanceof Bisected bisected) {
            Block below = block.getWorld().getBlockAt(block.getX(), block.getY() - 1, block.getZ());
            bisected.setHalf(below.getType() == material ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            block.setBlockData(bisected, false);
        }
    }

    /**
     * 判斷是否為需要配對上下兩半的雙格高植物。
     */
    static boolean isDoubleTallPlant(Material material) {
        if (material == null) {
            return false;
        }
        return switch (material) {
            case TALL_GRASS, LARGE_FERN, SUNFLOWER, LILAC, ROSE_BUSH, PEONY, TALL_SEAGRASS -> true;
            default -> false;
        };
    }

    /**
     * 驗收比對：允許部分容易受環境干擾而退化的同類草地／植物（如高草↔短草、草地↔泥土）視為等效通過，
     * 避免建築卡在無限重開與補放死迴圈。
     */
    static boolean isEquivalentForVerify(Material actual, Material desired) {
        if (desired == null) {
            return true;
        }
        if (isAirMaterial(desired)) {
            return actual == null || isAirMaterial(actual);
        }
        if (actual == desired) {
            return true;
        }
        return (desired == Material.TALL_GRASS && actual == Material.SHORT_GRASS)
                || (desired == Material.LARGE_FERN && actual == Material.FERN)
                || (desired == Material.GRASS_BLOCK && actual == Material.DIRT)
                || (desired == Material.DIRT_PATH && actual == Material.DIRT);
    }

    private static ItemStack toHandItem(Material material) {
        if (material == null || material.isAir()) {
            return null;
        }
        Material invMat = InventoryHelper.toInventoryMaterial(material);
        if (invMat != null && invMat.isItem()) {
            return new ItemStack(invMat);
        }
        return switch (material) {
            case WATER -> new ItemStack(Material.WATER_BUCKET);
            case LAVA -> new ItemStack(Material.LAVA_BUCKET);
            case POWDER_SNOW -> new ItemStack(Material.POWDER_SNOW_BUCKET);
            default -> null;
        };
    }

    private void warnNoPermission(Player owner) {
        if (!warnedPermission) {
            owner.sendMessage(Component.text("偵測到無領地或世界保護權限，隨從將跳過受保護的方塊。", NamedTextColor.RED));
            warnedPermission = true;
        }
    }

    private void warnUnbreakable(Player owner) {
        if (!warnedUnbreakable) {
            owner.sendMessage(Component.text("偵測到不可破壞的方塊（如基岩或指令方塊），隨從已自動略過。", NamedTextColor.RED));
            warnedUnbreakable = true;
        }
    }

    private void warnTileState(Player owner) {
        if (!warnedTileState) {
            owner.sendMessage(Component.text("生存模式下禁止透過 fill air 清除容器或方塊實體，隨從已自動略過。", NamedTextColor.RED));
            warnedTileState = true;
        }
    }

    private void savePeriodically() {
        if (job.getPlacedCount() % SAVE_EVERY_BLOCKS == 0) {
            botManager.markDirty();
        }
    }

    @Override
    public void stop(BotInstance bot) {
        if (currentClaimedIndex >= 0) {
            job.releaseClaim(currentClaimedIndex, bot.getBotId());
            currentClaimedIndex = -1;
        }
        lastClaimedIndexForMove = -1;
        moveAttemptsTicks = 0;
        job.removeWorker(bot.getBotId());

        LivingEntity villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        tempObstacles.restoreAll(villager, owner, botManager.getCoreProtect(), botManager.getProtection());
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
        return "FILL";
    }

    @Override
    public String getStatusText() {
        return job.getLabel() + "中（" + job.formatProgress() + "）";
    }
}
