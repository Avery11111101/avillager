package com.avery.avillager.actions;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * 隨從視角與視線射線檢查器（確保隨從如同真實玩家一樣，轉頭看到方塊才能放置或挖掘）。
 */
public final class LineOfSightChecker {

    private static final BlockFace[] SUPPORT_FACES = {
            BlockFace.DOWN, BlockFace.UP,
            BlockFace.NORTH, BlockFace.SOUTH,
            BlockFace.EAST, BlockFace.WEST
    };

    private LineOfSightChecker() {
    }

    /**
     * 計算從起點（眼睛）看向目標點的 Minecraft yaw / pitch（角度制）。
     */
    public static float[] computeYawPitch(
            double eyeX, double eyeY, double eyeZ,
            double targetX, double targetY, double targetZ
    ) {
        double dx = targetX - eyeX;
        double dy = targetY - eyeY;
        double dz = targetZ - eyeZ;
        double horiz = Math.hypot(dx, dz);

        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.max(horiz, 1.0e-6)));
        pitch = Math.max(-90.0f, Math.min(90.0f, pitch));
        return new float[]{yaw, pitch};
    }

    /**
     * 計算兩個方向向量間的夾角（0～180 度）。
     */
    public static double angleBetweenDegrees(
            double ax, double ay, double az,
            double bx, double by, double bz
    ) {
        double lenA = Math.sqrt(ax * ax + ay * ay + az * az);
        double lenB = Math.sqrt(bx * bx + by * by + bz * bz);
        if (lenA < 1.0e-6 || lenB < 1.0e-6) {
            return 0.0;
        }
        double dot = (ax * bx + ay * by + az * bz) / (lenA * lenB);
        dot = Math.max(-1.0, Math.min(1.0, dot));
        return Math.toDegrees(Math.acos(dot));
    }

    /**
     * 將 Minecraft yaw/pitch 轉換為單位方向向量。
     */
    public static double[] directionFromYawPitch(float yaw, float pitch) {
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double xz = Math.cos(pitchRad);
        return new double[]{
                -xz * Math.sin(yawRad),
                -Math.sin(pitchRad),
                xz * Math.cos(yawRad)
        };
    }

    /**
     * 判斷目標方向是否落在目前視角允許的夾角範圍內。
     */
    public static boolean isWithinLookCone(
            float currentYaw, float currentPitch,
            double eyeX, double eyeY, double eyeZ,
            double targetX, double targetY, double targetZ,
            double toleranceDegrees
    ) {
        double[] look = directionFromYawPitch(currentYaw, currentPitch);
        double angle = angleBetweenDegrees(
                look[0], look[1], look[2],
                targetX - eyeX, targetY - eyeY, targetZ - eyeZ
        );
        return angle <= Math.max(1.0, toleranceDegrees);
    }

    /**
     * 讓隨從轉頭瞄準指定座標點。
     */
    public static void lookAt(LivingEntity entity, Location targetPoint) {
        if (entity == null || targetPoint == null) {
            return;
        }
        Location eye = entity.getEyeLocation();
        float[] rot = computeYawPitch(
                eye.getX(), eye.getY(), eye.getZ(),
                targetPoint.getX(), targetPoint.getY(), targetPoint.getZ()
        );
        entity.setRotation(rot[0], rot[1]);
    }

    /**
     * 視線檢測結果：
     * - visible=true：無遮擋，可直接執行放置/挖掘
     * - blockingBlock：若視線被某個實心方塊擋住，回傳第一個遮擋的方塊供暫時挖除後復原
     */
    public record SightResult(boolean visible, @Nullable Block blockingBlock) {
        public static SightResult clear() {
            return new SightResult(true, null);
        }

        public static SightResult blocked(@Nullable Block blocker) {
            return new SightResult(false, blocker);
        }
    }

    /**
     * 檢查隨從眼睛能否無遮擋看到要挖掘的目標方塊。
     */
    public static SightResult checkForBreak(LivingEntity entity, Block target, double maxReach) {
        Location eye = entity.getEyeLocation();
        Location center = target.getLocation().add(0.5, 0.5, 0.5);
        Vector toTarget = center.toVector().subtract(eye.toVector());
        double dist = toTarget.length();
        if (dist > maxReach + 0.35) {
            return SightResult.blocked(null);
        }
        if (dist < 1.0e-3) {
            return SightResult.clear();
        }
        World world = entity.getWorld();
        RayTraceResult hit = world.rayTraceBlocks(
                eye,
                toTarget.clone().normalize(),
                Math.min(dist + 0.5, maxReach + 0.5),
                FluidCollisionMode.NEVER,
                true
        );
        if (hit == null || hit.getHitBlock() == null) {
            return SightResult.clear();
        }
        Block hitBlock = hit.getHitBlock();
        if (isSameBlock(hitBlock, target)) {
            return SightResult.clear();
        }
        return SightResult.blocked(hitBlock);
    }

    /**
     * 檢查隨從眼睛能否看到目標方塊位置本身或相鄰的支撐實心面（模擬玩家對著方塊面放置）。
     */
    public static SightResult checkForPlace(LivingEntity entity, Block target, double maxReach) {
        Location eye = entity.getEyeLocation();
        Location center = target.getLocation().add(0.5, 0.5, 0.5);
        Vector toCenter = center.toVector().subtract(eye.toVector());
        double dist = toCenter.length();
        if (dist > maxReach + 0.35) {
            return SightResult.blocked(null);
        }
        if (dist < 1.0e-3) {
            return SightResult.clear();
        }

        World world = entity.getWorld();
        RayTraceResult centerHit = world.rayTraceBlocks(
                eye,
                toCenter.clone().normalize(),
                Math.min(dist + 0.1, maxReach + 0.5),
                FluidCollisionMode.NEVER,
                true
        );
        if (centerHit == null || centerHit.getHitBlock() == null || isSameBlock(centerHit.getHitBlock(), target)) {
            return SightResult.clear();
        }

        // 若正中央被擋住，改檢查是否能直接看到相鄰的支撐面
        Block firstBlocker = centerHit.getHitBlock();
        for (BlockFace face : SUPPORT_FACES) {
            Block neighbor = target.getRelative(face);
            if (!neighbor.getType().isSolid()) {
                continue;
            }
            Location facePoint = target.getLocation().add(
                    0.5 + face.getModX() * 0.48,
                    0.5 + face.getModY() * 0.48,
                    0.5 + face.getModZ() * 0.48
            );
            Vector toFace = facePoint.toVector().subtract(eye.toVector());
            double faceDist = toFace.length();
            if (faceDist > maxReach + 0.35 || faceDist < 1.0e-3) {
                continue;
            }
            RayTraceResult faceHit = world.rayTraceBlocks(
                    eye,
                    toFace.clone().normalize(),
                    Math.min(faceDist + 0.25, maxReach + 0.5),
                    FluidCollisionMode.NEVER,
                    true
            );
            if (faceHit != null && faceHit.getHitBlock() != null
                    && (isSameBlock(faceHit.getHitBlock(), neighbor) || isSameBlock(faceHit.getHitBlock(), target))) {
                return SightResult.clear();
            }
        }
        return SightResult.blocked(firstBlocker);
    }

    private static boolean isSameBlock(Block a, Block b) {
        return a.getX() == b.getX()
                && a.getY() == b.getY()
                && a.getZ() == b.getZ()
                && a.getWorld().getUID().equals(b.getWorld().getUID());
    }
}
