package com.avery.avillager.listener;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.gui.ControlGui;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

/**
 * 處理隨從互動、防誤傷、交易封鎖、死亡掉落規則（預設繼承 keepInventory）與護衛威脅偵測。
 */
public class BotProtectionListener implements Listener {

    private final BotManager botManager;

    public BotProtectionListener(BotManager botManager) {
        this.botManager = botManager;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        BotInstance bot = botManager.getBotByEntity(event.getRightClicked());
        if (bot == null) {
            return;
        }

        if (botManager.getConfig().isDisableTrading()) {
            event.setCancelled(true);
        }

        Player player = event.getPlayer();
        if (!botManager.canAccess(player, bot)) {
            player.sendMessage(Component.text("這不是你的隨從，無法開啟控制介面。", NamedTextColor.RED));
            return;
        }
        ControlGui.open(player, bot);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        Entity attacker = resolveAttacker(event.getDamager());

        // 1. 免疫擁有者誤傷隨從
        BotInstance victimBot = botManager.getBotByEntity(victim);
        if (victimBot != null) {
            if (botManager.getConfig().isPreventOwnerDamage()
                    && attacker instanceof Player player
                    && player.getUniqueId().equals(victimBot.getOwnerUuid())) {
                event.setCancelled(true);
                return;
            }
        }

        // 2. 擁有者被其他玩家或怪物攻擊時，通知隨從進入護衛反擊
        if (victim instanceof Player owner && attacker instanceof LivingEntity threat) {
            if (!threat.getUniqueId().equals(owner.getUniqueId())) {
                botManager.notifyOwnerAttacked(owner.getUniqueId(), threat.getUniqueId());
            }
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        BotInstance bot = botManager.getBotByEntity(event.getEntity());
        if (bot == null) {
            return;
        }

        Location deathLoc = event.getEntity().getLocation();
        boolean shouldDrop = botManager.getAdapter().shouldDropInventoryOnDeath(
                deathLoc.getWorld(),
                botManager.getConfig().getDropPolicy()
        );

        if (shouldDrop) {
            for (ItemStack item : bot.getInventoryContents()) {
                if (item != null && !item.getType().isAir()) {
                    deathLoc.getWorld().dropItemNaturally(deathLoc, item.clone());
                }
            }
        }

        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (owner != null && owner.isOnline()) {
            String msg = shouldDrop
                    ? "你的聰明村民不幸陣亡，背包物品已掉落在死亡地點。"
                    : "你的聰明村民不幸陣亡（依規則未掉落背包物品）。";
            owner.sendMessage(Component.text(msg, NamedTextColor.RED));
        }

        botManager.removeBotRecord(bot);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        botManager.pauseOwnerBots(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        for (Entity entity : event.getChunk().getEntities()) {
            BotInstance bot = botManager.getBotByEntity(entity);
            if (bot != null && bot.getCurrentTask() != null) {
                bot.setPaused(true);
            }
        }
    }

    private Entity resolveAttacker(Entity damager) {
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Entity entityShooter) {
                return entityShooter;
            }
        }
        return damager;
    }
}
