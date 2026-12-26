package com.avery.avillager.actions;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * 隨從死亡於玩家附近重新召喚後，自動步行返回死亡地點，抵達後繼續執行原本的任務。
 */
public class ReturnAndResumeTask implements BotTask {

    private static final double ARRIVAL_DISTANCE = 2.5;
    private static final int MAX_WALK_TICKS = 20 * 60; // 最長走 60 秒，避免遠距或地形卡死

    private final BotManager botManager;
    private final Location targetLocation;
    private final BotTask resumeTask;
    private final VillagerMover mover;

    private int elapsedTicks = 0;

    public ReturnAndResumeTask(BotManager botManager, Location targetLocation, BotTask resumeTask) {
        this.botManager = botManager;
        this.targetLocation = (targetLocation == null) ? null : targetLocation.clone();
        this.resumeTask = resumeTask;
        this.mover = new VillagerMover(botManager.getConfig().isAllowFreeScaffold());
    }

    @Override
    public void start(BotInstance bot) {
        this.elapsedTicks = 0;
    }

    @Override
    public void tick(BotInstance bot) {
        LivingEntity entity = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (entity == null || owner == null || !owner.isOnline()) {
            return;
        }

        if (targetLocation == null || targetLocation.getWorld() == null
                || !entity.getWorld().equals(targetLocation.getWorld())) {
            handoffToResumeTask(bot, owner, "目標位置與隨從不同世界，直接繼續原本的任務。");
            return;
        }

        elapsedTicks++;
        if (elapsedTicks >= MAX_WALK_TICKS) {
            handoffToResumeTask(bot, owner, "返回死亡地點已逾時，改為直接繼續原本的任務。");
            return;
        }

        boolean arrived = mover.moveToward(
                bot,
                owner,
                targetLocation,
                ARRIVAL_DISTANCE,
                1.2,
                botManager,
                botManager.getCoreProtect(),
                botManager.getProtection()
        );
        if (arrived) {
            mover.cleanupAll(bot, owner, botManager, botManager.getCoreProtect(), botManager.getProtection());
            handoffToResumeTask(bot, owner, "已抵達死亡地點，繼續執行原本的任務！");
        }
    }

    private void handoffToResumeTask(BotInstance bot, Player owner, String message) {
        if (resumeTask != null) {
            owner.sendMessage(Component.text("聰明的村名 " + bot.getShortLabel() + " " + message, NamedTextColor.GREEN));
            bot.setTask(resumeTask);
        } else {
            owner.sendMessage(Component.text("聰明的村名 " + bot.getShortLabel() + " 已返回死亡地點，目前待命中。", NamedTextColor.AQUA));
            bot.setTask(null);
        }
    }

    @Override
    public void stop(BotInstance bot) {
        LivingEntity entity = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        mover.cleanupAll(bot, owner, botManager, botManager.getCoreProtect(), botManager.getProtection());
        if (entity != null) {
            BotNavigator.stop(entity);
        }
    }

    @Override
    public String getName() {
        return "RETURN_AND_RESUME";
    }

    @Override
    public String getStatusText() {
        if (targetLocation == null) {
            return "返回續作中";
        }
        return "返回死亡地點中 (" + targetLocation.getBlockX() + ", "
                + targetLocation.getBlockY() + ", " + targetLocation.getBlockZ() + ")";
    }

    public Location getTargetLocation() {
        return targetLocation;
    }

    public BotTask getResumeTask() {
        return resumeTask;
    }
}
