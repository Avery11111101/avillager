package com.avery.avillager.command;

import com.avery.avillager.actions.FollowAction;
import com.avery.avillager.actions.MineAction;
import com.avery.avillager.api.BotMode;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.gui.BotInventoryGui;
import com.avery.avillager.gui.ControlGui;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * /avillager（別名 /abot）指令入口與 Tab 補全。
 */
public class AvillagerCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = Arrays.asList(
            "summon", "gui", "inv", "follow", "stop", "pos1", "pos2", "mine", "dismiss", "mode", "reload"
    );

    private final JavaPlugin plugin;
    private final BotManager botManager;

    public AvillagerCommand(JavaPlugin plugin, BotManager botManager) {
        this.plugin = plugin;
        this.botManager = botManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sendHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("reload")) {
            if (!sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                sender.sendMessage(Component.text("權限不足。", NamedTextColor.RED));
                return true;
            }
            plugin.reloadConfig();
            botManager.getConfig().reload(plugin.getConfig());
            sender.sendMessage(Component.text("已重新載入 avillager 設定檔。", NamedTextColor.GREEN));
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("此指令僅限玩家使用。", NamedTextColor.RED));
            return true;
        }

        switch (sub) {
            case "summon" -> {
                BotMode mode = (args.length >= 2) ? BotMode.fromString(args[1]) : BotMode.SURVIVAL;
                BotInstance bot = botManager.summonBot(player, mode);
                if (bot != null) {
                    bot.setTask(new FollowAction(botManager.getConfig()));
                    player.sendMessage(Component.text(
                            "已召喚聰明的村名（" + bot.getMode().getDisplayName() + "），右鍵或輸入 /" + label + " gui 開啟面板。",
                            NamedTextColor.GREEN
                    ));
                }
            }
            case "gui" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    ControlGui.open(player, bot);
                }
            }
            case "inv" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    BotInventoryGui.open(player, bot, botManager.getConfig().getInventorySize());
                }
            }
            case "follow" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    bot.setTask(new FollowAction(botManager.getConfig()));
                    player.sendMessage(Component.text("隨從已切換為跟隨護衛模式。", NamedTextColor.GREEN));
                }
            }
            case "stop" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    bot.setTask(null);
                    player.sendMessage(Component.text("隨從已停止並待命。", NamedTextColor.YELLOW));
                }
            }
            case "pos1" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    Location loc = player.getLocation().getBlock().getLocation();
                    bot.setPos1(loc);
                    player.sendMessage(Component.text(
                            "已設定選區點 pos1：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                            NamedTextColor.AQUA
                    ));
                }
            }
            case "pos2" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    Location loc = player.getLocation().getBlock().getLocation();
                    bot.setPos2(loc);
                    player.sendMessage(Component.text(
                            "已設定選區點 pos2：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                            NamedTextColor.AQUA
                    ));
                }
            }
            case "mine" -> {
                BotInstance bot = requireBot(player);
                if (bot == null) {
                    return true;
                }
                BlockRegion region = bot.getRegion();
                if (region == null) {
                    player.sendMessage(Component.text("請先使用 /" + label + " pos1 與 /" + label + " pos2 設定同一世界的選區。", NamedTextColor.YELLOW));
                    return true;
                }
                Material filter = null;
                if (args.length >= 2) {
                    filter = Material.matchMaterial(args[1]);
                    if (filter == null || !filter.isBlock()) {
                        player.sendMessage(Component.text("找不到有效的方塊材質：" + args[1], NamedTextColor.RED));
                        return true;
                    }
                }
                bot.setTask(new MineAction(botManager.getConfig(), botManager.getAdapter(), botManager, region, filter));
                String filterText = (filter == null) ? "全部方塊" : filter.name();
                player.sendMessage(Component.text(
                        "已開始挖掘選區 " + region.formatSummary() + "（目標：" + filterText + "）。",
                        NamedTextColor.GREEN
                ));
            }
            case "dismiss" -> {
                BotInstance bot = requireBot(player);
                if (bot != null) {
                    botManager.dismissBot(bot);
                    player.sendMessage(Component.text("已收回你的聰明村民。", NamedTextColor.GRAY));
                }
            }
            case "mode" -> {
                if (!player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    player.sendMessage(Component.text("只有管理員可以切換創造模式。", NamedTextColor.RED));
                    return true;
                }
                BotInstance bot = requireBot(player);
                if (bot == null) {
                    return true;
                }
                if (args.length < 2) {
                    player.sendMessage(Component.text("用法：/" + label + " mode <survival|creative>", NamedTextColor.YELLOW));
                    return true;
                }
                botManager.updateBotMode(bot, BotMode.fromString(args[1]), player);
            }
            default -> sendHelp(player, label);
        }
        return true;
    }

    private BotInstance requireBot(Player player) {
        BotInstance bot = botManager.getPrimaryBot(player.getUniqueId());
        if (bot == null) {
            player.sendMessage(Component.text("你尚未召喚任何聰明村民，請先輸入 /avillager summon。", NamedTextColor.YELLOW));
        }
        return bot;
    }

    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage(Component.text("=== avillager（聰明的村名）指令 ===", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("/" + label + " summon [survival|creative] - 召喚隨從", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " gui - 開啟控制介面", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " inv - 開啟 27 格背包", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " follow - 跟隨並護衛玩家", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " stop - 停止並待命", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " pos1 / pos2 - 設定選區端點", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " mine [方塊] - 挖掘選區內方塊", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " dismiss - 收回隨從", NamedTextColor.GRAY));
        if (sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
            sender.sendMessage(Component.text("/" + label + " mode <survival|creative> - 切換模式", NamedTextColor.LIGHT_PURPLE));
            sender.sendMessage(Component.text("/" + label + " reload - 重新載入設定", NamedTextColor.LIGHT_PURPLE));
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String sub : SUBCOMMANDS) {
                if ((sub.equals("mode") || sub.equals("reload")) && !sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    continue;
                }
                if (sub.startsWith(prefix)) {
                    completions.add(sub);
                }
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("mode") || args[0].equalsIgnoreCase("summon"))) {
            if (sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                completions.addAll(Arrays.asList("survival", "creative"));
            } else if (args[0].equalsIgnoreCase("summon")) {
                completions.add("survival");
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mine")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            for (String sample : Arrays.asList("stone", "cobblestone", "oak_log", "dirt", "sand", "iron_ore", "coal_ore", "diamond_ore", "deepslate")) {
                if (sample.startsWith(prefix)) {
                    completions.add(sample);
                }
            }
        }
        return completions;
    }
}
