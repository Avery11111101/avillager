package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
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
    private static final int PILLAR_PATHFIND_PAUSE_TICKS = 6;
    private static final double MIN_PROGRESS_DIST_SQ = 0.20;
    private static final double TARGET_CHANGE_DIST_SQ = 2.25;
    private static final double CLIMB_DY_THRESHOLD = 1.1;
    private static final int MAX_ACTIVE_SCAFFOLDS = 32;
    private static final int MAX_KEEP_COLUMN_HEIGHT = 12;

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
    }

    public record StepOffset(int dx, int dz) {
    }

    private final Deque<ScaffoldBlock> placedScaffolds = new ArrayDeque<>();
    private final boolean allowFreeScaffold;

    private Location lastPosition = null;
    private Location lastTarget = null;
    private double bestDistSq = Double.MAX_VALUE;
    private int stuckTicks = 0;
    private int noProgressTicks = 0;
    private int scaffoldCooldown = 0;
    private int pathfindPauseTicks = 0;
    private int repathCooldown = 0;

    public VillagerMover(boolean allowFreeScaffold) {
        this.allowFreeScaffold = allowFreeScaffold;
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

        Location current = villager.getLocation();
        double distSq = current.distanceSquared(targetCenter);
        if (distSq <= reach * reach) {
            BotNavigator.stop(villager);
            resetProgressTracking();
            return true;
        }

        // 切換到新目標時重設距離進度追蹤
        if (lastTarget == null || !lastTarget.getWorld().equals(targetCenter.getWorld())
                || lastTarget.distanceSquared(targetCenter) > TARGET_CHANGE_DIST_SQ) {
            lastTarget = targetCenter.clone();
            bestDistSq = distSq;
            noProgressTicks = 0;
            stuckTicks = 0;
            lastPosition = current.clone();
            repathCooldown = 0;
        }

        // 剛墊完腳時暫停導航數 tick，避免把隨從往旁邊拉下柱子
        if (pathfindPauseTicks <= 0 && repathCooldown <= 0) {
            BotNavigator.moveToward(villager, targetCenter, speed);
            repathCooldown = 4;
        }

        // 偵測是否原地卡住
        if (lastPosition != null && lastPosition.getWorld().equals(current.getWorld())
                && lastPosition.distanceSquared(current) < MIN_PROGRESS_DIST_SQ) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
            lastPosition = current.clone();
            cleanupFarScaffolds(bot, owner, botManager, coreProtect, protection, 4.5);
        }

        // 偵測是否在目標附近徘徊但實際沒有靠近（例如在高牆下繞圈）
        if (distSq + 0.15 < bestDistSq) {
            bestDistSq = distSq;
            noProgressTicks = 0;
        } else {
            noProgressTicks++;
        }

        if (shouldTriggerScaffold(stuckTicks, noProgressTicks, scaffoldCooldown)) {
            boolean placed = tryPlaceScaffoldStep(bot, owner, villager, targetCenter, botManager, coreProtect, protection);
            stuckTicks = 0;
            noProgressTicks = 0;
            scaffoldCooldown = SCAFFOLD_COOLDOWN_TICKS;
            if (placed) {
                bestDistSq = villager.getLocation().distanceSquared(targetCenter);
                lastPosition = villager.getLocation().clone();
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
        if (placedScaffolds.size() >= MAX_ACTIVE_SCAFFOLDS) {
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
     * 將村民穩定抬升至剛墊好的方塊頂面中心，避免被實體方塊擠到旁邊或卡在方塊內。
     */
    private void liftVillagerOntoBlock(LivingEntity villager, int blockX, int standY, int blockZ) {
        BotNavigator.stop(villager);
        Location cur = villager.getLocation();
        Location standLoc = new Location(villager.getWorld(), blockX + 0.5, standY + 0.02, blockZ + 0.5, cur.getYaw(), cur.getPitch());
        villager.teleport(standLoc);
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

    private void resetProgressTracking() {
        stuckTicks = 0;
        noProgressTicks = 0;
        lastPosition = null;
        lastTarget = null;
        bestDistSq = Double.MAX_VALUE;
        pathfindPauseTicks = 0;
        repathCooldown = 0;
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
            for (Material candidate : PREFERRED_SCAFFOLDS) {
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

        placedScaffolds.push(new ScaffoldBlock(
                block.getWorld().getUID(),
                block.getX(),
                block.getY(),
                block.getZ(),
                chosen,
                originalData,
                consumed
        ));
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
        ScaffoldBlock oldest = placedScaffolds.pollLast();
        if (oldest != null) {
            removeScaffoldBlock(bot, owner, oldest, botManager, coreProtect, protection);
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
            return true;
        }
        if (protection != null) {
            if (owner == null) {
                return false;
            }
            if (!protection.canBreak(owner, block)) {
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
