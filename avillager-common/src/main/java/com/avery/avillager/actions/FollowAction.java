package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.InventoryHelper;
import com.avery.avillager.core.PeerInventoryService;
import com.avery.avillager.core.PluginConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.Random;
import java.util.UUID;

/**
 * 跟隨與護衛反擊任務：
 * 1. 使用 Pathfinder 跟隨擁有者，距離過遠時安全傳送。
 * 2. 若開啟護衛功能，自動反擊「攻擊擁有者的玩家」與「鎖定/攻擊擁有者的怪物」。
 * 3. 背包內有可用武器（劍、斧、三叉戟、重錘）時，自動裝備至主手並以武器傷害與附魔攻擊，
 *    生存模式會依 Unbreaking 機率扣耐久並受耐久保護門檻限制。
 */
public class FollowAction implements BotTask {

    private static final double ATTACK_REACH = 2.6;

    private final PluginConfig config;
    private final BotManager botManager;
    private final Random random = new Random();
    private int attackCooldown = 0;
    private boolean weaponEquipped = false;
    private UUID lockedWeaponOwnerId = null;
    private int lockedWeaponSlot = -1;
    private boolean warnedLowDurability = false;

    public FollowAction(PluginConfig config, BotManager botManager) {
        this.config = config;
        this.botManager = botManager;
    }

    @Override
    public void start(BotInstance bot) {
        this.attackCooldown = 0;
        this.weaponEquipped = false;
        this.warnedLowDurability = false;
    }

    @Override
    public void tick(BotInstance bot) {
        if (attackCooldown > 0) {
            attackCooldown--;
        }

        LivingEntity villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (villager == null || owner == null || !owner.isOnline()) {
            return;
        }

        if (!villager.getWorld().equals(owner.getWorld())) {
            villager.teleport(owner.getLocation());
            clearWeaponHand(bot, villager);
            return;
        }

        // 優先檢查是否需要護衛反擊
        if (config.isGuardEnabled()) {
            LivingEntity target = findGuardTarget(bot, villager, owner);
            if (target != null) {
                engageTarget(bot, villager, owner, target);
                return;
            }
        }

        // 無敵對目標時收起武器並執行正常跟隨
        clearWeaponHand(bot, villager);

        double distSq = villager.getLocation().distanceSquared(owner.getLocation());
        double tpDist = config.getFollowTeleportDistance();
        double followDist = config.getFollowDistance();

        if (distSq > tpDist * tpDist) {
            villager.teleport(owner.getLocation());
            BotNavigator.stop(villager);
        } else if (distSq > followDist * followDist) {
            BotNavigator.moveToward(villager, owner.getLocation(), 1.15);
        } else {
            BotNavigator.stop(villager);
            LineOfSightChecker.lookAt(villager, owner.getEyeLocation());
        }
    }

    private LivingEntity findGuardTarget(BotInstance bot, LivingEntity villager, Player owner) {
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

    private void engageTarget(BotInstance bot, LivingEntity villager, Player owner, LivingEntity target) {
        boolean isCreative = bot.getMode() == BotMode.CREATIVE;
        PeerInventoryService.LockedWeaponRef selected = botManager.getPeerInventoryService().acquireBestWeapon(
                botManager,
                bot,
                target,
                config.getToolMinDurabilityReserve(),
                isCreative
        );

        if (selected.hasWeapon()) {
            // 若切換到不同格位武器，先釋放舊鎖
            if (lockedWeaponOwnerId != null && (
                    !lockedWeaponOwnerId.equals(selected.lockOwnerId()) || lockedWeaponSlot != selected.slot()
            )) {
                botManager.getPeerInventoryService().release(lockedWeaponOwnerId, lockedWeaponSlot, bot.getBotId());
            }
            lockedWeaponOwnerId = selected.lockOwnerId();
            lockedWeaponSlot = selected.slot();
            warnedLowDurability = false;
            botManager.getAdapter().setMainHandItem(villager, selected.item());
            weaponEquipped = true;
        } else {
            clearWeaponHand(bot, villager);
            if (selected.skippedLowDurability() && !warnedLowDurability) {
                owner.sendMessage(Component.text(
                        "隨從背包內的武器耐久已降至保護門檻（" + config.getToolMinDurabilityReserve() + "），將暫以空手護衛，請記得補充或修復武器。",
                        NamedTextColor.YELLOW
                ));
                warnedLowDurability = true;
            }
        }

        Location targetLoc = target.getLocation();
        double distSq = villager.getLocation().distanceSquared(targetLoc);

        if (distSq > ATTACK_REACH * ATTACK_REACH) {
            BotNavigator.moveToward(villager, targetLoc, 1.3);
        } else {
            BotNavigator.stop(villager);
            LineOfSightChecker.lookAt(villager, target.getEyeLocation());
            if (attackCooldown <= 0) {
                villager.swingMainHand();
                double damage = selected.hasWeapon() ? selected.damage() : config.getGuardAttackDamage();
                target.damage(damage, villager);

                if (selected.hasWeapon()) {
                    applyWeaponEffects(villager, target, selected);
                    if (!isCreative) {
                        consumeWeaponDurability(bot, villager, owner, selected);
                    }
                }

                attackCooldown = config.getGuardAttackCooldownTicks();
            }
        }
    }

    private void applyWeaponEffects(LivingEntity villager, LivingEntity target, PeerInventoryService.LockedWeaponRef selected) {
        if (selected.fireAspectLevel() > 0) {
            int fireTicks = selected.fireAspectLevel() * 80;
            if (target.getFireTicks() < fireTicks) {
                target.setFireTicks(fireTicks);
            }
        }
        if (selected.knockbackLevel() > 0) {
            Vector dir = target.getLocation().toVector().subtract(villager.getLocation().toVector());
            dir.setY(0);
            if (dir.lengthSquared() > 1.0e-4) {
                dir.normalize().multiply(0.45 * selected.knockbackLevel()).setY(0.18);
                target.setVelocity(target.getVelocity().add(dir));
            }
        }
    }

    private void consumeWeaponDurability(
            BotInstance bot,
            LivingEntity villager,
            Player owner,
            PeerInventoryService.LockedWeaponRef selected
    ) {
        botManager.getPeerInventoryService().applyDurabilityDamage(
                botManager,
                selected.lockOwnerId(),
                selected.sourceBot(),
                bot,
                selected.slot(),
                selected.item(),
                random,
                updated -> {
                    if (updated != null && !updated.getType().isAir()) {
                        botManager.getAdapter().setMainHandItem(villager, updated);
                        int remaining = ToolSelector.getRemainingDurability(updated);
                        if (remaining >= 0 && remaining <= config.getToolMinDurabilityReserve() && !warnedLowDurability) {
                            owner.sendMessage(Component.text("隨從武器（", NamedTextColor.GOLD)
                                    .append(InventoryHelper.itemName(updated.getType()).color(NamedTextColor.WHITE))
                                    .append(Component.text("）耐久剩餘 " + remaining + "，已觸發保護機制。", NamedTextColor.GOLD)));
                            warnedLowDurability = true;
                        }
                    } else {
                        clearWeaponHand(bot, villager);
                    }
                }
        );
    }

    private void clearWeaponHand(BotInstance bot, LivingEntity villager) {
        if (bot != null && lockedWeaponOwnerId != null && lockedWeaponSlot >= 0) {
            botManager.getPeerInventoryService().release(lockedWeaponOwnerId, lockedWeaponSlot, bot.getBotId());
        }
        lockedWeaponOwnerId = null;
        lockedWeaponSlot = -1;
        if (weaponEquipped) {
            botManager.getAdapter().setMainHandItem(villager, null);
            weaponEquipped = false;
        }
    }

    @Override
    public void stop(BotInstance bot) {
        LivingEntity villager = bot.getEntity();
        clearWeaponHand(bot, villager);
        if (villager != null) {
            BotNavigator.stop(villager);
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
