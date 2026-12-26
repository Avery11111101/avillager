package com.avery.avillager.gui;

import com.avery.avillager.actions.FillAction;
import com.avery.avillager.actions.FollowAction;
import com.avery.avillager.actions.HouseBlueprint;
import com.avery.avillager.actions.MineAction;
import com.avery.avillager.actions.PickupAction;
import com.avery.avillager.ai.BlueprintTextParser;
import com.avery.avillager.ai.DiscordBlueprintService;
import com.avery.avillager.ai.LitematicParser;
import com.avery.avillager.ai.PromptExporter;
import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import com.avery.avillager.core.InventoryHelper;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.InventoryHolder;

import java.util.Map;

/**
 * 處理控制面板、建築管理面板與隨從背包 GUI 的點擊與關閉存檔事件。
 */
public class GuiListener implements Listener {

    private final BotManager botManager;
    private final DiscordBlueprintService discordService;

    public GuiListener(BotManager botManager, DiscordBlueprintService discordService) {
        this.botManager = botManager;
        this.discordService = discordService;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof ControlGui) && !(holder instanceof BuildManagerGui)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        if (holder instanceof BuildManagerGui buildGui) {
            handleBuildManagerClick(player, buildGui.getOwnerUuid(), buildGui.getBot(), event.getRawSlot(), event.isShiftClick());
            return;
        }

        ControlGui controlGui = (ControlGui) holder;
        BotInstance bot = controlGui.getBot();
        if (!botManager.canAccess(player, bot)) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這隻隨從。", NamedTextColor.RED));
            return;
        }

        switch (event.getRawSlot()) {
            case ControlGui.SLOT_FOLLOW -> {
                bot.setTask(new FollowAction(botManager.getConfig(), botManager));
                player.sendMessage(Component.text("隨從已切換為跟隨護衛模式（建築進度已保留）。", NamedTextColor.GREEN));
                player.closeInventory();
            }
            case ControlGui.SLOT_PICKUP -> {
                bot.setTask(new PickupAction(botManager.getConfig(), botManager));
                player.sendMessage(Component.text("隨從已切換為撿掉落物模式（建築進度已保留）。", NamedTextColor.AQUA));
                player.closeInventory();
            }
            case ControlGui.SLOT_STOP -> {
                bot.setTask(null);
                player.sendMessage(Component.text("隨從已停止並原地待命。", NamedTextColor.YELLOW));
                player.closeInventory();
            }
            case ControlGui.SLOT_BUILD_MANAGER -> BuildManagerGui.open(player, bot, botManager);
            case ControlGui.SLOT_INVENTORY -> {
                if (botManager.getEffectiveInventoryMode(bot.getOwnerUuid()) == InventoryMode.PLAYER) {
                    player.sendMessage(Component.text("目前已設定為「與玩家共用背包」，隨從直接使用你的本體背包，無需另開介面。", NamedTextColor.AQUA));
                    return;
                }
                BotInventoryGui.open(player, bot, botManager, botManager.getConfig().getInventorySize());
            }
            case ControlGui.SLOT_INV_MODE -> {
                if (!botManager.getConfig().isAllowPlayerInventoryModeSwitch()
                        && !player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    player.sendMessage(Component.text("伺服器已關閉玩家自行切換背包模式。", NamedTextColor.RED));
                    return;
                }
                InventoryMode next = botManager.getEffectiveInventoryMode(bot.getOwnerUuid()).next();
                botManager.setPlayerInventoryMode(bot.getOwnerUuid(), next);
                player.sendMessage(Component.text("已切換背包模式為：" + next.getDisplayName(), NamedTextColor.AQUA));
                ControlGui.open(player, bot, botManager);
            }
            case ControlGui.SLOT_SELECT -> {
                botManager.selectBot(player.getUniqueId(), bot);
                player.sendMessage(Component.text("已將 " + bot.getShortLabel() + " 設為指令預設控制目標！", NamedTextColor.GREEN));
                ControlGui.open(player, bot, botManager);
            }
            case ControlGui.SLOT_MODE -> {
                if (!player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    player.sendMessage(Component.text("只有管理員可以切換創造模式。", NamedTextColor.RED));
                    return;
                }
                BotMode next = (bot.getMode() == BotMode.CREATIVE) ? BotMode.SURVIVAL : BotMode.CREATIVE;
                botManager.updateBotMode(bot, next, player);
                ControlGui.open(player, bot, botManager);
            }
            case ControlGui.SLOT_POS1 -> {
                Location loc = player.getLocation().getBlock().getLocation();
                bot.setPos1(loc);
                player.sendMessage(Component.text(
                        "已設定選區點 pos1：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                        NamedTextColor.AQUA
                ));
                ControlGui.open(player, bot, botManager);
            }
            case ControlGui.SLOT_POS2 -> {
                Location loc = player.getLocation().getBlock().getLocation();
                bot.setPos2(loc);
                player.sendMessage(Component.text(
                        "已設定選區點 pos2：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                        NamedTextColor.AQUA
                ));
                ControlGui.open(player, bot, botManager);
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
                startDefaultHouse(player, bot);
                player.closeInventory();
            }
            case ControlGui.SLOT_DISMISS -> {
                if (!event.isShiftClick()) {
                    player.sendMessage(Component.text("為避免誤操作，請使用「Shift + 左鍵」點擊以確認收回隨從。", NamedTextColor.YELLOW));
                    return;
                }
                String shortLabel = bot.getShortLabel();
                botManager.dismissBot(bot);
                player.sendMessage(Component.text("已收回聰明的村名 " + shortLabel + "。", NamedTextColor.GRAY));
                player.closeInventory();
            }
            case ControlGui.SLOT_PROMPT -> {
                player.sendMessage(PromptExporter.createCopyComponent(bot));
                player.closeInventory();
            }
            case ControlGui.SLOT_RESUME -> {
                resumeBuildOrTask(player, bot);
                player.closeInventory();
            }
            default -> {
                // 忽略其他格位
            }
        }
    }

    private void handleBuildManagerClick(Player player, java.util.UUID ownerUuid, BotInstance bot, int slot, boolean shiftClick) {
        boolean isOwner = player.getUniqueId().equals(ownerUuid);
        boolean canManage = (bot != null) ? botManager.canAccess(player, bot)
                : (isOwner || player.hasPermission(BotManager.ADMIN_PERMISSION));
        if (!canManage) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這個建築面板。", NamedTextColor.RED));
            return;
        }

        switch (slot) {
            case BuildManagerGui.SLOT_RESUME -> {
                BotInstance target = (bot != null) ? bot : botManager.getPrimaryBot(ownerUuid);
                BuildJob job = botManager.getBuildJob(ownerUuid);
                if (target == null) {
                    if (job == null || job.isCompleted()) {
                        player.sendMessage(Component.text("目前沒有可繼續的建築，請先建立木屋或讀取藍圖。", NamedTextColor.YELLOW));
                        return;
                    }
                    target = botManager.summonBot(player, BotMode.SURVIVAL);
                    if (target == null) {
                        return;
                    }
                }
                resumeBuildOrTask(player, target);
                player.closeInventory();
            }
            case BuildManagerGui.SLOT_PAUSE -> {
                BuildJob job = botManager.getBuildJob(ownerUuid);
                if (job == null) {
                    player.sendMessage(Component.text("目前沒有進行中的建築任務。", NamedTextColor.YELLOW));
                } else {
                    job.setPaused(true);
                    for (BotInstance b : botManager.getBotsByOwner(ownerUuid)) {
                        if (b.getCurrentTask() instanceof FillAction) {
                            b.setPaused(true);
                        }
                    }
                    botManager.saveAll();
                    player.sendMessage(Component.text("已暫停建築並保留進度：" + job.formatProgress(), NamedTextColor.YELLOW));
                }
                BuildManagerGui.open(player, bot, botManager);
            }
            case BuildManagerGui.SLOT_MISSING -> {
                BuildJob job = botManager.getBuildJob(ownerUuid);
                if (job == null) {
                    player.sendMessage(Component.text("目前沒有進行中的建築任務。", NamedTextColor.YELLOW));
                    return;
                }
                World world = Bukkit.getWorld(job.getWorldUuid());
                org.bukkit.inventory.ItemStack[] inv = (bot != null)
                        ? botManager.getEffectiveInventory(bot)
                        : botManager.getSharedInventory(ownerUuid);
                Map<Material, Integer> missing = job.calculateMissingMaterials(world, inv);
                if (missing.isEmpty()) {
                    player.sendMessage(Component.text("隨從背包內建材充足，可繼續施工！", NamedTextColor.GREEN));
                } else {
                    player.sendMessage(Component.text("建築「" + job.getLabel() + "」尚缺建材：", NamedTextColor.YELLOW)
                            .append(InventoryHelper.formatMissingMaterials(missing)));
                }
                player.closeInventory();
            }
            case BuildManagerGui.SLOT_DC_FETCH -> {
                player.closeInventory();
                player.sendMessage(Component.text("正在從 Discord 讀取最新藍圖，請稍候...", NamedTextColor.AQUA));
                Location origin = botManager.resolveBuildOrigin(player);
                discordService.fetchBlueprintAsync(botManager.getConfig(), null).thenAccept(result ->
                        Bukkit.getScheduler().runTask(botManager.getPlugin(), () -> {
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
                            BuildJob newJob = new BuildJob(origin.getWorld().getUID(), parsed.blocks(), parsed.label());
                            botManager.setBuildJob(ownerUuid, newJob);
                            botManager.saveAll();
                            BotInstance target = (bot != null) ? bot : botManager.getPrimaryBot(ownerUuid);
                            if (target != null) {
                                target.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, newJob));
                                player.sendMessage(Component.text(
                                        "已從 Discord 讀取「" + parsed.label() + "」（共 " + parsed.blocks().size() + " 格）並開始施工！",
                                        NamedTextColor.GREEN
                                ));
                            } else {
                                player.sendMessage(Component.text(
                                        "已從 Discord 讀取「" + parsed.label() + "」（共 " + parsed.blocks().size() + " 格）並預存藍圖！召喚隨從後即可開始施工。",
                                        NamedTextColor.GREEN
                                ));
                            }
                        })
                );
            }
            case BuildManagerGui.SLOT_SET_ORIGIN -> {
                Location newOrigin = player.getLocation().getBlock().getLocation();
                botManager.setBuildOrigin(ownerUuid, newOrigin);
                BuildJob existing = botManager.getBuildJob(ownerUuid);
                if (existing != null && existing.getPlacedCount() == 0 && existing.relocateOrigin(
                        newOrigin.getBlockX(), newOrigin.getBlockY(), newOrigin.getBlockZ())) {
                    botManager.saveAll();
                    player.sendMessage(Component.text(
                            "已設定建築起點：(" + newOrigin.getBlockX() + ", " + newOrigin.getBlockY() + ", " + newOrigin.getBlockZ()
                                    + ")，並已將尚未開工的藍圖平移至新起點！",
                            NamedTextColor.GREEN
                    ));
                } else {
                    player.sendMessage(Component.text(
                            "已設定預設建築起點：(" + newOrigin.getBlockX() + ", " + newOrigin.getBlockY() + ", " + newOrigin.getBlockZ() + ")。",
                            NamedTextColor.AQUA
                    ));
                }
                BuildManagerGui.open(player, bot, botManager);
            }
            case BuildManagerGui.SLOT_NEW_HOUSE -> {
                startDefaultHouse(player, bot);
                player.closeInventory();
            }
            case BuildManagerGui.SLOT_CLEAR -> {
                if (!shiftClick) {
                    player.sendMessage(Component.text("為避免誤操作，請使用「Shift + 左鍵」點擊以確認清除建築任務。", NamedTextColor.YELLOW));
                    return;
                }
                botManager.clearBuildJob(ownerUuid);
                player.sendMessage(Component.text("已清除建築任務與保留進度。", NamedTextColor.GRAY));
                BuildManagerGui.open(player, bot, botManager);
            }
            case BuildManagerGui.SLOT_COOP_SUMMON -> {
                BuildJob job = botManager.getBuildJob(ownerUuid);
                if (job == null || job.isCompleted()) {
                    player.sendMessage(Component.text("目前沒有進行中的建築，請先建立木屋或讀取藍圖。", NamedTextColor.YELLOW));
                    return;
                }
                int currentCount = botManager.getBotsByOwner(ownerUuid).size();
                if (currentCount < botManager.getConfig().getMaxBotsPerPlayer()
                        || player.hasPermission(BotManager.ADMIN_PERMISSION)) {
                    BotMode summonMode = (bot != null) ? bot.getMode() : BotMode.SURVIVAL;
                    BotInstance extra = botManager.summonBot(player, summonMode);
                    if (extra != null) {
                        extra.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, job));
                        player.sendMessage(Component.text(
                                "已召喚協作隨從 " + extra.getShortLabel() + " 加入「" + job.getLabel() + "」！",
                                NamedTextColor.GREEN
                        ));
                    }
                } else {
                    player.sendMessage(Component.text(
                            "已達隨從召喚上限（" + botManager.getConfig().getMaxBotsPerPlayer() + " 隻），將改為召集你現有的隨從一同協作。",
                            NamedTextColor.YELLOW
                    ));
                }
                int joined = botManager.joinBotsToBuild(player, job);
                player.sendMessage(Component.text(
                        "目前共有 " + job.getActiveWorkerCount() + " 隻隨從協作施工（本次新加入 " + joined + " 隻）。",
                        NamedTextColor.AQUA
                ));
                BuildManagerGui.open(player, bot != null ? bot : botManager.getPrimaryBot(ownerUuid), botManager);
            }
            case BuildManagerGui.SLOT_BACK -> {
                if (bot != null) {
                    ControlGui.open(player, bot, botManager);
                } else {
                    player.closeInventory();
                }
            }
            default -> {
                // 忽略其他格位
            }
        }
    }

    private void startDefaultHouse(Player player, BotInstance bot) {
        Location origin = botManager.resolveBuildOrigin(player);
        var plan = HouseBlueprint.generate(origin, "cottage", 9, 7, 4, "gable", Material.OAK_PLANKS);
        BuildJob job = new BuildJob(origin.getWorld().getUID(), plan, "建造 cottage 房屋（gable）");
        botManager.setBuildJob(player.getUniqueId(), job);
        botManager.saveAll();
        BotInstance target = (bot != null) ? bot : botManager.getPrimaryBot(player.getUniqueId());
        if (target != null) {
            target.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, job));
            player.sendMessage(Component.text(
                    "已開始建造斜頂木屋（共 " + plan.size() + " 格，起點："
                            + origin.getBlockX() + ", " + origin.getBlockY() + ", " + origin.getBlockZ() + "）。",
                    NamedTextColor.GREEN
            ));
        } else {
            player.sendMessage(Component.text(
                    "已預先建立斜頂木屋藍圖（共 " + plan.size() + " 格，起點："
                            + origin.getBlockX() + ", " + origin.getBlockY() + ", " + origin.getBlockZ()
                            + "），召喚隨從後即可開始施工！",
                    NamedTextColor.GREEN
            ));
        }
    }

    private void resumeBuildOrTask(Player player, BotInstance bot) {
        BuildJob job = botManager.getBuildJob(bot.getOwnerUuid());
        if (job != null && !job.isCompleted()) {
            if (bot.getCurrentTask() instanceof FillAction fill && fill.getJob() == job) {
                job.setPaused(false);
                bot.setPaused(false);
            } else {
                bot.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, job));
            }
            player.sendMessage(Component.text(
                    "已繼續建築「" + job.getLabel() + "」（進度：" + job.formatProgress() + "）。",
                    NamedTextColor.GREEN
            ));
            return;
        }
        if (bot.getCurrentTask() == null) {
            player.sendMessage(Component.text("目前沒有可繼續的任務或保留建築。", NamedTextColor.YELLOW));
        } else {
            bot.setPaused(false);
            player.sendMessage(Component.text("已繼續目前任務：" + bot.getStatusText(), NamedTextColor.GREEN));
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof BotInventoryGui invGui) {
            BotInstance bot = invGui.getBot();
            botManager.commitEffectiveInventory(bot, event.getInventory().getContents());
            botManager.saveAll();
        }
    }
}
