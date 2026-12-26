package com.avery.avillager.actions;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.util.Vector;

/**
 * 統一的隨從移動導航器：
 * - 若為 Mob（例如保留切換的 Villager），委派給原版 Pathfinder。
 * - 若為 Mannequin（真實玩家人偶），使用平滑物理步行、轉向與自動跳上 1 格台階。
 */
public final class BotNavigator {

    private static final double BASE_WALK_SPEED = 0.24;
    private static final double JUMP_VELOCITY_Y = 0.44;
    private static final double WATER_SWIM_Y = 0.14;
    private static final double OBSTACLE_PROBE_DIST = 0.72;

    private BotNavigator() {
    }

    /**
     * 計算從起點到目標的正規化水平方向與步進速度。
     */
    public static double[] computeHorizontalVelocity(double dx, double dz, double speedMultiplier) {
        double len = Math.hypot(dx, dz);
        if (len < 1.0e-4) {
            return new double[]{0.0, 0.0};
        }
        double speed = BASE_WALK_SPEED * Math.max(0.2, speedMultiplier);
        return new double[]{(dx / len) * speed, (dz / len) * speed};
    }

    /**
     * 驅動隨從朝目標座標移動（保留重力與跳躍）。
     */
    public static void moveToward(LivingEntity entity, Location target, double speedMultiplier) {
        if (entity == null || target == null || target.getWorld() == null) {
            return;
        }
        if (!entity.getWorld().equals(target.getWorld())) {
            return;
        }
        if (entity instanceof Mob mob) {
            mob.getPathfinder().moveTo(target, speedMultiplier);
            return;
        }

        Location loc = entity.getLocation();
        double dx = target.getX() - loc.getX();
        double dz = target.getZ() - loc.getZ();
        double horizLen = Math.hypot(dx, dz);
        if (horizLen < 0.15) {
            stop(entity);
            return;
        }

        // 面向移動目標
        float[] rot = LineOfSightChecker.computeYawPitch(
                loc.getX(), loc.getY(), loc.getZ(),
                target.getX(), target.getY(), target.getZ()
        );
        entity.setRotation(rot[0], rot[1]);

        double[] hv = computeHorizontalVelocity(dx, dz, speedMultiplier);
        Vector vel = entity.getVelocity();
        double vy = vel.getY();

        double dirX = dx / horizLen;
        double dirZ = dz / horizLen;
        World world = entity.getWorld();

        if (entity.isInWater()) {
            vy = Math.max(vy, WATER_SWIM_Y);
        } else if (shouldAutoJump(world, loc, dirX, dirZ, entity.isOnGround())) {
            vy = JUMP_VELOCITY_Y;
        }

        entity.setVelocity(new Vector(hv[0], vy, hv[1]));
    }

    /**
     * 判斷前方是否有 1 格實心台階且上方 2 格淨空，適合自動跳躍踏上。
     */
    private static boolean shouldAutoJump(World world, Location loc, double dirX, double dirZ, boolean onGround) {
        if (!onGround) {
            return false;
        }
        int probeX = (int) Math.floor(loc.getX() + dirX * OBSTACLE_PROBE_DIST);
        int probeZ = (int) Math.floor(loc.getZ() + dirZ * OBSTACLE_PROBE_DIST);
        int footY = loc.getBlockY();

        if (probeX == loc.getBlockX() && probeZ == loc.getBlockZ()) {
            return false;
        }
        Block frontFoot = world.getBlockAt(probeX, footY, probeZ);
        if (frontFoot.isPassable()) {
            return false;
        }
        Block frontHead1 = world.getBlockAt(probeX, footY + 1, probeZ);
        Block frontHead2 = world.getBlockAt(probeX, footY + 2, probeZ);
        return frontHead1.isPassable() && frontHead2.isPassable();
    }

    /**
     * 停止隨從的水平移動與尋路。
     */
    public static void stop(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        if (entity instanceof Mob mob) {
            mob.getPathfinder().stopPathfinding();
            return;
        }
        Vector vel = entity.getVelocity();
        if (Math.abs(vel.getX()) > 0.001 || Math.abs(vel.getZ()) > 0.001) {
            entity.setVelocity(new Vector(0.0, vel.getY(), 0.0));
        }
    }
}
