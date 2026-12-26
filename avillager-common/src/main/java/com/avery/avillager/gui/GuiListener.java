package com.avery.avillager.gui;

import com.avery.avillager.actions.FillAction;
import com.avery.avillager.actions.FollowAction;
import com.avery.avillager.actions.HouseBlueprint;
import com.avery.avillager.actions.MineAction;
import com.avery.avillager.ai.PromptExporter;
import com.avery.avillager.api.BotMode;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.InventoryHolder;

/**
 * 處理控制面板與隨從背包 GUI 的點擊與關閉存檔事件。
 */
public class GuiListener implements Listener {

    private final BotManager botManager;

    public GuiListener(BotManager botManager) {
        this.botManager = botManager;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof ControlGui controlGui)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        BotInstance bot = controlGui.getBot();
        if (!botManager.canAccess(player, bot)) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這隻隨從。", NamedTextColor.RED));
            return;
        }

        switch (event.getRawSlot()) {
            case ControlGui.SLOT_FOLLOW -> {
                bot.setTask(new FollowAction(botManager.getConfig()));
                player.sendMessage(Component.text("隨從已開始跟隨並護衛你。", NamedTextColor.GREEN));
                player.closeInventory();
            }
            case ControlGui.SLOT_STOP -> {
                bot.setTask(null);
                player.sendMessage(Component.text("隨從已停止並原地待命。", NamedTextColor.YELLOW));
                player.closeInventory();
            }
            case ControlGui.SLOT_INVENTORY -> BotInventoryGui.open(player, bot, botManager.getConfig().getInventorySize());
            case ControlGui.SLOT_MODE -> {
                if (!player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    player.sendMessage(Component.text("只有管理員可以切換創造模式。", NamedTextColor.RED));
                    return;
                }
                BotMode next = (bot.getMode() == BotMode.CREATIVE) ? BotMode.SURVIVAL : BotMode.CREATIVE;
                botManager.updateBotMode(bot, next, player);
                ControlGui.open(player, bot);
            }
            case ControlGui.SLOT_POS1 -> {
                Location loc = player.getLocation().getBlock().getLocation();
                bot.setPos1(loc);
                player.sendMessage(Component.text(
                        "已設定選區點 pos1：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                        NamedTextColor.AQUA
                ));
                ControlGui.open(player, bot);
            }
            case ControlGui.SLOT_POS2 -> {
                Location loc = player.getLocation().getBlock().getLocation();
                bot.setPos2(loc);
                player.sendMessage(Component.text(
                        "已設定選區點 pos2：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                        NamedTextColor.AQUA
                ));
                ControlGui.open(player, bot);
            }
            case ControlGui.SLOT_MINE -> {
                BlockRegion region = bot.getRegion();
                if (region == null) {
                    player.sendMessage(Component.text("請先設定選區 pos1 與 pos2。", NamedTextColor.YELLOW));
                    return;
                }
                bot.setTask(new MineAction(botManager.getConfig(), botManager.getAdapter(), botManager, region, null));
                player.sendMessage(Component.text("已開始挖掘選區 " + region.formatSummary(), NamedTextColor.GREEN));
                player.closeInventory();
            }
            case ControlGui.SLOT_HOUSE -> {
                Location origin = player.getLocation().getBlock().getLocation();
                var plan = HouseBlueprint.generate(origin, "cottage", 9, 7, 4, "gable", Material.OAK_PLANKS);
                bot.setTask(new FillAction(
                        botManager.getConfig(),
                        botManager.getAdapter(),
                        botManager,
                        origin.getWorld().getUID(),
                        plan,
                        "建造 cottage 房屋（gable）"
                ));
                player.sendMessage(Component.text("已開始建造斜頂木屋（共 " + plan.size() + " 格）。", NamedTextColor.GREEN));
                player.closeInventory();
            }
            case ControlGui.SLOT_DISMISS -> {
                botManager.dismissBot(bot);
                player.sendMessage(Component.text("已收回隨從。", NamedTextColor.GRAY));
                player.closeInventory();
            }
            case ControlGui.SLOT_PROMPT -> {
                player.sendMessage(PromptExporter.createCopyComponent(bot));
                player.closeInventory();
            }
            case ControlGui.SLOT_RESUME -> {
                if (bot.getCurrentTask() == null) {
                    player.sendMessage(Component.text("目前沒有可繼續的任務。", NamedTextColor.YELLOW));
                } else {
                    bot.setPaused(false);
                    player.sendMessage(Component.text("已繼續目前任務：" + bot.getStatusText(), NamedTextColor.GREEN));
                }
                player.closeInventory();
            }
            default -> {
                // 忽略其他格位
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof BotInventoryGui invGui) {
            BotInstance bot = invGui.getBot();
            bot.setInventoryContents(event.getInventory().getContents(), botManager.getConfig().getInventorySize());
            botManager.saveAll();
        }
    }
}
