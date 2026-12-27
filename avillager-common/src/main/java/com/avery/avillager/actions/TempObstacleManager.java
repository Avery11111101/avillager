package com.avery.avillager.actions;

import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 暫時障礙方塊管理器：
 * 當隨從視線被非目標方塊擋住時，可暫時挖開該方塊以完成施工／挖掘，
 * 並在該動作完成或任務停止/暫停後依 LIFO 順序完整放回原位。
 */
public final class TempObstacleManager {

    private static final int MAX_TEMP_REMOVED = 24;

    public record RemovedBlock(
            UUID worldUuid,
            int x,
            int y,
            int z,
            Material material,
            BlockData originalData
    ) {
    }

    private final Deque<RemovedBlock> removedStack = new ArrayDeque<>();

    /**
     * 判斷該擋路方塊是否可以安全暫時挖開（不可為基岩、流體、容器或方塊實體）。
     */
    public boolean canTemporarilyRemove(Player owner, Block block, RegionProtectionBridge protection) {
        if (block == null || block.getType().isAir() || block.isLiquid()) {
            return false;
        }
        Material type = block.getType();
        if (type.getHardness() < 0.0f) {
            return false;
        }
        if (block.getState() instanceof TileState) {
            return false;
        }
        if (removedStack.size() >= MAX_TEMP_REMOVED) {
            return false;
        }
        if (protection != null && owner != null && !protection.canBreak(owner, block)) {
            return false;
        }
        return true;
    }

    /**
     * 暫時挖掉擋住視線的方塊並記錄原始狀態，供後續還原。
     */
    public boolean removeTemporarily(
            LivingEntity entity,
            Player owner,
            Block block,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        if (!canTemporarilyRemove(owner, block, protection)) {
            return false;
        }
        // 避免重複記錄同一個方塊
        for (RemovedBlock existing : removedStack) {
            if (existing.worldUuid().equals(block.getWorld().getUID())
                    && existing.x() == block.getX()
                    && existing.y() == block.getY()
                    && existing.z() == block.getZ()) {
                return false;
            }
        }

        BlockData originalData = block.getBlockData().clone();
        Material originalType = block.getType();
        Location center = block.getLocation().add(0.5, 0.5, 0.5);

        LineOfSightChecker.lookAt(entity, center);
        block.setType(Material.AIR, false);
        entity.swingMainHand();
        block.getWorld().playSound(center, originalData.getSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.6f, 1.0f);
        if (coreProtect != null && owner != null) {
            coreProtect.logRemoval(owner.getName(), block.getLocation(), originalType, originalData);
        }

        removedStack.push(new RemovedBlock(
                block.getWorld().getUID(),
                block.getX(),
                block.getY(),
                block.getZ(),
                originalType,
                originalData
        ));
        return true;
    }

    /**
     * 依 LIFO 順序將所有暫時挖開的方塊放回原位。
     */
    public void restoreAll(
            LivingEntity entity,
            Player owner,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        restoreAll(entity, owner, coreProtect, protection, null);
    }

    /**
     * 依 LIFO 順序將暫時挖開的方塊放回原位；若 {@code skipRestorePredicate} 回傳 true，則略過還原並直接移除紀錄。
     */
    public void restoreAll(
            LivingEntity entity,
            Player owner,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection,
            Predicate<RemovedBlock> skipRestorePredicate
    ) {
        Deque<RemovedBlock> pending = new ArrayDeque<>();
        while (!removedStack.isEmpty()) {
            RemovedBlock rb = removedStack.pop();
            if (skipRestorePredicate != null && skipRestorePredicate.test(rb)) {
                continue;
            }
            if (!restoreOne(entity, owner, rb, coreProtect, protection)) {
                pending.addLast(rb);
            }
        }
        removedStack.addAll(pending);
    }

    private boolean restoreOne(
            LivingEntity entity,
            Player owner,
            RemovedBlock rb,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        World world = Bukkit.getWorld(rb.worldUuid());
        if (world == null || !world.isChunkLoaded(rb.x() >> 4, rb.z() >> 4)) {
            return false;
        }
        Block block = world.getBlockAt(rb.x(), rb.y(), rb.z());
        // 若該位置已經被其他方塊佔用（例如剛蓋上的藍圖方塊），不再覆蓋
        if (!block.getType().isAir() && !block.isLiquid()) {
            return true;
        }
        if (protection != null && owner != null && !protection.canPlace(owner, block, rb.material())) {
            return true;
        }
        // 若隨從目前正站在該格（腳部或頭部），先暫緩還原以免卡牆窒息
        if (isEntityOccupying(entity, world, rb.x(), rb.y(), rb.z())) {
            return false;
        }
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        if (entity != null && entity.getWorld().equals(world)) {
            LineOfSightChecker.lookAt(entity, center);
            entity.swingMainHand();
        }
        block.setBlockData(rb.originalData(), false);
        world.playSound(center, rb.originalData().getSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.6f, 1.0f);
        if (coreProtect != null && owner != null) {
            coreProtect.logPlacement(owner.getName(), block.getLocation(), rb.material(), rb.originalData());
        }
        return true;
    }

    private static boolean isEntityOccupying(LivingEntity entity, World world, int x, int y, int z) {
        if (entity == null || !entity.getWorld().equals(world)) {
            return false;
        }
        Location loc = entity.getLocation();
        int ex = loc.getBlockX();
        int ey = loc.getBlockY();
        int ez = loc.getBlockZ();
        return ex == x && ez == z && (ey == y || ey + 1 == y);
    }

    public int getRemovedCount() {
        return removedStack.size();
    }

    /**
     * 檢查指定座標目前是否位於本管理器暫時挖開待還原清單中。
     */
    public boolean contains(UUID worldUuid, int x, int y, int z) {
        if (worldUuid == null || removedStack.isEmpty()) {
            return false;
        }
        for (RemovedBlock rb : removedStack) {
            if (rb.x() == x && rb.y() == y && rb.z() == z && worldUuid.equals(rb.worldUuid())) {
                return true;
            }
        }
        return false;
    }
}
