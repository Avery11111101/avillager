package com.avery.avillager.listener;

import com.avery.avillager.actions.FillAction;
import com.avery.avillager.actions.FollowAction;
import com.avery.avillager.actions.MineAction;
import com.avery.avillager.actions.PickupAction;
import com.avery.avillager.actions.ReturnAndResumeTask;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.BuildJob;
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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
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
        ControlGui.open(player, bot, botManager);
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

        // 2. 擁有者被其他玩家或怪物攻擊時，通知隨從進入護衛反擊（排除自己與同主人的其他隨從）
        if (victim instanceof Player owner && attacker instanceof LivingEntity threat) {
            BotInstance threatBot = botManager.getBotByEntity(threat);
            boolean sameOwnerBot = (threatBot != null && threatBot.getOwnerUuid().equals(owner.getUniqueId()));
            if (!threat.getUniqueId().equals(owner.getUniqueId()) && !sameOwnerBot) {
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

        // 記錄死亡地點與原本任務（若是 ReturnAndResumeTask 則保留最內層任務）
        Location deathLoc = event.getEntity().getLocation().clone();
        BotTask originalTask = bot.getCurrentTask();
        BotTask taskToResume = (originalTask instanceof ReturnAndResumeTask returning)
                ? returning.getResumeTask()
                : originalTask;
        BuildJob ownerJob = botManager.getBuildJob(bot.getOwnerUuid());
        if (ownerJob == null && bot.getBuildJob() != null && !bot.getBuildJob().isCompleted()) {
            ownerJob = bot.getBuildJob();
            botManager.setBuildJob(bot.getOwnerUuid(), ownerJob);
        }
        if (taskToResume instanceof FillAction fill) {
            ownerJob = fill.getJob();
            botManager.setBuildJob(bot.getOwnerUuid(), ownerJob);
        }

        // 先結束任務以回收並歸還暫時墊方塊，再計算死亡掉落或清空背包
        bot.setTask(null);

        InventoryMode invMode = botManager.getEffectiveInventoryMode(bot.getOwnerUuid());
        boolean shouldDrop = false;
        String dropNote;
        boolean willAutoRespawn = botManager.getConfig().isAutoRespawnNearPlayer();

        if (invMode == InventoryMode.PLAYER) {
            // 與玩家共用本體背包時，隨從死亡絕不噴出玩家的背包
            dropNote = "你的聰明村民 " + bot.getShortLabel() + " 不幸陣亡（與玩家共用背包，物品安全保留）。";
        } else if (invMode == InventoryMode.SHARED) {
            int remainingBots = botManager.getBotsByOwner(bot.getOwnerUuid()).size();
            boolean ruleDrop = botManager.getAdapter().shouldDropInventoryOnDeath(
                    deathLoc.getWorld(),
                    botManager.getConfig().getDropPolicy()
            );
            if (!willAutoRespawn && remainingBots <= 1 && ruleDrop) {
                shouldDrop = true;
                ItemStack[] shared = botManager.getSharedInventory(bot.getOwnerUuid());
                for (int i = 0; i < shared.length; i++) {
                    ItemStack item = shared[i];
                    if (item != null && !item.getType().isAir()) {
                        deathLoc.getWorld().dropItemNaturally(deathLoc, item.clone());
                        shared[i] = null;
                    }
                }
                botManager.invalidateAndCloseInventoryViews(
                        bot.getOwnerUuid(),
                        null,
                        "隨從已陣亡並掉落共用背包物品，已關閉開啟中的背包介面。"
                );
                dropNote = "你最後一隻聰明村民 " + bot.getShortLabel() + " 不幸陣亡，共用背包物品已掉落。";
            } else {
                dropNote = "你的聰明村民 " + bot.getShortLabel() + " 不幸陣亡（共用背包物品已安全保留）。";
            }
        } else {
            shouldDrop = botManager.getAdapter().shouldDropInventoryOnDeath(
                    deathLoc.getWorld(),
                    botManager.getConfig().getDropPolicy()
            );
            if (!willAutoRespawn && shouldDrop) {
                for (ItemStack item : bot.getInventoryContents()) {
                    if (item != null && !item.getType().isAir()) {
                        deathLoc.getWorld().dropItemNaturally(deathLoc, item.clone());
                    }
                }
                bot.setInventoryContents(null, botManager.getConfig().getInventorySize());
                botManager.invalidateAndCloseInventoryViews(
                        bot.getOwnerUuid(),
                        bot,
                        "隨從已陣亡並掉落獨立背包物品，已關閉開啟中的背包介面。"
                );
            }
            dropNote = (!willAutoRespawn && shouldDrop)
                    ? "你的聰明村民 " + bot.getShortLabel() + " 不幸陣亡，獨立背包物品已掉落在死亡地點。"
                    : "你的聰明村民 " + bot.getShortLabel() + " 不幸陣亡（背包物品已保留）。";
        }

        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        final BotTask resumeRef = buildResumeTaskCopy(taskToResume, ownerJob);

        if (willAutoRespawn) {
            // 保留隨從紀錄並佔用名額，避免延遲期間玩家離線消失或提前重召突破人數上限
            bot.setEntityUuid(null);
            bot.setPendingRespawn(true);
            bot.setPendingRespawnDeathLoc(deathLoc);
            bot.setPendingRespawnTask(resumeRef);
            botManager.saveAll();

            if (owner != null && owner.isOnline()) {
                int delayTicks = botManager.getConfig().getRespawnDelayTicks();
                double seconds = delayTicks / 20.0;
                owner.sendMessage(Component.text(
                        dropNote + " 將在 " + String.format("%.1f", seconds) + " 秒後於你附近重新召喚並返回死亡地點繼續任務。",
                        NamedTextColor.YELLOW
                ));
                Bukkit.getScheduler().runTaskLater(botManager.getPlugin(), () -> {
                    if (!bot.isPendingRespawn() || botManager.getBotById(bot.getBotId()) == null) {
                        return;
                    }
                    Player onlineOwner = Bukkit.getPlayer(bot.getOwnerUuid());
                    if (onlineOwner == null || !onlineOwner.isOnline()) {
                        // 擁有者已離線：保留待重生紀錄，待其下次登入時自動重新召喚
                        return;
                    }
                    BotInstance respawned = botManager.respawnExistingBot(bot, onlineOwner, deathLoc, resumeRef);
                    if (respawned != null) {
                        if (resumeRef != null && botManager.getConfig().isWalkBackToDeathLocation()) {
                            onlineOwner.sendMessage(Component.text(
                                    "你的聰明的村名 " + respawned.getShortLabel() + " 已在你附近重新召喚，正在前往死亡地點繼續原本的任務！",
                                    NamedTextColor.GREEN
                            ));
                        } else {
                            onlineOwner.sendMessage(Component.text(
                                    "你的聰明的村名 " + respawned.getShortLabel() + " 已在你附近重新召喚！",
                                    NamedTextColor.GREEN
                            ));
                        }
                    }
                }, delayTicks);
            }
            return;
        }

        botManager.removeBotRecord(bot);
        if (owner != null && owner.isOnline()) {
            if (ownerJob != null && !ownerJob.isCompleted()) {
                dropNote += " 建築進度已保留，重新召喚後可於建築管理面板繼續施工。";
            }
            owner.sendMessage(Component.text(dropNote, NamedTextColor.RED));
        }
    }

    private BotTask buildResumeTaskCopy(BotTask taskToResume, BuildJob ownerJob) {
        if (taskToResume instanceof FillAction && ownerJob != null && !ownerJob.isCompleted()) {
            return new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, ownerJob);
        }
        if (taskToResume instanceof MineAction || taskToResume instanceof PickupAction
                || taskToResume instanceof FollowAction) {
            return taskToResume;
        }
        return null;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        botManager.reapplyOwnerBotSkins(player);
        // 延遲數 tick 等待玩家實體與世界就緒後，再為待重生隨從重新召喚
        Bukkit.getScheduler().runTaskLater(botManager.getPlugin(), () -> {
            if (player.isOnline()) {
                botManager.respawnPendingBots(player);
            }
        }, 5L);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        botManager.pauseOwnerBots(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        for (Entity entity : event.getChunk().getEntities()) {
            BotInstance bot = botManager.getBotByEntity(entity);
            if (bot == null) {
                continue;
            }
            BotTask task = bot.getCurrentTask();
            // FollowAction / PickupAction 在實體暫時未載入時原本即會等待，無需額外暫停
            if (task == null || task instanceof FollowAction || task instanceof PickupAction) {
                continue;
            }
            if (!bot.isPaused()) {
                bot.setPausedByChunkUnload(true);
            }
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        resumeChunkUnloadedBots(java.util.Arrays.asList(event.getChunk().getEntities()));
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        resumeChunkUnloadedBots(event.getEntities());
    }

    private void resumeChunkUnloadedBots(Iterable<Entity> entities) {
        for (Entity entity : entities) {
            BotInstance bot = botManager.getBotByEntity(entity);
            if (bot == null || !bot.isPausedByChunkUnload()) {
                continue;
            }
            Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
            if (owner != null && owner.isOnline()) {
                bot.setPaused(false);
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
