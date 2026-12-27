package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * 村民移動輔助器：
 * - 除跟隨玩家外，嚴禁直接傳送村民到目標方塊。
 * - 當尋路卡住或高低差無法抵達時，會自動墊暫時方塊（優先取用背包土/圓石等，無可用時依設定使用暫時泥土）並爬升/搭橋過去。
 * - 移動完成或任務停止/暫停時，會自動挖回所有墊過的暫時方塊並歸還背包，同步寫入 CoreProtect 與檢查領地權限。
 */
public final class VillagerMover {

    private static final int STUCK_BEFORE_SCAFFOLD_TICKS = 10;
    private static final int NO_PROGRESS_BEFORE_SCAFFOLD_TICKS = 18;
    private static final int SCAFFOLD_COOLDOWN_TICKS = 6;
    private static final int BARITONE_REPLAN_COOLDOWN_TICKS = 16;
    private static final int PILLAR_PATHFIND_PAUSE_TICKS = 6;
    private static final double MIN_PROGRESS_DIST_SQ = 0.20;
    private static final double TARGET_CHANGE_DIST_SQ = 2.25;
    private static final double CLIMB_DY_THRESHOLD = 1.1;
    private static final int MAX_ACTIVE_SCAFFOLDS = 32;
    private static final int MAX_ACTIVE_BUILD_SCAFFOLDS = 128;
    private static final int MAX_KEEP_COLUMN_HEIGHT = 12;
    private static final double HIGH_FALL_GUARD_DEPTH = 2;

    private static final List<Material> PREFERRED_SCAFFOLDS = List.of(
            Material.DIRT,
            Material.COBBLESTONE,
            Material.NETHERRACK,
            Material.COBBLED_DEEPSLATE,
            Material.OAK_PLANKS,
            Material.SPRUCE_PLANKS,
            Material.STONE
    );

    public record ScaffoldBlock(
            UUID worldUuid,
            int x,
            int y,
            int z,
            Material material,
            BlockData originalData,
            boolean consumedFromInventory
    ) {
        public boolean samePosition(ScaffoldBlock other) {
            return other != null
                    && worldUuid.equals(other.worldUuid)
                    && x == other.x
                    && y == other.y
                    && z == other.z;
        }
    }

    public record StepOffset(int dx, int dz) {
    }

    /**
     * 讓外部（例如 {@link FillAction}）標記「這個座標本來就應該保留該材質（例如藍圖本身就需要泥土）」，
     * 避免回收暫時墊腳泥土時誤把真正要放的藍圖方塊還原掉。
     */
    @FunctionalInterface
    public interface KeepBlockChecker {
        boolean shouldKeep(UUID worldUuid, int x, int y, int z, Material material);
    }

    private final Deque<ScaffoldBlock> placedScaffolds = new ArrayDeque<>();
    private final boolean allowFreeScaffold;
    private final boolean keepScaffoldsUntilCleanup;
    private final int maxActiveScaffolds;
    private KeepBlockChecker keepBlockChecker;
    private TempObstacleManager tempObstacles;
    private boolean persistScaffoldsInManager = false;

    private Location lastPosition = null;
    private Location lastTarget = null;
    private double bestDistSq = Double.MAX_VALUE;
    private int stuckTicks = 0;
    private int noProgressTicks = 0;
    private int scaffoldCooldown = 0;
    private int pathfindPauseTicks = 0;
    private int repathCooldown = 0;
    private List<BaritonePathfinder.PathStep> currentPath = List.of();
    private int pathIndex = 0;
    private int pathReplanCooldown = 0;
    private int stepStuckTicks = 0;
    private int baritoneReplanFailures = 0;

    public VillagerMover(boolean allowFreeScaffold) {
        this(allowFreeScaffold, false);
    }

    public VillagerMover(boolean allowFreeScaffold, boolean keepScaffoldsUntilCleanup) {
        this.allowFreeScaffold = allowFreeScaffold;
        this.keepScaffoldsUntilCleanup = keepScaffoldsUntilCleanup;
        this.maxActiveScaffolds = keepScaffoldsUntilCleanup ? MAX_ACTIVE_BUILD_SCAFFOLDS : MAX_ACTIVE_SCAFFOLDS;
    }

    public void setKeepBlockChecker(KeepBlockChecker keepBlockChecker) {
        this.keepBlockChecker = keepBlockChecker;
    }

    public void setTempObstacleManager(TempObstacleManager tempObstacles) {
        this.tempObstacles = tempObstacles;
    }

    public void setPersistScaffoldsInManager(boolean persistScaffoldsInManager) {
        this.persistScaffoldsInManager = persistScaffoldsInManager;
    }

    /**
     * 判斷在高空施工時，目標位置位於上方且水平距離已經夠近時是否應主動墊高（不必等卡住）。
     */
    static boolean shouldProactivelyPillar(double dy, double horizDist, double reach, int scaffoldCooldown) {
        if (scaffoldCooldown > 0) {
            return false;
        }
        return dy > CLIMB_DY_THRESHOLD && horizDist <= reach + 1.5;
    }

    /**
     * 判斷前方支撐方塊是否形成需要墊橋的高空落差（連續 {@code minDrop} 格以上可穿過）。
     */
    static boolean isDropRequiringBridge(boolean below1Passable, boolean below2Passable) {
        return below1Passable && below2Passable;
    }

    /**
     * 判斷目前是否應觸發墊方塊爬升／搭橋。
     */
    static boolean shouldTriggerScaffold(int stuckTicks, int noProgressTicks, int scaffoldCooldown) {
        if (scaffoldCooldown > 0) {
            return false;
        }
        return stuckTicks >= STUCK_BEFORE_SCAFFOLD_TICKS
                || noProgressTicks >= NO_PROGRESS_BEFORE_SCAFFOLD_TICKS;
    }

    /**
     * 依目標相對方向產生候選水平步進方向（避免 dx/dz 為 0 時退回原地）。
     */
    static List<StepOffset> candidateStepOffsets(double dx, double dz) {
        List<StepOffset> offsets = new ArrayList<>(4);
        if (Math.abs(dx) >= Math.abs(dz)) {
            if (Math.abs(dx) > 0.05) {
                offsets.add(new StepOffset(dx > 0 ? 1 : -1, 0));
            }
            if (Math.abs(dz) > 0.05) {
                offsets.add(new StepOffset(0, dz > 0 ? 1 : -1));
            }
        } else {
            if (Math.abs(dz) > 0.05) {
                offsets.add(new StepOffset(0, dz > 0 ? 1 : -1));
            }
            if (Math.abs(dx) > 0.05) {
                offsets.add(new StepOffset(dx > 0 ? 1 : -1, 0));
            }
        }
        for (StepOffset fallback : List.of(
                new StepOffset(1, 0),
                new StepOffset(-1, 0),
                new StepOffset(0, 1),
                new StepOffset(0, -1)
        )) {
            if (!offsets.contains(fallback)) {
                offsets.add(fallback);
            }
        }
        return offsets;
    }

    /**
     * 判斷 Baritone 尋路連續卡住時是否應強制切換至回退移動與墊方塊逃脫。
     */
    static boolean shouldEscalateToFallback(
            int baritoneReplanFailures,
            int stuckTicks,
            int noProgressTicks,
            int scaffoldCooldown
    ) {
        if (scaffoldCooldown > 0) {
            return false;
        }
        return baritoneReplanFailures >= 2
                || stuckTicks >= STUCK_BEFORE_SCAFFOLD_TICKS
                || noProgressTicks >= NO_PROGRESS_BEFORE_SCAFFOLD_TICKS;
    }

    /**
     * 判斷是否應清除 Baritone 連續重規劃失敗計數：
     * 只有「實際更靠近目標」或「成功墊出方塊」時才歸零，避免來回走動時不斷重置導致活鎖。
     */
    static boolean shouldResetReplanFailures(boolean distImproved, boolean scaffoldPlaced) {
        return distImproved || scaffoldPlaced;
    }

    /**
     * 清除目前的尋路快取與卡住追蹤狀態（例如任務釋放認領、切換目標時呼叫）。
     */
    public void resetNavigation() {
        resetProgressTracking();
    }

    /**
     * 驅動村民朝目標座標移動（不傳送至施工目標）。
     * 若距離已在 {@code reach} 內，會回傳 true。
     */
    public boolean moveToward(
            BotInstance bot,
            Player owner,
            Location targetCenter,
            double reach,
            double speed,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        LivingEntity villager = bot.getEntity();
        if (villager == null || targetCenter == null || targetCenter.getWorld() == null) {
            return false;
        }
        if (!villager.getWorld().equals(targetCenter.getWorld())) {
            return false;
        }

        if (scaffoldCooldown > 0) {
            scaffoldCooldown--;
        }
        if (pathfindPauseTicks > 0) {
            pathfindPauseTicks--;
        }
        if (repathCooldown > 0) {
            repathCooldown--;
        }
        if (pathReplanCooldown > 0) {
            pathReplanCooldown--;
        }

        Location current = villager.getLocation();
        double distSqFeet = current.distanceSquared(targetCenter);
        double distSqCenter = current.clone().add(0.0, 1.0, 0.0).distanceSquared(targetCenter);
        double distSq = Math.min(distSqFeet, distSqCenter);
        if (distSq <= reach * reach) {
            BotNavigator.stop(villager);
            resetProgressTracking();
            return true;
        }

        // 切換到新目標時重設距離進度追蹤與尋路快取
        if (lastTarget == null || !lastTarget.getWorld().equals(targetCenter.getWorld())
                || lastTarget.distanceSquared(targetCenter) > TARGET_CHANGE_DIST_SQ) {
            lastTarget = targetCenter.clone();
            bestDistSq = distSq;
            noProgressTicks = 0;
            stuckTicks = 0;
            lastPosition = current.clone();
            repathCooldown = 0;
            currentPath = List.of();
            pathIndex = 0;
            pathReplanCooldown = 0;
            stepStuckTicks = 0;
            baritoneReplanFailures = 0;
        }

        // 高空作業防摔：若腳下懸空且即將下墜，立刻在腳下補墊腳方塊並歸零摔落距離
        if (keepScaffoldsUntilCleanup && ensureFootingSafety(bot, owner, villager, targetCenter, botManager, coreProtect, protection)) {
            scaffoldCooldown = Math.max(scaffoldCooldown, 2);
        }

        // 優先使用借鏡 Baritone 的 3D A* 尋路（避開網格空隙、繞牆、自動規劃搭橋與墊柱）
        // 注意：不可提早 return，必須繼續追蹤 stuckTicks / noProgressTicks，避免尋路反覆重規劃造成活鎖
        boolean usedBaritone = false;
        if (pathfindPauseTicks <= 0) {
            usedBaritone = followBaritonePath(bot, owner, villager, current, targetCenter, reach, speed, botManager, coreProtect, protection);
        }

        if (!usedBaritone) {
            // 高空施工目標在正上方附近時，主動墊腳爬升，不必等卡住繞圈
            double dyToTarget = targetCenter.getY() - current.getY();
            double horizToTarget = Math.hypot(targetCenter.getX() - current.getX(), targetCenter.getZ() - current.getZ());
            if (keepScaffoldsUntilCleanup && shouldProactivelyPillar(dyToTarget, horizToTarget, reach, scaffoldCooldown)) {
                if (tryPlaceScaffoldStep(bot, owner, villager, targetCenter, botManager, coreProtect, protection)) {
                    stuckTicks = 0;
                    noProgressTicks = 0;
                    scaffoldCooldown = SCAFFOLD_COOLDOWN_TICKS;
                    bestDistSq = villager.getLocation().distanceSquared(targetCenter);
                    lastPosition = villager.getLocation().clone();
                    return false;
                }
            }

            // 剛墊完腳時暫停導航數 tick，避免把隨從往旁邊拉下柱子
            if (pathfindPauseTicks <= 0 && repathCooldown <= 0) {
                BotNavigator.moveToward(villager, targetCenter, speed);
                repathCooldown = 4;
            }
        }

        // 偵測是否原地卡住（Baritone 與回退移動皆納入追蹤，徹底避免活鎖）
        // 注意：來回走動超過 MIN_PROGRESS_DIST_SQ 時僅重置 stuckTicks，不重置 baritoneReplanFailures，
        // 避免隨從在牆角/坑邊反覆踱步時永遠無法升級脫困或釋放認領。
        if (lastPosition != null && lastPosition.getWorld().equals(current.getWorld())
                && lastPosition.distanceSquared(current) < MIN_PROGRESS_DIST_SQ) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
            lastPosition = current.clone();
            if (!keepScaffoldsUntilCleanup) {
                cleanupFarScaffolds(bot, owner, botManager, coreProtect, protection, 4.5);
            }
        }

        // 偵測是否在目標附近徘徊但實際沒有靠近（例如在高牆下繞圈或被水流推開）
        boolean distImproved = distSq + 0.15 < bestDistSq;
        if (distImproved) {
            bestDistSq = distSq;
            noProgressTicks = 0;
            if (shouldResetReplanFailures(true, false)) {
                baritoneReplanFailures = 0;
            }
        } else {
            noProgressTicks++;
        }

        boolean shouldScaffold = usedBaritone
                ? shouldEscalateToFallback(baritoneReplanFailures, stuckTicks, noProgressTicks, scaffoldCooldown)
                : shouldTriggerScaffold(stuckTicks, noProgressTicks, scaffoldCooldown);
        if (shouldScaffold) {
            // 若 Baritone 路線卡死，先清除舊路徑並拉長重規劃冷卻，讓墊方塊與直線回退有足夠時間脫困
            if (usedBaritone) {
                currentPath = List.of();
                pathIndex = 0;
                pathReplanCooldown = BARITONE_REPLAN_COOLDOWN_TICKS;
                stepStuckTicks = 0;
            }
            boolean placed = tryPlaceScaffoldStep(bot, owner, villager, targetCenter, botManager, coreProtect, protection);
            stuckTicks = 0;
            noProgressTicks = 0;
            scaffoldCooldown = SCAFFOLD_COOLDOWN_TICKS;
            if (shouldResetReplanFailures(false, placed)) {
                baritoneReplanFailures = 0;
                bestDistSq = villager.getLocation().distanceSquared(targetCenter);
                lastPosition = villager.getLocation().clone();
            } else {
                // 墊方塊脫困失敗時不可歸零失敗計數，保留升級訊號避免無限來回重試
                baritoneReplanFailures++;
            }
        }

        return false;
    }

    private boolean tryPlaceScaffoldStep(
            BotInstance bot,
            Player owner,
            LivingEntity villager,
            Location targetCenter,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        if (placedScaffolds.size() >= maxActiveScaffolds) {
            cleanupOldestScaffold(bot, owner, botManager, coreProtect, protection);
        }

        World world = villager.getWorld();
        Location loc = villager.getLocation();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();

        double dy = targetCenter.getY() - loc.getY();
        double dx = targetCenter.getX() - loc.getX();
        double dz = targetCenter.getZ() - loc.getZ();

        // 1. 需要向上爬升：優先在腳下垂直墊柱，並讓村民站上新方塊頂部
        if (dy > CLIMB_DY_THRESHOLD) {
            Block feetBlock = world.getBlockAt(bx, by, bz);
            if (hasVillagerHeadroom(world, bx, by + 1, bz)
                    && isReplaceable(feetBlock)
                    && canPlaceScaffold(owner, feetBlock, protection)) {
                if (placeScaffold(bot, owner, villager, feetBlock, botManager, coreProtect)) {
                    liftVillagerOntoBlock(villager, bx, by + 1, bz);
                    return true;
                }
            }

            // 若腳下不可替換或正上方被擋住，改找相鄰可墊升且上方淨空的欄位
            for (StepOffset offset : candidateStepOffsets(dx, dz)) {
                int nx = bx + offset.dx();
                int nz = bz + offset.dz();
                Block neighborFeet = world.getBlockAt(nx, by, nz);
                if (hasVillagerHeadroom(world, nx, by + 1, nz)
                        && isReplaceable(neighborFeet)
                        && canPlaceScaffold(owner, neighborFeet, protection)) {
                    if (placeScaffold(bot, owner, villager, neighborFeet, botManager, coreProtect)) {
                        liftVillagerOntoBlock(villager, nx, by + 1, nz);
                        return true;
                    }
                }
            }
        }

        // 2. 水平跨越缺口或低地：在前方腳下一格墊橋
        double horizLen = Math.hypot(dx, dz);
        if (horizLen > 0.35) {
            StepOffset primary = candidateStepOffsets(dx, dz).get(0);
            int nx = bx + primary.dx();
            int nz = bz + primary.dz();
            Block bridgeBlock = world.getBlockAt(nx, by - 1, nz);
            if (hasVillagerHeadroom(world, nx, by, nz)
                    && isReplaceable(bridgeBlock)
                    && canPlaceScaffold(owner, bridgeBlock, protection)) {
                if (placeScaffold(bot, owner, villager, bridgeBlock, botManager, coreProtect)) {
                    villager.setVelocity(new Vector(primary.dx() * 0.30, 0.16, primary.dz() * 0.30));
                    pathfindPauseTicks = 3;
                    return true;
                }
            }
            // 若前方有障礙物且目標更高，墊前方同一層幫助跨越
            Block stepBlock = world.getBlockAt(nx, by, nz);
            if (dy >= -0.2
                    && hasVillagerHeadroom(world, nx, by + 1, nz)
                    && isReplaceable(stepBlock)
                    && canPlaceScaffold(owner, stepBlock, protection)) {
                if (placeScaffold(bot, owner, villager, stepBlock, botManager, coreProtect)) {
                    liftVillagerOntoBlock(villager, nx, by + 1, nz);
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 高空防摔保護：
     * 1. 若隨從正懸空下墜（腳下 1 格為空氣/可穿透），立即在腳下放墊腳方塊接住並清除摔落距離。
     * 2. 若朝目標方向前進的下一格有 2 格以上落差，提前在該處腳下放暫時橋面避免走下懸崖。
     */
    private boolean ensureFootingSafety(
            BotInstance bot,
            Player owner,
            LivingEntity villager,
            Location targetCenter,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        World world = villager.getWorld();
        Location loc = villager.getLocation();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();

        // 1. 腳下懸空保護：防止從高處摔落
        if (!villager.isOnGround() && villager.getVelocity().getY() < -0.05) {
            Block below1 = world.getBlockAt(bx, by - 1, bz);
            Block below2 = by - 2 >= world.getMinHeight() ? world.getBlockAt(bx, by - 2, bz) : null;
            boolean hasDeepDrop = below2 != null && isDropRequiringBridge(below1.isPassable(), below2.isPassable());
            if (hasDeepDrop && isReplaceable(below1) && canPlaceScaffold(owner, below1, protection)) {
                if (placedScaffolds.size() >= maxActiveScaffolds) {
                    cleanupOldestScaffold(bot, owner, botManager, coreProtect, protection);
                }
                if (placeScaffold(bot, owner, villager, below1, botManager, coreProtect)) {
                    villager.setFallDistance(0f);
                    liftVillagerOntoBlock(villager, bx, by, bz);
                    return true;
                }
            }
        }

        // 2. 前方懸崖自動搭橋：避免走向高空目標時走出平台邊緣
        double dx = targetCenter.getX() - loc.getX();
        double dz = targetCenter.getZ() - loc.getZ();
        double dy = targetCenter.getY() - loc.getY();
        double horizLen = Math.hypot(dx, dz);
        if (horizLen > 0.35 && dy >= -HIGH_FALL_GUARD_DEPTH) {
            StepOffset primary = candidateStepOffsets(dx, dz).get(0);
            int nx = bx + primary.dx();
            int nz = bz + primary.dz();
            Block aheadBelow1 = world.getBlockAt(nx, by - 1, nz);
            Block aheadBelow2 = by - 2 >= world.getMinHeight() ? world.getBlockAt(nx, by - 2, nz) : null;
            if (aheadBelow2 != null
                    && isDropRequiringBridge(aheadBelow1.isPassable(), aheadBelow2.isPassable())
                    && isReplaceable(aheadBelow1)
                    && canPlaceScaffold(owner, aheadBelow1, protection)) {
                if (placedScaffolds.size() >= maxActiveScaffolds) {
                    cleanupOldestScaffold(bot, owner, botManager, coreProtect, protection);
                }
                if (placeScaffold(bot, owner, villager, aheadBelow1, botManager, coreProtect)) {
                    villager.setFallDistance(0f);
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 將村民穩定抬升至剛墊好的方塊頂面中心，避免被實體方塊擠到旁邊或卡在方塊內。
     */
    private void liftVillagerOntoBlock(LivingEntity villager, int blockX, int standY, int blockZ) {
        BotNavigator.stop(villager);
        Location cur = villager.getLocation();
        Location standLoc = new Location(villager.getWorld(), blockX + 0.5, standY + 0.02, blockZ + 0.5, cur.getYaw(), cur.getPitch());
        villager.teleport(standLoc);
        villager.setFallDistance(0f);
        villager.setVelocity(new Vector(0, 0, 0));
        pathfindPauseTicks = PILLAR_PATHFIND_PAUSE_TICKS;
        repathCooldown = PILLAR_PATHFIND_PAUSE_TICKS;
    }

    /**
     * 檢查站上 (x, standY, z) 時是否有足夠淨空（村民高 1.95 格）。
     */
    private static boolean hasVillagerHeadroom(World world, int x, int standY, int z) {
        if (standY + 1 >= world.getMaxHeight()) {
            return false;
        }
        Block lower = world.getBlockAt(x, standY, z);
        Block upper = world.getBlockAt(x, standY + 1, z);
        return lower.isPassable() && upper.isPassable();
    }

    /**
     * 執行 Baritone 風格的 3D A* 路徑規劃與單步移動；若已成功驅動本 tick 移動則回傳 true。
     */
    private boolean followBaritonePath(
            BotInstance bot,
            Player owner,
            LivingEntity villager,
            Location current,
            Location targetCenter,
            double reach,
            double speed,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        World world = villager.getWorld();
        if ((currentPath.isEmpty() || pathIndex >= currentPath.size()) && pathReplanCooldown <= 0) {
            BaritonePathfinder.BlockPos start = new BaritonePathfinder.BlockPos(
                    current.getBlockX(), current.getBlockY(), current.getBlockZ()
            );
            boolean allowScaffold = bot.getMode() == BotMode.CREATIVE || allowFreeScaffold
                    || hasAnyScaffoldMaterial(bot, botManager);
            double planReach = Math.max(1.5, reach);
            BaritonePathfinder.WorldQuery query = createWorldQuery(world, owner, protection);
            List<BaritonePathfinder.PathStep> normalPath = BaritonePathfinder.findPath(
                    start,
                    targetCenter.getX(),
                    targetCenter.getY(),
                    targetCenter.getZ(),
                    planReach,
                    query,
                    BaritonePathfinder.PathOptions.defaultBuild(allowScaffold, false)
            );
            currentPath = normalPath;
            // 若一般路線無法進入目標範圍（例如目標在封閉室內），再啟用暫時破牆進出規劃
            if (tempObstacles != null && !BaritonePathfinder.pathReachesGoal(
                    normalPath, targetCenter.getX(), targetCenter.getY(), targetCenter.getZ(), planReach)) {
                List<BaritonePathfinder.PathStep> breachPath = BaritonePathfinder.findPath(
                        start,
                        targetCenter.getX(),
                        targetCenter.getY(),
                        targetCenter.getZ(),
                        planReach,
                        query,
                        BaritonePathfinder.PathOptions.defaultBuild(allowScaffold, true)
                );
                if (BaritonePathfinder.pathReachesGoal(
                        breachPath, targetCenter.getX(), targetCenter.getY(), targetCenter.getZ(), planReach)
                        || isPathCloser(breachPath, normalPath, targetCenter)) {
                    currentPath = breachPath;
                }
            }
            pathIndex = 0;
            stepStuckTicks = 0;
            pathReplanCooldown = currentPath.isEmpty() ? BARITONE_REPLAN_COOLDOWN_TICKS : 8;
        }

        if (currentPath.isEmpty() || pathIndex >= currentPath.size()) {
            return false;
        }

        BaritonePathfinder.PathStep step = currentPath.get(pathIndex);
        Location waypoint = new Location(world, step.x() + 0.5, step.y(), step.z() + 0.5);

        // 若為暫時破牆進出步驟，先依序拆開前方阻擋腳部／頭部的方塊，事後由 TempObstacleManager 放回
        if (step.type() == BaritonePathfinder.StepType.BREAK_THROUGH && tempObstacles != null) {
            Block feetBlock = world.getBlockAt(step.x(), step.y(), step.z());
            Block headBlock = world.getBlockAt(step.x(), step.y() + 1, step.z());
            Block toBreak = !feetBlock.isPassable() ? feetBlock : (!headBlock.isPassable() ? headBlock : null);
            if (toBreak != null) {
                if (scaffoldCooldown > 0) {
                    stepStuckTicks++;
                    return true;
                }
                if (tempObstacles.removeTemporarily(villager, owner, toBreak, coreProtect, protection)) {
                    scaffoldCooldown = Math.max(2, SCAFFOLD_COOLDOWN_TICKS / 2);
                    stepStuckTicks = 0;
                    return true;
                } else {
                    currentPath = List.of();
                    pathReplanCooldown = 10;
                    return false;
                }
            }
        }

        // 若需要暫時墊腳／搭橋，先在指定位置放置暫時方塊（記錄原始 BlockData 供事後還原）
        if (step.needsScaffold()) {
            if (scaffoldCooldown > 0) {
                stepStuckTicks++;
                return true;
            }
            if (placedScaffolds.size() >= maxActiveScaffolds) {
                cleanupOldestScaffold(bot, owner, botManager, coreProtect, protection);
            }
            Block scaffoldBlock = world.getBlockAt(step.scaffoldX(), step.scaffoldY(), step.scaffoldZ());
            if (!scaffoldBlock.getType().isSolid() && isReplaceable(scaffoldBlock)) {
                if (!canPlaceScaffold(owner, scaffoldBlock, protection)
                        || !placeScaffold(bot, owner, villager, scaffoldBlock, botManager, coreProtect)) {
                    currentPath = List.of();
                    pathReplanCooldown = 10;
                    return false;
                }
                scaffoldCooldown = Math.max(2, SCAFFOLD_COOLDOWN_TICKS / 2);
            }
            if (step.type() == BaritonePathfinder.StepType.PILLAR) {
                liftVillagerOntoBlock(villager, step.x(), step.y(), step.z());
                pathIndex++;
                stepStuckTicks = 0;
                return true;
            }
        }

        double horizDistSq = square(current.getX() - waypoint.getX()) + square(current.getZ() - waypoint.getZ());
        double dy = Math.abs(current.getY() - waypoint.getY());
        if (horizDistSq <= 0.30 && dy <= 0.85) {
            pathIndex++;
            stepStuckTicks = 0;
            if (pathIndex >= currentPath.size()) {
                return false;
            }
            step = currentPath.get(pathIndex);
            waypoint = new Location(world, step.x() + 0.5, step.y(), step.z() + 0.5);
        }

        if (step.type() == BaritonePathfinder.StepType.ASCEND && horizDistSq <= 1.9 && step.y() > current.getY() + 0.3) {
            if (hasVillagerHeadroom(world, step.x(), step.y(), step.z())) {
                villager.setVelocity(new Vector(
                        (waypoint.getX() - current.getX()) * 0.25,
                        0.42,
                        (waypoint.getZ() - current.getZ()) * 0.25
                ));
                stepStuckTicks++;
                if (stepStuckTicks >= 16) {
                    liftVillagerOntoBlock(villager, step.x(), step.y(), step.z());
                    pathIndex++;
                    stepStuckTicks = 0;
                }
                return true;
            }
        }

        BotNavigator.moveToward(villager, waypoint, speed);
        stepStuckTicks++;
        if (stepStuckTicks >= 22) {
            // 單步卡太久，放棄舊路徑並留出冷卻時間，讓回退移動與墊方塊逃脫
            currentPath = List.of();
            pathIndex = 0;
            pathReplanCooldown = BARITONE_REPLAN_COOLDOWN_TICKS;
            stepStuckTicks = 0;
            baritoneReplanFailures++;
            return false;
        }
        return true;
    }

    private BaritonePathfinder.WorldQuery createWorldQuery(
            World world,
            Player owner,
            RegionProtectionBridge protection
    ) {
        return new BaritonePathfinder.WorldQuery() {
            @Override
            public boolean isPassable(int x, int y, int z) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                return world.getBlockAt(x, y, z).isPassable();
            }

            @Override
            public boolean isSolidSupport(int x, int y, int z) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                Block b = world.getBlockAt(x, y, z);
                return !b.isPassable() && !b.isLiquid();
            }

            @Override
            public boolean isLiquid(int x, int y, int z) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                return world.getBlockAt(x, y, z).isLiquid();
            }

            @Override
            public boolean isReplaceableForScaffold(int x, int y, int z) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                Block b = world.getBlockAt(x, y, z);
                return isReplaceable(b) && canPlaceScaffold(owner, b, protection);
            }

            @Override
            public boolean isInBounds(int x, int y, int z) {
                return y >= world.getMinHeight() && y < world.getMaxHeight();
            }

            @Override
            public boolean isBreakableForTemp(int x, int y, int z) {
                if (tempObstacles == null || !world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                return tempObstacles.canTemporarilyRemove(owner, world.getBlockAt(x, y, z), protection);
            }
        };
    }

    private static boolean isPathCloser(
            List<BaritonePathfinder.PathStep> candidate,
            List<BaritonePathfinder.PathStep> baseline,
            Location targetCenter
    ) {
        if (candidate == null || candidate.isEmpty()) {
            return false;
        }
        if (baseline == null || baseline.isEmpty()) {
            return true;
        }
        BaritonePathfinder.PathStep cLast = candidate.get(candidate.size() - 1);
        BaritonePathfinder.PathStep bLast = baseline.get(baseline.size() - 1);
        double cDistSq = square(cLast.x() + 0.5 - targetCenter.getX())
                + square(cLast.y() + 1.0 - targetCenter.getY())
                + square(cLast.z() + 0.5 - targetCenter.getZ());
        double bDistSq = square(bLast.x() + 0.5 - targetCenter.getX())
                + square(bLast.y() + 1.0 - targetCenter.getY())
                + square(bLast.z() + 0.5 - targetCenter.getZ());
        return cDistSq + 0.25 < bDistSq;
    }

    /**
     * 判斷某項候選墊腳材質是否可安全消耗：
     * - 若不是進行中建築的建材（{@code requiredForBuild <= 0}），只要背包有就可以用。
     * - 若同時也是建築建材，必須持有量大於剩餘需求量（有多餘的）才能拿來墊腳。
     */
    static boolean canUseAsScaffold(int availableCount, int requiredForBuild) {
        if (availableCount <= 0) {
            return false;
        }
        return availableCount > Math.max(0, requiredForBuild);
    }

    private boolean hasAnyScaffoldMaterial(BotInstance bot, BotManager botManager) {
        if (botManager == null || bot == null) {
            return false;
        }
        ItemStack[] snapshot = botManager.getCombinedInventorySnapshot(bot.getOwnerUuid(), bot);
        BuildJob activeJob = botManager.getBuildJob(bot.getOwnerUuid());
        java.util.Map<Material, Integer> required = (activeJob != null && !activeJob.isCompleted())
                ? activeJob.getRemainingRequiredMaterials()
                : java.util.Collections.emptyMap();
        for (Material candidate : PREFERRED_SCAFFOLDS) {
            int available = com.avery.avillager.core.InventoryHelper.countMaterial(snapshot, candidate);
            int needed = required.getOrDefault(candidate, 0);
            if (canUseAsScaffold(available, needed)) {
                return true;
            }
        }
        return false;
    }

    private static double square(double v) {
        return v * v;
    }

    private void resetProgressTracking() {
        stuckTicks = 0;
        noProgressTicks = 0;
        lastPosition = null;
        lastTarget = null;
        bestDistSq = Double.MAX_VALUE;
        pathfindPauseTicks = 0;
        repathCooldown = 0;
        currentPath = List.of();
        pathIndex = 0;
        pathReplanCooldown = 0;
        stepStuckTicks = 0;
        baritoneReplanFailures = 0;
    }

    private boolean canPlaceScaffold(Player owner, Block block, RegionProtectionBridge protection) {
        if (protection == null || owner == null) {
            return true;
        }
        return protection.canPlace(owner, block, Material.DIRT);
    }

    private boolean placeScaffold(
            BotInstance bot,
            Player owner,
            LivingEntity villager,
            Block block,
            BotManager botManager,
            CoreProtectBridge coreProtect
    ) {
        Material chosen = null;
        boolean consumed = false;

        if (bot.getMode() == BotMode.CREATIVE) {
            chosen = Material.DIRT;
        } else {
            ItemStack[] snapshot = botManager.getCombinedInventorySnapshot(bot.getOwnerUuid(), bot);
            BuildJob activeJob = botManager.getBuildJob(bot.getOwnerUuid());
            java.util.Map<Material, Integer> required = (activeJob != null && !activeJob.isCompleted())
                    ? activeJob.getRemainingRequiredMaterials()
                    : java.util.Collections.emptyMap();
            for (Material candidate : PREFERRED_SCAFFOLDS) {
                int available = com.avery.avillager.core.InventoryHelper.countMaterial(snapshot, candidate);
                int needed = required.getOrDefault(candidate, 0);
                if (!canUseAsScaffold(available, needed)) {
                    continue;
                }
                if (botManager.consumeMaterialFromBot(bot, candidate)) {
                    chosen = candidate;
                    consumed = true;
                    break;
                }
            }
            if (chosen == null && allowFreeScaffold) {
                chosen = Material.DIRT;
                consumed = false;
            }
        }

        if (chosen == null) {
            return false;
        }

        BlockData originalData = block.getBlockData().clone();
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        LineOfSightChecker.lookAt(villager, center);
        block.setType(chosen, false);
        villager.swingMainHand();
        block.getWorld().playSound(center, block.getBlockSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.6f, 1.1f);
        if (coreProtect != null && owner != null) {
            coreProtect.logPlacement(owner.getName(), block.getLocation(), chosen, block.getBlockData());
        }

        ScaffoldBlock record = new ScaffoldBlock(
                block.getWorld().getUID(),
                block.getX(),
                block.getY(),
                block.getZ(),
                chosen,
                originalData,
                consumed
        );
        placedScaffolds.push(record);
        if (persistScaffoldsInManager && botManager != null) {
            botManager.recordBuildScaffold(bot.getOwnerUuid(), record);
        }
        return true;
    }

    /**
     * 回收距離村民已經夠遠的墊方塊（保持現場整潔）。
     */
    public void cleanupFarScaffolds(
            BotInstance bot,
            Player owner,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection,
            double minDistance
    ) {
        LivingEntity villager = bot.getEntity();
        if (villager == null || placedScaffolds.isEmpty()) {
            return;
        }
        Location vLoc = villager.getLocation();
        int vx = vLoc.getBlockX();
        int vy = vLoc.getBlockY();
        int vz = vLoc.getBlockZ();
        double minDistSq = minDistance * minDistance;
        Deque<ScaffoldBlock> keep = new ArrayDeque<>();
        while (!placedScaffolds.isEmpty()) {
            ScaffoldBlock s = placedScaffolds.pop();
            World w = Bukkit.getWorld(s.worldUuid());
            if (w == null || !w.isChunkLoaded(s.x() >> 4, s.z() >> 4)) {
                keep.addLast(s);
                continue;
            }
            boolean supportingCurrentPillar = vLoc.getWorld().equals(w)
                    && s.x() == vx && s.z() == vz
                    && s.y() < vy && (vy - s.y()) <= MAX_KEEP_COLUMN_HEIGHT;
            if (supportingCurrentPillar) {
                keep.addLast(s);
                continue;
            }
            Location sLoc = new Location(w, s.x() + 0.5, s.y() + 0.5, s.z() + 0.5);
            if (!vLoc.getWorld().equals(w) || vLoc.distanceSquared(sLoc) >= minDistSq) {
                removeScaffoldBlock(bot, owner, s, botManager, coreProtect, protection);
            } else {
                keep.addLast(s);
            }
        }
        placedScaffolds.addAll(keep);
    }

    private void cleanupOldestScaffold(
            BotInstance bot,
            Player owner,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        LivingEntity villager = bot.getEntity();
        Location vLoc = villager != null ? villager.getLocation() : null;
        int vx = vLoc != null ? vLoc.getBlockX() : 0;
        int vy = vLoc != null ? vLoc.getBlockY() : 0;
        int vz = vLoc != null ? vLoc.getBlockZ() : 0;

        Deque<ScaffoldBlock> keep = new ArrayDeque<>();
        while (!placedScaffolds.isEmpty()) {
            ScaffoldBlock candidate = placedScaffolds.pollLast();
            boolean supportingBot = vLoc != null
                    && vLoc.getWorld().getUID().equals(candidate.worldUuid())
                    && candidate.x() == vx && candidate.z() == vz
                    && candidate.y() < vy && (vy - candidate.y()) <= MAX_KEEP_COLUMN_HEIGHT;
            if (supportingBot) {
                keep.addFirst(candidate);
                continue;
            }
            removeScaffoldBlock(bot, owner, candidate, botManager, coreProtect, protection);
            break;
        }
        while (!keep.isEmpty()) {
            placedScaffolds.addLast(keep.pollFirst());
        }
    }

    /**
     * 任務結束、暫停或收回隨從時，依 LIFO 順序挖回所有暫時墊方塊並歸還背包。
     */
    public void cleanupAll(
            BotInstance bot,
            Player owner,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        Deque<ScaffoldBlock> pending = new ArrayDeque<>();
        while (!placedScaffolds.isEmpty()) {
            ScaffoldBlock s = placedScaffolds.pop();
            if (!removeScaffoldBlock(bot, owner, s, botManager, coreProtect, protection)) {
                pending.addLast(s);
            }
        }
        placedScaffolds.addAll(pending);
        resetProgressTracking();
    }

    private boolean removeScaffoldBlock(
            BotInstance bot,
            Player owner,
            ScaffoldBlock s,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        World world = Bukkit.getWorld(s.worldUuid());
        if (world == null || !world.isChunkLoaded(s.x() >> 4, s.z() >> 4)) {
            return false;
        }
        Block block = world.getBlockAt(s.x(), s.y(), s.z());
        if (block.getType() != s.material()) {
            if (persistScaffoldsInManager && botManager != null) {
                botManager.removeBuildScaffold(bot.getOwnerUuid(), s);
            }
            return true;
        }
        // 若藍圖本身在此座標就需要放置這個材質（例如原版就是泥土），保留它不還原
        if (keepBlockChecker != null && keepBlockChecker.shouldKeep(s.worldUuid(), s.x(), s.y(), s.z(), s.material())) {
            if (persistScaffoldsInManager && botManager != null) {
                botManager.removeBuildScaffold(bot.getOwnerUuid(), s);
            }
            return true;
        }
        if (protection != null) {
            if (owner == null) {
                return false;
            }
            if (!protection.canBreak(owner, block)) {
                if (persistScaffoldsInManager && botManager != null) {
                    botManager.removeBuildScaffold(bot.getOwnerUuid(), s);
                }
                return true;
            }
        }
        BlockData data = block.getBlockData();
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        if (s.originalData() != null) {
            block.setBlockData(s.originalData(), false);
        } else {
            block.setType(Material.AIR, false);
        }
        world.playSound(center, data.getSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.6f, 1.1f);
        if (coreProtect != null && owner != null) {
            coreProtect.logRemoval(owner.getName(), block.getLocation(), s.material(), data);
        }
        if (s.consumedFromInventory()) {
            ItemStack leftover = botManager.addItemToBot(bot, new ItemStack(s.material()));
            if (leftover != null && leftover.getAmount() > 0) {
                world.dropItemNaturally(center, leftover);
            }
        }
        if (persistScaffoldsInManager && botManager != null) {
            botManager.removeBuildScaffold(bot.getOwnerUuid(), s);
        }
        return true;
    }

    private static boolean isReplaceable(Block block) {
        Material type = block.getType();
        return type.isAir() || block.isLiquid() || type == Material.SHORT_GRASS || type == Material.TALL_GRASS
                || type == Material.FERN || type == Material.SNOW || type == Material.DEAD_BUSH
                || type == Material.VINE || type == Material.LIGHT;
    }

    public int getActiveScaffoldCount() {
        return placedScaffolds.size();
    }
}
