package com.avery.avillager.actions;

import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BotTask;
import com.avery.avillager.core.InventoryHelper;
import com.avery.avillager.core.PluginConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

/**
 * 主動撿取掉落物模式：
 * - 在擁有者或村民周圍掃描掉落物，移動過去吸收進 27 格背包（不傳送至掉落物，只用尋路與墊方塊）。
 * - 若沒有掉落物可撿，則維持靠近擁有者。
 */
public class PickupAction implements BotTask {

    private static final double PICKUP_REACH = 2.4;

    private final PluginConfig config;
    private final BotManager botManager;
    private final VillagerMover mover;
    private int scanCooldown = 0;
    private int pickedCount = 0;
    private boolean warnedFull = false;

    public PickupAction(PluginConfig config, BotManager botManager) {
        this.config = config;
        this.botManager = botManager;
        this.mover = new VillagerMover(config.isAllowFreeScaffold());
    }

    @Override
    public void start(BotInstance bot) {
        this.scanCooldown = 0;
        this.pickedCount = 0;
        this.warnedFull = false;
    }

    @Override
    public void tick(BotInstance bot) {
        Villager villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        if (villager == null || owner == null || !owner.isOnline()) {
            return;
        }

        if (!villager.getWorld().equals(owner.getWorld())) {
            // 僅允許傳送至擁有者玩家
            mover.cleanupAll(bot, owner, botManager.getCoreProtect(), botManager.getProtection());
            villager.teleport(owner.getLocation());
            return;
        }

        CoreProtectBridge cp = botManager.getCoreProtect();
        RegionProtectionBridge prot = botManager.getProtection();

        if (scanCooldown > 0) {
            scanCooldown--;
        }

        Item target = findNearestPickableItem(bot, villager, owner);
        if (target == null) {
            mover.cleanupFarScaffolds(bot, owner, cp, prot, 2.8);
            double distSq = villager.getLocation().distanceSquared(owner.getLocation());
            double tpDist = config.getFollowTeleportDistance();
            double followDist = config.getFollowDistance();
            if (distSq > tpDist * tpDist) {
                mover.cleanupAll(bot, owner, cp, prot);
                villager.teleport(owner.getLocation());
                villager.getPathfinder().stopPathfinding();
            } else if (distSq > followDist * followDist) {
                villager.getPathfinder().moveTo(owner.getLocation(), 1.15);
            } else {
                villager.getPathfinder().stopPathfinding();
            }
            return;
        }

        Location itemLoc = target.getLocation();
        boolean arrived = mover.moveToward(bot, owner, itemLoc, PICKUP_REACH, 1.25, cp, prot);
        if (!arrived) {
            return;
        }

        ItemStack stack = target.getItemStack();
        ItemStack leftover = InventoryHelper.addItem(bot.getInventoryContents(), stack);
        if (leftover == null || leftover.getAmount() <= 0) {
            pickedCount += stack.getAmount();
            target.remove();
            warnedFull = false;
        } else if (leftover.getAmount() < stack.getAmount()) {
            pickedCount += (stack.getAmount() - leftover.getAmount());
            target.setItemStack(leftover);
            warnedFull = false;
        } else {
            if (!warnedFull) {
                owner.sendMessage(Component.text("隨從背包已滿，無法繼續撿取掉落物！", NamedTextColor.YELLOW));
                warnedFull = true;
            }
            return;
        }

        villager.swingMainHand();
        villager.getWorld().playSound(villager.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.7f, 1.2f);
        botManager.syncOpenInventoryViews(bot);
        botManager.saveAll();
    }

    private Item findNearestPickableItem(BotInstance bot, Villager villager, Player owner) {
        double radius = config.getPickupScanRadius();
        Item nearest = null;
        double nearestDistSq = Double.MAX_VALUE;

        for (Entity entity : villager.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()) {
                continue;
            }
            ItemStack stack = item.getItemStack();
            if (stack.getType().isAir() || stack.getAmount() <= 0) {
                continue;
            }
            if (!InventoryHelper.hasSpaceFor(bot.getInventoryContents(), stack)) {
                continue;
            }
            double dSq = item.getLocation().distanceSquared(villager.getLocation());
            if (dSq < nearestDistSq) {
                nearestDistSq = dSq;
                nearest = item;
            }
        }

        if (nearest != null) {
            return nearest;
        }

        for (Entity entity : owner.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()) {
                continue;
            }
            ItemStack stack = item.getItemStack();
            if (stack.getType().isAir() || stack.getAmount() <= 0) {
                continue;
            }
            if (!InventoryHelper.hasSpaceFor(bot.getInventoryContents(), stack)) {
                continue;
            }
            double dSq = item.getLocation().distanceSquared(villager.getLocation());
            if (dSq < nearestDistSq) {
                nearestDistSq = dSq;
                nearest = item;
            }
        }
        return nearest;
    }

    @Override
    public void stop(BotInstance bot) {
        Villager villager = bot.getEntity();
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        mover.cleanupAll(bot, owner, botManager.getCoreProtect(), botManager.getProtection());
        if (villager != null) {
            villager.getPathfinder().stopPathfinding();
        }
        botManager.saveAll();
    }

    @Override
    public String getName() {
        return "PICKUP";
    }

    @Override
    public String getStatusText() {
        return "撿取掉落物中（已撿 " + pickedCount + " 個）";
    }
}
