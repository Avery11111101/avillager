package com.avery.avillager.actions;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;

import java.util.UUID;

/**
 * 跟隨與護衛反擊任務：
 * 1. 使用 Pathfinder 跟隨擁有者，距離過遠時安全傳送。
 * 2. 若開啟護衛功能，自動反擊「攻擊擁有者的玩家」與「鎖定/攻擊擁有者的怪物」。
 */
public class FollowAction implements BotTask {

    private static final double ATTACK_REACH = 2.6;

    private final PluginConfig config;
    private int attackCooldown = 0;

    public FollowAction(PluginConfig config) {
        this.config = config;
    }

    @Override
    public void start(BotInstance bot) {
        this.attackCooldown = 0;
    }

    @Override
    public void tick(BotInstance bot) {
        if (attackCooldown > 0) {
            attackCooldown--;
        }

        Villager villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (villager == null || owner == null || !owner.isOnline()) {
            return;
        }

        if (!villager.getWorld().equals(owner.getWorld())) {
            villager.teleport(owner.getLocation());
            return;
        }

        // 優先檢查是否需要護衛反擊
        if (config.isGuardEnabled()) {
            LivingEntity target = findGuardTarget(bot, villager, owner);
            if (target != null) {
                engageTarget(villager, target);
                return;
            }
        }

        // 無敵對目標時執行正常跟隨
        double distSq = villager.getLocation().distanceSquared(owner.getLocation());
        double tpDist = config.getFollowTeleportDistance();
        double followDist = config.getFollowDistance();

        if (distSq > tpDist * tpDist) {
            villager.teleport(owner.getLocation());
            villager.getPathfinder().stopPathfinding();
        } else if (distSq > followDist * followDist) {
            villager.getPathfinder().moveTo(owner.getLocation(), 1.15);
        } else {
            villager.getPathfinder().stopPathfinding();
        }
    }

    private LivingEntity findGuardTarget(BotInstance bot, Villager villager, Player owner) {
        double maxRange = config.getGuardRange();
        double maxRangeSq = maxRange * maxRange;

        // 1. 優先反擊近期直接攻擊擁有者的實體（含玩家與怪物）
        UUID threatUuid = bot.getActiveThreatUuid();
        if (threatUuid != null) {
            Entity threat = Bukkit.getEntity(threatUuid);
            if (threat instanceof LivingEntity living && living.isValid() && !living.isDead()
                    && living.getWorld().equals(villager.getWorld())
                    && living.getLocation().distanceSquared(owner.getLocation()) <= maxRangeSq) {
                return living;
            } else {
                bot.clearThreat();
            }
        }

        // 2. 掃描周圍正在鎖定（想攻擊）擁有者的怪物
        LivingEntity nearestMob = null;
        double nearestDistSq = Double.MAX_VALUE;
        for (Entity nearby : owner.getNearbyEntities(maxRange, maxRange, maxRange)) {
            if (!(nearby instanceof Mob mob) || !mob.isValid() || mob.isDead()) {
                continue;
            }
            if (mob.getUniqueId().equals(villager.getUniqueId())) {
                continue;
            }
            LivingEntity mobTarget = mob.getTarget();
            if (mobTarget != null && mobTarget.getUniqueId().equals(owner.getUniqueId())) {
                double dSq = mob.getLocation().distanceSquared(villager.getLocation());
                if (dSq < nearestDistSq) {
                    nearestDistSq = dSq;
                    nearestMob = mob;
                }
            }
        }
        return nearestMob;
    }

    private void engageTarget(Villager villager, LivingEntity target) {
        Location targetLoc = target.getLocation();
        double distSq = villager.getLocation().distanceSquared(targetLoc);

        if (distSq > ATTACK_REACH * ATTACK_REACH) {
            villager.getPathfinder().moveTo(targetLoc, 1.3);
        } else {
            villager.getPathfinder().stopPathfinding();
            if (attackCooldown <= 0) {
                villager.swingMainHand();
                target.damage(config.getGuardAttackDamage(), villager);
                attackCooldown = config.getGuardAttackCooldownTicks();
            }
        }
    }

    @Override
    public void stop(BotInstance bot) {
        Villager villager = bot.getEntity();
        if (villager != null) {
            villager.getPathfinder().stopPathfinding();
        }
        bot.clearThreat();
    }

    @Override
    public String getName() {
        return "FOLLOW";
    }

    @Override
    public String getStatusText() {
        return config.isGuardEnabled() ? "跟隨護衛中" : "跟隨中";
    }
}
