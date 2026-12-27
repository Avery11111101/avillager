package com.avery.avillager.command;

import com.avery.avillager.actions.FillAction;
import com.avery.avillager.actions.FollowAction;
import com.avery.avillager.actions.HouseBlueprint;
import com.avery.avillager.actions.MineAction;
import com.avery.avillager.actions.PickupAction;
import com.avery.avillager.ai.BlueprintTextParser;
import com.avery.avillager.ai.CommandParser;
import com.avery.avillager.ai.DiscordBlueprintService;
import com.avery.avillager.ai.LitematicParser;
import com.avery.avillager.ai.PromptExporter;
import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import com.avery.avillager.core.MineJob;
import com.avery.avillager.core.YamlAutoUpdater;
import com.avery.avillager.gui.BotInventoryGui;
import com.avery.avillager.gui.BuildManagerGui;
import com.avery.avillager.gui.ControlGui;
import com.avery.avillager.i18n.LanguageManager;
import com.avery.avillager.updater.GitHubUpdater;
import com.avery.avillager.updater.UpdateChannel;
import com.avery.avillager.updater.UpdateInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /avillager（別名 /abot）指令入口與 Tab 補全。
 */
public class AvillagerCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = Arrays.asList(
            "summon", "list", "select", "rename", "skin", "gui", "build", "inv", "invmode",
            "follow", "pickup", "stop", "resume", "pos1", "pos2",
            "mine", "fill", "house", "prompt", "dc", "run", "dismiss", "mode", "update", "reload"
    );

    private final JavaPlugin plugin;
    private final BotManager botManager;
    private final DiscordBlueprintService discordService;
    private final @Nullable GitHubUpdater updater;
    private final @Nullable LanguageManager languageManager;

    public AvillagerCommand(JavaPlugin plugin, BotManager botManager, DiscordBlueprintService discordService) {
        this(plugin, botManager, discordService, null, null);
    }

    public AvillagerCommand(JavaPlugin plugin, BotManager botManager, DiscordBlueprintService discordService,
                            @Nullable GitHubUpdater updater) {
        this(plugin, botManager, discordService, updater, null);
    }

    public AvillagerCommand(JavaPlugin plugin, BotManager botManager, DiscordBlueprintService discordService,
                            @Nullable GitHubUpdater updater, @Nullable LanguageManager languageManager) {
        this.plugin = plugin;
        this.botManager = botManager;
        this.discordService = discordService;
        this.updater = updater;
        this.languageManager = languageManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sendHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("update")) {
            handleUpdateCommand(sender, label, Arrays.copyOfRange(args, 1, args.length));
            return true;
        }
        if (sub.equals("reload")) {
            if (!sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                sender.sendMessage(msg("common.no-permission", NamedTextColor.RED, "權限不足。"));
                return true;
            }
            YamlAutoUpdater.FileUpdateResult configUpdate = syncConfigDefaults();
            plugin.reloadConfig();
            botManager.getConfig().reload(plugin.getConfig());
            botManager.reloadProtectionSettings();
            var cfg = botManager.getConfig();
            if (languageManager != null) {
                languageManager.reload(cfg.getLanguage());
            }
            String activeLang = (languageManager != null) ? languageManager.getActiveLanguage() : cfg.getLanguage();
            sender.sendMessage(msg(
                    "command.reload-success", NamedTextColor.GREEN,
                    "已重新載入 avillager 設定檔與語言檔（語言：" + activeLang
                            + "｜上限：" + cfg.getMaxBotsPerPlayer()
                            + "｜背包：" + cfg.getInventorySize() + " 格 / " + cfg.getDefaultInventoryMode().getDisplayName()
                            + "｜更新通道：" + cfg.getUpdaterChannel().getDisplayName() + "）。",
                    "language", activeLang,
                    "max_bots", String.valueOf(cfg.getMaxBotsPerPlayer()),
                    "inv_size", String.valueOf(cfg.getInventorySize()),
                    "inv_mode", cfg.getDefaultInventoryMode().getDisplayName(),
                    "channel", cfg.getUpdaterChannel().getDisplayName()
            ));
            if (configUpdate.updated() && !configUpdate.addedKeys().isEmpty()) {
                sender.sendMessage(msg(
                        "command.reload-config-merged", NamedTextColor.AQUA,
                        "已自動補齊 config.yml 新增欄位（原有設定已保留）：" + String.join(", ", configUpdate.addedKeys()),
                        "keys", String.join(", ", configUpdate.addedKeys())
                ));
            }
            if (languageManager != null) {
                for (Map.Entry<String, List<String>> entry : languageManager.getLastAddedKeysByFile().entrySet()) {
                    sender.sendMessage(msg(
                            "command.reload-lang-merged", NamedTextColor.AQUA,
                            "已自動補齊語言檔 " + entry.getKey() + " 的 " + entry.getValue().size() + " 個新鍵值（原有翻譯已保留）。",
                            "file", entry.getKey(),
                            "count", String.valueOf(entry.getValue().size())
                    ));
                }
            }
            if (cfg.isDiscordEnabled() && (cfg.getDiscordBotToken().isBlank() || cfg.getDiscordChannelId().isBlank())) {
                sender.sendMessage(msg(
                        "command.reload-discord-warning", NamedTextColor.YELLOW,
                        "提醒：discord.enabled 為 true，但尚未填寫 bot-token 或 channel-id。"
                ));
            }
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(msg("common.player-only", NamedTextColor.RED, "此指令僅限玩家使用。"));
            return true;
        }

        // 支援在指令參數末尾加上 @編號 / @名稱 來指定目標村民
        BotInstance explicitTarget = null;
        String[] effectiveArgs = args;
        if (args.length >= 2 && args[args.length - 1].startsWith("@")) {
            explicitTarget = botManager.resolveBotTarget(player.getUniqueId(), args[args.length - 1]);
            if (explicitTarget == null) {
                player.sendMessage(msg(
                        "common.bot-not-found", NamedTextColor.RED,
                        "找不到指定的隨從：" + args[args.length - 1],
                        "target", args[args.length - 1]
                ));
                return true;
            }
            effectiveArgs = Arrays.copyOf(args, args.length - 1);
        }
        args = effectiveArgs;

        switch (sub) {
            case "summon" -> {
                BotMode mode = (args.length >= 2) ? BotMode.fromString(args[1]) : BotMode.SURVIVAL;
                BotInstance bot = botManager.summonBot(player, mode);
                if (bot != null) {
                    bot.setTask(new FollowAction(botManager.getConfig(), botManager));
                    player.sendMessage(Component.text(
                            "已召喚聰明的村名 " + bot.getShortLabel() + "（" + bot.getMode().getDisplayName()
                                    + "，背包：" + botManager.getEffectiveInventoryMode(player.getUniqueId()).getDisplayName()
                                    + "），已設為預設控制目標。",
                            NamedTextColor.GREEN
                    ));
                }
            }
            case "list" -> handleList(player, label);
            case "select" -> {
                if (args.length < 2) {
                    player.sendMessage(Component.text("用法：/" + label + " select <編號|名稱>", NamedTextColor.YELLOW));
                    return true;
                }
                BotInstance target = botManager.resolveBotTarget(player.getUniqueId(), args[1]);
                if (target == null) {
                    player.sendMessage(Component.text("找不到編號或名稱為「" + args[1] + "」的隨從。", NamedTextColor.RED));
                    return true;
                }
                botManager.selectBot(player.getUniqueId(), target);
                player.sendMessage(Component.text("已切換預設控制隨從為：" + target.getShortLabel(), NamedTextColor.GREEN));
            }
            case "rename" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot == null) {
                    return true;
                }
                if (args.length < 2) {
                    player.sendMessage(Component.text("用法：/" + label + " rename <名稱> [@編號]", NamedTextColor.YELLOW));
                    return true;
                }
                String newName = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                botManager.renameBot(bot, newName);
                player.sendMessage(Component.text("已將隨從 #" + bot.getBotNumber() + " 重新命名為：" + bot.getShortLabel(), NamedTextColor.GREEN));
            }
            case "skin" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot == null) {
                    return true;
                }
                if (args.length < 2) {
                    String currentSkin = (bot.getSkinName() == null) ? "跟隨召喚者" : bot.getSkinName();
                    player.sendMessage(msg(
                            "command.skin-current", NamedTextColor.AQUA,
                            "目前皮膚：" + currentSkin + "（用法：/" + label + " skin <玩家名稱|reset> [@編號]）",
                            "skin", currentSkin,
                            "label", label
                    ));
                    return true;
                }
                String rawSkin = args[1].trim();
                boolean reset = rawSkin.equalsIgnoreCase("reset") || rawSkin.equalsIgnoreCase("default") || rawSkin.equalsIgnoreCase("self");
                String targetSkin = reset ? null : rawSkin;
                if (!reset && !rawSkin.matches("^[A-Za-z0-9_]{3,16}$")) {
                    player.sendMessage(msg(
                            "command.skin-invalid", NamedTextColor.RED,
                            "無效的玩家名稱格式，請輸入 3～16 碼英數或底線。",
                            "name", rawSkin
                    ));
                    return true;
                }
                boolean appliedToMannequin = botManager.setBotSkin(bot, targetSkin, player, () -> {
                    if (player.isOnline()) {
                        player.sendMessage(msg(
                                reset ? "command.skin-reset" : "command.skin-updated",
                                NamedTextColor.GREEN,
                                reset
                                        ? "已重設隨從 " + bot.getShortLabel() + " 的皮膚為跟隨召喚者。"
                                        : "已將隨從 " + bot.getShortLabel() + " 的皮膚切換為：" + targetSkin,
                                "bot", bot.getShortLabel(),
                                "skin", targetSkin == null ? "" : targetSkin
                        ));
                    }
                });
                if (!appliedToMannequin) {
                    player.sendMessage(msg(
                            "command.skin-not-mannequin", NamedTextColor.YELLOW,
                            "目前隨從為原版村民外觀（config.yml 可設 appearance.entity-type: mannequin），已儲存皮膚設定將於下次召喚人偶時生效。"
                    ));
                } else if (!reset) {
                    player.sendMessage(msg(
                            "command.skin-applying", NamedTextColor.GRAY,
                            "正在套用玩家皮膚：" + targetSkin + "...",
                            "skin", targetSkin
                    ));
                }
            }
            case "invmode" -> {
                if (!botManager.getConfig().isAllowPlayerInventoryModeSwitch()
                        && !player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    player.sendMessage(Component.text("伺服器已關閉玩家自行切換背包模式。", NamedTextColor.RED));
                    return true;
                }
                InventoryMode nextMode = (args.length >= 2)
                        ? InventoryMode.fromString(args[1])
                        : botManager.getEffectiveInventoryMode(player.getUniqueId()).next();
                botManager.setPlayerInventoryMode(player.getUniqueId(), nextMode);
                player.sendMessage(Component.text("已切換背包模式為：" + nextMode.getDisplayName(), NamedTextColor.AQUA));
            }
            case "gui" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    ControlGui.open(player, bot, botManager);
                }
            }
            case "build" -> handleBuildCommand(player, explicitTarget, Arrays.copyOfRange(args, 1, args.length), label);
            case "inv" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    BotInventoryGui.open(player, bot, botManager, botManager.getConfig().getInventorySize());
                }
            }
            case "follow" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    bot.setTask(new FollowAction(botManager.getConfig(), botManager));
                    player.sendMessage(Component.text("隨從 " + bot.getShortLabel() + " 已切換為跟隨護衛模式（建築進度已保留）。", NamedTextColor.GREEN));
                }
            }
            case "pickup" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    bot.setTask(new PickupAction(botManager.getConfig(), botManager));
                    player.sendMessage(Component.text("隨從 " + bot.getShortLabel() + " 已切換為撿掉落物模式（建築進度已保留）。", NamedTextColor.AQUA));
                }
            }
            case "stop" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    bot.setTask(null);
                    player.sendMessage(Component.text("隨從 " + bot.getShortLabel() + " 已停止並待命。", NamedTextColor.YELLOW));
                }
            }
            case "resume" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    botManager.resumeTaskOrBuild(player, bot);
                }
            }
            case "pos1" -> handleSetPosition(player, explicitTarget, true, Arrays.copyOfRange(args, 1, args.length));
            case "pos2" -> handleSetPosition(player, explicitTarget, false, Arrays.copyOfRange(args, 1, args.length));
            case "mine" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot == null) {
                    return true;
                }
                BlockRegion region = resolveSelectionRegion(player, bot);
                if (region == null) {
                    player.sendMessage(Component.text("請先使用 /" + label + " pos1 與 /" + label + " pos2 設定同一世界的選區。", NamedTextColor.YELLOW));
                    return true;
                }
                if (isRegionTooLarge(player, region)) {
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
                MineJob mineJob = new MineJob(region, filter);
                botManager.setMineJob(player.getUniqueId(), mineJob);
                bot.setTask(new MineAction(botManager.getConfig(), botManager.getAdapter(), botManager, mineJob));
                String filterText = (filter == null) ? "全部方塊" : filter.name();
                player.sendMessage(Component.text(
                        "已開始挖掘選區 " + region.formatSummary() + "（目標：" + filterText + "）。",
                        NamedTextColor.GREEN
                ));
            }
            case "fill" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot == null) {
                    return true;
                }
                if (args.length < 2) {
                    player.sendMessage(Component.text("用法：/" + label + " fill <方塊材質>", NamedTextColor.YELLOW));
                    return true;
                }
                Material material = Material.matchMaterial(args[1]);
                if (material == null || !material.isBlock()) {
                    player.sendMessage(Component.text("找不到有效的方塊材質：" + args[1], NamedTextColor.RED));
                    return true;
                }
                executeFill(player, bot, material, label);
            }
            case "house" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot == null) {
                    return true;
                }
                String raw = "HOUSE" + (args.length > 1 ? " " + String.join(" ", Arrays.copyOfRange(args, 1, args.length)) : "");
                CommandParser.ParsedCommand parsed = CommandParser.parse(raw);
                if (!parsed.isValid()) {
                    player.sendMessage(Component.text(parsed.errorMessage(), NamedTextColor.RED));
                    return true;
                }
                executeHouse(player, bot, parsed);
            }
            case "prompt" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    player.sendMessage(PromptExporter.createCopyComponent(bot));
                }
            }
            case "dc" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot != null) {
                    handleDiscordCommand(player, bot, Arrays.copyOfRange(args, 1, args.length), label);
                }
            }
            case "run" -> {
                BotInstance bot = requireBot(player, explicitTarget, label);
                if (bot == null) {
                    return true;
                }
                if (args.length < 2) {
                    player.sendMessage(Component.text("用法：/" + label + " run <AI短指令>", NamedTextColor.YELLOW));
                    return true;
                }
                String raw = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                CommandParser.ParsedCommand parsed = CommandParser.parse(raw);
                if (!parsed.isValid()) {
                    player.sendMessage(Component.text("指令解析失敗：" + parsed.errorMessage(), NamedTextColor.RED));
                    return true;
                }
                executeParsedCommand(player, bot, parsed, label);
            }
            case "dismiss" -> {
                if (args.length >= 2 && args[1].equalsIgnoreCase("all")) {
                    BotManager.DismissAllResult result = botManager.dismissAllBots(player.getUniqueId(), player.getLocation());
                    String msg = "已收回你的全部聰明村民（共 " + result.count() + " 隻）。";
                    if (result.items().hasItems()) {
                        msg += " 已歸還 " + result.items().returnedStacks() + " 組物品";
                        if (result.items().droppedStacks() > 0) {
                            msg += "（" + result.items().droppedStacks() + " 組因背包已滿掉落在腳邊）";
                        }
                        msg += "。";
                    }
                    player.sendMessage(Component.text(msg, NamedTextColor.GRAY));
                    return true;
                }
                BotInstance bot = (args.length >= 2)
                        ? botManager.resolveBotTarget(player.getUniqueId(), args[1])
                        : requireBot(player, explicitTarget, label);
                if (bot == null) {
                    if (args.length >= 2) {
                        player.sendMessage(Component.text("找不到編號或名稱為「" + args[1] + "」的隨從。", NamedTextColor.RED));
                    }
                    return true;
                }
                String shortLabel = bot.getShortLabel();
                BotManager.DismissResult result = botManager.dismissBotWithReturn(bot, player.getLocation());
                String msg = "已收回聰明的村名 " + shortLabel + "。";
                if (result.items().hasItems()) {
                    msg += " 已歸還 " + result.items().returnedStacks() + " 組物品";
                    if (result.items().droppedStacks() > 0) {
                        msg += "（" + result.items().droppedStacks() + " 組因背包已滿掉落在腳邊）";
                    }
                    msg += "。";
                }
                player.sendMessage(Component.text(msg, NamedTextColor.GRAY));
            }
            case "mode" -> {
                if (!player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    player.sendMessage(Component.text("只有管理員可以切換創造模式。", NamedTextColor.RED));
                    return true;
                }
                BotInstance bot = requireBot(player, explicitTarget, label);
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

    private BlockRegion resolveSelectionRegion(Player player, BotInstance bot) {
        BlockRegion region = botManager.getSelectionRegion(player.getUniqueId());
        return (region != null) ? region : bot.getRegion();
    }

    private void executeFill(Player player, BotInstance bot, Material material, String label) {
        BlockRegion region = resolveSelectionRegion(player, bot);
        if (region == null) {
            player.sendMessage(Component.text("請先使用 /" + label + " pos1 與 /" + label + " pos2 設定同一世界的選區。", NamedTextColor.YELLOW));
            return;
        }
        if (isRegionTooLarge(player, region)) {
            return;
        }
        bot.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, region, material));
        player.sendMessage(Component.text(
                "已開始填充選區 " + region.formatSummary() + "（材質：" + material.name() + "）。",
                NamedTextColor.GREEN
        ));
    }

    private void handleBuildCommand(Player player, BotInstance explicitTarget, String[] buildArgs, String label) {
        if (buildArgs.length == 0) {
            BotInstance bot = (explicitTarget != null) ? explicitTarget : botManager.getPrimaryBot(player.getUniqueId());
            BuildManagerGui.open(player, bot, botManager);
            return;
        }
        String sub = buildArgs[0].toLowerCase(Locale.ROOT);
        if (sub.equals("origin")) {
            Location foot = player.getLocation().getBlock().getLocation();
            PositionArgsParser.ParseResult parsed = PositionArgsParser.parse(
                    Arrays.copyOfRange(buildArgs, 1, buildArgs.length),
                    foot.getBlockX(), foot.getBlockY(), foot.getBlockZ()
            );
            if (!parsed.isValid()) {
                player.sendMessage(Component.text(parsed.errorMessage(), NamedTextColor.RED));
                return;
            }
            Location target = switch (parsed.mode()) {
                case FOOT -> foot;
                case TARGET_BLOCK -> {
                    Block hit = player.getTargetBlockExact(PositionArgsParser.MAX_TARGET_DISTANCE, FluidCollisionMode.NEVER);
                    yield (hit != null) ? hit.getLocation() : null;
                }
                case COORDINATES -> new Location(player.getWorld(), parsed.x(), parsed.y(), parsed.z());
                default -> null;
            };
            if (target == null) {
                player.sendMessage(Component.text("視線範圍內沒有可選取的方塊。", NamedTextColor.YELLOW));
                return;
            }
            botManager.setBuildOrigin(player.getUniqueId(), target);
            BuildJob existing = botManager.getBuildJob(player.getUniqueId());
            if (existing != null && existing.getPlacedCount() == 0
                    && existing.relocateOrigin(target.getBlockX(), target.getBlockY(), target.getBlockZ())) {
                botManager.saveAll();
                player.sendMessage(Component.text(
                        "已設定建築起點：(" + target.getBlockX() + ", " + target.getBlockY() + ", " + target.getBlockZ()
                                + ")，並已將尚未開工的藍圖平移至新起點！",
                        NamedTextColor.GREEN
                ));
            } else {
                player.sendMessage(Component.text(
                        "已設定預設建築起點：(" + target.getBlockX() + ", " + target.getBlockY() + ", " + target.getBlockZ() + ")。",
                        NamedTextColor.AQUA
                ));
            }
            return;
        }
        if (sub.equals("coop") || sub.equals("join")) {
            BuildJob job = botManager.getBuildJob(player.getUniqueId());
            if (job == null || job.isCompleted()) {
                player.sendMessage(Component.text("目前沒有進行中的建築任務，請先建立藍圖。", NamedTextColor.YELLOW));
                return;
            }
            int currentCount = botManager.getBotsByOwner(player.getUniqueId()).size();
            if (currentCount < botManager.getConfig().getMaxBotsPerPlayer()
                    || player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                BotInstance extra = botManager.summonBot(player, BotMode.SURVIVAL);
                if (extra != null) {
                    extra.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, job));
                }
            }
            int joined = botManager.joinBotsToBuild(player, job);
            player.sendMessage(Component.text(
                    "已召集協作施工！目前共有 " + job.getActiveWorkerCount() + " 隻隨從協作（本次加入 " + joined + " 隻）。",
                    NamedTextColor.GREEN
            ));
            return;
        }
        player.sendMessage(Component.text("用法：/" + label + " build [origin [h...|<x> <y> <z>] | coop]", NamedTextColor.YELLOW));
    }

    private void executeHouse(Player player, BotInstance bot, CommandParser.ParsedCommand parsed) {
        Location origin = botManager.resolveBuildOrigin(player);
        List<HouseBlueprint.PlannedBlock> plan = HouseBlueprint.generate(
                origin,
                parsed.style(),
                parsed.width(),
                parsed.depth(),
                parsed.wallHeight(),
                parsed.roofType(),
                parsed.material()
        );
        String houseLabel = "建造 " + parsed.style() + " 房屋（" + parsed.roofType() + "）";
        bot.setTask(new FillAction(
                botManager.getConfig(),
                botManager.getAdapter(),
                botManager,
                origin.getWorld().getUID(),
                plan,
                houseLabel
        ));
        player.sendMessage(Component.text(
                "已開始" + houseLabel + "（共 " + plan.size() + " 格，材質：" + parsed.material().name() + "）。",
                NamedTextColor.GREEN
        ));
    }

    private void executeParsedCommand(Player player, BotInstance bot, CommandParser.ParsedCommand parsed, String label) {
        switch (parsed.type()) {
            case FOLLOW -> {
                bot.setTask(new FollowAction(botManager.getConfig(), botManager));
                player.sendMessage(Component.text("已執行 AI 指令：FOLLOW（跟隨護衛）。", NamedTextColor.GREEN));
            }
            case PICKUP -> {
                bot.setTask(new PickupAction(botManager.getConfig(), botManager));
                player.sendMessage(Component.text("已執行 AI 指令：PICKUP（撿掉落物模式）。", NamedTextColor.AQUA));
            }
            case STOP -> {
                bot.setTask(null);
                player.sendMessage(Component.text("已執行 AI 指令：STOP（停止待命）。", NamedTextColor.YELLOW));
            }
            case MINE -> {
                BlockRegion region = resolveSelectionRegion(player, bot);
                if (region == null) {
                    player.sendMessage(Component.text("請先使用 /" + label + " pos1 與 /" + label + " pos2 設定同一世界的選區。", NamedTextColor.YELLOW));
                    return;
                }
                if (isRegionTooLarge(player, region)) {
                    return;
                }
                MineJob mineJob = new MineJob(region, parsed.material());
                botManager.setMineJob(player.getUniqueId(), mineJob);
                bot.setTask(new MineAction(botManager.getConfig(), botManager.getAdapter(), botManager, mineJob));
                String targetName = (parsed.material() == null) ? "全部方塊" : parsed.material().name();
                player.sendMessage(Component.text("已執行 AI 指令：MINE " + targetName, NamedTextColor.GREEN));
            }
            case FILL -> executeFill(player, bot, parsed.material(), label);
            case HOUSE -> executeHouse(player, bot, parsed);
            default -> player.sendMessage(Component.text("未知的 AI 指令。", NamedTextColor.RED));
        }
    }

    /**
     * 檢查選區體積是否超過預設上限，避免單次展開過大選區耗盡伺服器記憶體。
     */
    private boolean isRegionTooLarge(Player player, BlockRegion region) {
        if (region.getVolume() > BlockRegion.DEFAULT_MAX_VOLUME) {
            player.sendMessage(Component.text(
                    "選區體積過大（" + region.getVolume() + " 格），超過單次上限 "
                            + BlockRegion.DEFAULT_MAX_VOLUME + " 格，請縮小選區後再試。",
                    NamedTextColor.RED
            ));
            return true;
        }
        return false;
    }

    private void handleSetPosition(Player player, @Nullable BotInstance targetBot, boolean isPos1, String[] posArgs) {
        Location foot = player.getLocation().getBlock().getLocation();
        PositionArgsParser.ParseResult parsed = PositionArgsParser.parse(
                posArgs, foot.getBlockX(), foot.getBlockY(), foot.getBlockZ()
        );
        if (!parsed.isValid()) {
            player.sendMessage(Component.text(parsed.errorMessage(), NamedTextColor.RED));
            return;
        }

        Location target;
        String sourceLabel;
        switch (parsed.mode()) {
            case FOOT -> {
                target = foot;
                sourceLabel = "腳下位置";
            }
            case TARGET_BLOCK -> {
                Block hitBlock = player.getTargetBlockExact(PositionArgsParser.MAX_TARGET_DISTANCE, FluidCollisionMode.NEVER);
                if (hitBlock == null) {
                    player.sendMessage(Component.text(
                            "視線範圍（" + PositionArgsParser.MAX_TARGET_DISTANCE + " 格）內沒有可選取的方塊。",
                            NamedTextColor.YELLOW
                    ));
                    return;
                }
                target = hitBlock.getLocation();
                sourceLabel = "視線方塊";
            }
            case COORDINATES -> {
                target = new Location(player.getWorld(), parsed.x(), parsed.y(), parsed.z());
                sourceLabel = "指定座標";
            }
            default -> {
                return;
            }
        }

        java.util.UUID ownerUuid = (targetBot != null) ? targetBot.getOwnerUuid() : player.getUniqueId();
        if (isPos1) {
            botManager.setSelectionPos1(ownerUuid, target);
        } else {
            botManager.setSelectionPos2(ownerUuid, target);
        }
        String posName = isPos1 ? "pos1" : "pos2";
        player.sendMessage(Component.text(
                "已設定選區點 " + posName + "（" + sourceLabel + "）：("
                        + target.getBlockX() + ", " + target.getBlockY() + ", " + target.getBlockZ() + ")",
                NamedTextColor.AQUA
        ));
    }

    private void handleList(Player player, String label) {
        List<BotInstance> bots = botManager.getBotsByOwner(player.getUniqueId());
        if (bots.isEmpty()) {
            player.sendMessage(Component.text("你尚未召喚任何聰明的村名。", NamedTextColor.YELLOW));
            return;
        }
        InventoryMode invMode = botManager.getEffectiveInventoryMode(player.getUniqueId());
        player.sendMessage(Component.text(
                "=== 你的聰明的村名清單（" + bots.size() + " 隻｜背包：" + invMode.getDisplayName() + "）===",
                NamedTextColor.GOLD
        ));
        for (BotInstance bot : bots) {
            boolean selected = botManager.isSelectedBot(bot);
            String prefix = selected ? "★ " : "  ";
            String posText;
            if (bot.getEntity() != null) {
                Location l = bot.getEntity().getLocation();
                posText = "(" + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ() + ")";
            } else {
                posText = "未載入";
            }
            player.sendMessage(Component.text(
                    prefix + bot.getShortLabel() + "｜" + bot.getMode().getDisplayName()
                            + "｜" + bot.getStatusText() + "｜" + posText,
                    selected ? NamedTextColor.GREEN : NamedTextColor.GRAY
            ));
        }
        player.sendMessage(Component.text("提示：用 /" + label + " select <編號> 切換預設目標，或在指令尾端加 @編號 指定！", NamedTextColor.DARK_GRAY));
    }

    private BotInstance requireBot(Player player, BotInstance explicitTarget, String label) {
        if (explicitTarget != null) {
            return explicitTarget;
        }
        BotInstance bot = botManager.getPrimaryBot(player.getUniqueId());
        if (bot == null) {
            player.sendMessage(msg(
                    "common.no-bot", NamedTextColor.YELLOW,
                    "你尚未召喚任何聰明的村名，請先輸入 /" + label + " summon。",
                    "label", label
            ));
        }
        return bot;
    }

    private Component msg(String key, NamedTextColor color, String fallback, String... kvPairs) {
        if (languageManager != null) {
            return languageManager.component(key, color, kvPairs);
        }
        return Component.text(fallback, color);
    }

    private YamlAutoUpdater.FileUpdateResult syncConfigDefaults() {
        Path configPath = plugin.getDataFolder().toPath().resolve("config.yml");
        try (InputStream defaultIn = plugin.getResource("config.yml")) {
            return YamlAutoUpdater.updateFile(configPath, defaultIn);
        } catch (IOException ex) {
            plugin.getLogger().warning("自動更新 config.yml 失敗：" + ex.getMessage());
            return new YamlAutoUpdater.FileUpdateResult(false, false, List.of());
        }
    }

    private void handleUpdateCommand(CommandSender sender, String label, String[] upArgs) {
        if (!sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
            sender.sendMessage(msg("command.update-no-permission", NamedTextColor.RED, "權限不足，僅限管理員檢查或安裝更新。"));
            return;
        }
        if (updater == null) {
            sender.sendMessage(msg("command.update-not-initialized", NamedTextColor.RED, "更新模組尚未初始化。"));
            return;
        }
        var cfg = botManager.getConfig();
        if (!cfg.isUpdaterEnabled()) {
            sender.sendMessage(msg(
                    "command.update-disabled", NamedTextColor.YELLOW,
                    "config.yml 中 updater.enabled 為 false，請先啟用並執行 /" + label + " reload。",
                    "label", label
            ));
            return;
        }

        String action = (upArgs.length == 0) ? "check" : upArgs[0].toLowerCase(Locale.ROOT);
        if (action.equals("channel")) {
            if (upArgs.length < 2) {
                sender.sendMessage(msg(
                        "command.update-channel-current", NamedTextColor.AQUA,
                        "目前更新通道：" + cfg.getUpdaterChannel().getDisplayName()
                                + "（用法：/" + label + " update channel <release|prerelease|all>）",
                        "channel", cfg.getUpdaterChannel().getDisplayName(),
                        "label", label
                ));
                return;
            }
            UpdateChannel newChannel = UpdateChannel.parseStrict(upArgs[1]);
            if (newChannel == null) {
                sender.sendMessage(msg("command.update-channel-invalid", NamedTextColor.RED, "無效的更新通道，請選擇：release、prerelease 或 all。"));
                return;
            }
            plugin.getConfig().set("updater.channel", newChannel.getKey());
            plugin.saveConfig();
            cfg.reload(plugin.getConfig());
            sender.sendMessage(msg(
                    "command.update-channel-changed", NamedTextColor.GREEN,
                    "已切換並儲存預設更新通道為：" + newChannel.getDisplayName() + "（" + newChannel.getKey() + "）。",
                    "channel", newChannel.getDisplayName(),
                    "key", newChannel.getKey()
            ));
            return;
        }

        UpdateChannel targetChannel = (upArgs.length >= 2) ? UpdateChannel.parseStrict(upArgs[1]) : cfg.getUpdaterChannel();
        if (targetChannel == null) {
            sender.sendMessage(msg("command.update-channel-invalid", NamedTextColor.RED, "無效的更新通道，請選擇：release、prerelease 或 all。"));
            return;
        }

        if (action.equals("check")) {
            sender.sendMessage(msg(
                    "command.update-checking", NamedTextColor.AQUA,
                    "正在從 GitHub 檢查 MC " + updater.getMcVersion() + " 的" + targetChannel.getDisplayName() + "...",
                    "mc_version", updater.getMcVersion(),
                    "channel", targetChannel.getDisplayName()
            ));
            updater.checkForUpdateAsync(cfg, targetChannel).thenAccept(res ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (!res.success()) {
                            sender.sendMessage(Component.text(res.errorMessage(), NamedTextColor.RED));
                            return;
                        }
                        UpdateInfo latest = res.latest();
                        sender.sendMessage(msg(
                                "command.update-header", NamedTextColor.GOLD,
                                "=== GitHub 更新檢查（MC " + res.mcVersion() + "｜" + targetChannel.getDisplayName() + "）===",
                                "mc_version", res.mcVersion(),
                                "channel", targetChannel.getDisplayName()
                        ));
                        sender.sendMessage(msg(
                                "command.update-current-version", NamedTextColor.GRAY,
                                "目前版本：" + res.currentVersionLabel(),
                                "version", res.currentVersionLabel()
                        ));
                        sender.sendMessage(msg(
                                "command.update-latest-version",
                                res.updateAvailable() ? NamedTextColor.GREEN : NamedTextColor.AQUA,
                                "最新版本：" + latest.tagName() + " [" + latest.channelLabel() + "]（" + latest.assetName() + "）",
                                "tag", latest.tagName(),
                                "channel", latest.channelLabel(),
                                "asset", latest.assetName()
                        ));
                        if (res.updateAvailable()) {
                            sender.sendMessage(Component.text(
                                    "輸入 /" + label + " update install " + targetChannel.getKey() + " 即可刪除舊檔並更新！",
                                    NamedTextColor.YELLOW
                            ));
                        } else {
                            sender.sendMessage(Component.text("目前已是最新版本。", NamedTextColor.GREEN));
                        }
                    })
            );
            return;
        }

        if (action.equals("install") || action.equals("apply")) {
            sender.sendMessage(Component.text(
                    "正在下載 MC " + updater.getMcVersion() + " 的" + targetChannel.getDisplayName() + "並準備取代舊檔...",
                    NamedTextColor.AQUA
            ));
            updater.checkForUpdateAsync(cfg, targetChannel).thenCompose(checkRes -> {
                if (!checkRes.success()) {
                    return java.util.concurrent.CompletableFuture.completedFuture(
                            com.avery.avillager.updater.UpdateResult.InstallResult.failure(checkRes.errorMessage())
                    );
                }
                return updater.downloadAndReplaceAsync(cfg, checkRes.latest(), targetChannel);
            }).thenAccept(installRes ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (installRes.success()) {
                            sender.sendMessage(Component.text("[更新完成] " + installRes.message(), NamedTextColor.GREEN));
                        } else {
                            sender.sendMessage(Component.text("[更新失敗] " + installRes.message(), NamedTextColor.RED));
                        }
                    })
            );
            return;
        }

        sender.sendMessage(Component.text(
                "用法：/" + label + " update <check|install|channel> [release|prerelease|all]",
                NamedTextColor.YELLOW
        ));
    }

    private void handleDiscordCommand(Player player, BotInstance bot, String[] dcArgs, String label) {
        if (dcArgs.length == 0) {
            player.sendMessage(Component.text("用法：/" + label + " dc <upload [內容] | fetch [網址或訊息ID]>", NamedTextColor.YELLOW));
            return;
        }
        String action = dcArgs[0].toLowerCase(Locale.ROOT);
        if (action.equals("upload")) {
            String content = (dcArgs.length >= 2)
                    ? String.join(" ", Arrays.copyOfRange(dcArgs, 1, dcArgs.length))
                    : PromptExporter.buildPromptText(bot);
            player.sendMessage(Component.text("正在上傳至 Discord...", NamedTextColor.AQUA));
            discordService.uploadToWebhookAsync(botManager.getConfig(), content, player.getName()).thenAccept(result ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (result.success()) {
                            player.sendMessage(Component.text("已成功上傳至 Discord 頻道！", NamedTextColor.GREEN));
                        } else {
                            player.sendMessage(Component.text(result.errorMessage(), NamedTextColor.RED));
                        }
                    })
            );
            return;
        }
        if (action.equals("fetch")) {
            String target = (dcArgs.length >= 2) ? dcArgs[1] : null;
            player.sendMessage(Component.text("正在讀取 Discord 藍圖，請稍候...", NamedTextColor.AQUA));
            Location origin = botManager.resolveBuildOrigin(player);
            discordService.fetchBlueprintAsync(botManager.getConfig(), target).thenAccept(result ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (!result.success()) {
                            player.sendMessage(Component.text(result.errorMessage(), NamedTextColor.RED));
                            return;
                        }
                        BlueprintTextParser.ParseResult parsed = result.isLitematic()
                                ? LitematicParser.parse(origin, result.rawBytes(), result.sourceLabel())
                                : BlueprintTextParser.parse(origin, result.content(), result.sourceLabel());
                        if (!parsed.valid()) {
                            player.sendMessage(Component.text("藍圖解析失敗：" + parsed.errorMessage(), NamedTextColor.RED));
                            return;
                        }
                        bot.setTask(new FillAction(
                                botManager.getConfig(),
                                botManager.getAdapter(),
                                botManager,
                                origin.getWorld().getUID(),
                                parsed.blocks(),
                                parsed.label()
                        ));
                        player.sendMessage(Component.text(
                                "已從 Discord 讀取「" + parsed.label() + "」（共 " + parsed.blocks().size() + " 格）並開始施工！",
                                NamedTextColor.GREEN
                        ));
                    })
            );
            return;
        }
        player.sendMessage(Component.text("未知的 dc 子指令，請使用 upload 或 fetch。", NamedTextColor.YELLOW));
    }

    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage(Component.text("=== avillager（聰明的村名）指令 ===", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("/" + label + " summon [survival|creative] - 召喚隨從", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " list - 列出所有隨從與編號", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " select <編號|名稱> - 切換預設控制的隨從", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " rename <名稱> [@編號] - 幫隨從取名方便辨識", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " gui / build - 開啟控制介面或建築管理面板", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " inv - 開啟隨從背包（共用/獨立）", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " skin <玩家名稱|reset> - 切換隨從玩家皮膚（預設跟隨召喚者）", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " invmode <shared|player|independent> - 切換背包模式", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " follow / pickup / stop / resume - 跟隨/撿物/停止/繼續", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " pos1 / pos2 [h... | <x> <y> <z>] - 設定選區端點", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " mine [方塊] / fill <方塊> / house ... - 挖掘/填充/蓋房", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " prompt / dc <upload|fetch> / run <指令> - AI 與 Discord 藍圖", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("/" + label + " dismiss [編號|名稱|all] - 收回隨從（指令尾端可加 @編號）", NamedTextColor.GRAY));
        if (sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
            sender.sendMessage(Component.text("/" + label + " mode <survival|creative> - 切換模式", NamedTextColor.LIGHT_PURPLE));
            sender.sendMessage(Component.text("/" + label + " update <check|install|channel> [release|prerelease|all] - GitHub 自動更新", NamedTextColor.LIGHT_PURPLE));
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
                if ((sub.equals("mode") || sub.equals("reload") || sub.equals("update"))
                        && !sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    continue;
                }
                if (sub.equals("invmode") && !botManager.getConfig().isAllowPlayerInventoryModeSwitch()
                        && !sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    continue;
                }
                if (sub.startsWith(prefix)) {
                    completions.add(sub);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("update")
                && sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
            filterPrefix(completions, Arrays.asList("check", "install", "channel"), args[1]);
        } else if (args.length == 3 && args[0].equalsIgnoreCase("update")
                && sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
            filterPrefix(completions, Arrays.asList("release", "prerelease", "all"), args[2]);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("mode") || args[0].equalsIgnoreCase("summon"))) {
            if (sender.hasPermission(BotManager.ADMIN_PERMISSION)) {
                filterPrefix(completions, Arrays.asList("survival", "creative"), args[1]);
            } else if (args[0].equalsIgnoreCase("summon")) {
                filterPrefix(completions, List.of("survival"), args[1]);
            }
        } else if (args.length >= 2 && (args[0].equalsIgnoreCase("pos1") || args[0].equalsIgnoreCase("pos2"))) {
            if (args.length == 2) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                filterPrefix(completions, Arrays.asList("hit", "here", "~"), prefix);
                if (sender instanceof Player player) {
                    String xStr = String.valueOf(player.getLocation().getBlockX());
                    if (xStr.startsWith(prefix)) {
                        completions.add(xStr);
                    }
                }
            } else if (!args[1].toLowerCase(Locale.ROOT).startsWith("h")) {
                String prefix = args[args.length - 1];
                if ("~".startsWith(prefix)) {
                    completions.add("~");
                }
                if (sender instanceof Player player) {
                    if (args.length == 3) {
                        String yStr = String.valueOf(player.getLocation().getBlockY());
                        if (yStr.startsWith(prefix)) {
                            completions.add(yStr);
                        }
                    } else if (args.length == 4) {
                        String zStr = String.valueOf(player.getLocation().getBlockZ());
                        if (zStr.startsWith(prefix)) {
                            completions.add(zStr);
                        }
                    }
                }
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("mine") || args[0].equalsIgnoreCase("fill"))) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            for (Material mat : Material.values()) {
                if (!mat.isBlock() || mat.isLegacy() || mat.isAir()) {
                    continue;
                }
                String name = mat.name().toLowerCase(Locale.ROOT);
                if (name.startsWith(prefix)) {
                    completions.add(name);
                    if (completions.size() >= 40) {
                        break;
                    }
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("build")) {
            filterPrefix(completions, Arrays.asList("origin", "coop", "join"), args[1]);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("house")) {
            filterPrefix(completions, Arrays.asList("cottage", "flat"), args[1]);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("dc")) {
            filterPrefix(completions, Arrays.asList("upload", "fetch"), args[1]);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("invmode")) {
            filterPrefix(completions, Arrays.asList("shared", "player", "independent"), args[1]);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("skin")) {
            List<String> candidates = new ArrayList<>();
            candidates.add("reset");
            for (Player online : Bukkit.getOnlinePlayers()) {
                candidates.add(online.getName());
            }
            filterPrefix(completions, candidates, args[1]);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("select") || args[0].equalsIgnoreCase("dismiss"))
                && sender instanceof Player player) {
            List<String> candidates = new ArrayList<>();
            if (args[0].equalsIgnoreCase("dismiss")) {
                candidates.add("all");
            }
            for (BotInstance b : botManager.getBotsByOwner(player.getUniqueId())) {
                candidates.add(String.valueOf(b.getBotNumber()));
                if (b.getNickname() != null) {
                    candidates.add(b.getNickname());
                }
            }
            filterPrefix(completions, candidates, args[1]);
        } else if (args.length >= 2 && args[args.length - 1].startsWith("@") && sender instanceof Player player) {
            List<String> candidates = new ArrayList<>();
            for (BotInstance b : botManager.getBotsByOwner(player.getUniqueId())) {
                candidates.add("@" + b.getBotNumber());
                if (b.getNickname() != null) {
                    candidates.add("@" + b.getNickname());
                }
            }
            filterPrefix(completions, candidates, args[args.length - 1]);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("run")) {
            filterPrefix(completions, Arrays.asList("FOLLOW", "PICKUP", "STOP", "MINE", "FILL", "HOUSE"), args[1]);
        }
        return completions;
    }

    private static void filterPrefix(List<String> target, List<String> candidates, String rawPrefix) {
        String prefix = rawPrefix.toLowerCase(Locale.ROOT);
        for (String candidate : candidates) {
            if (candidate.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                target.add(candidate);
            }
        }
    }
}
