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
import com.avery.avillager.core.MineJob;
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
import java.util.UUID;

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
        if (holder instanceof BotInventoryGui invGui) {
            int rawSlot = event.getRawSlot();
            if (rawSlot >= invGui.getStorageSize() && rawSlot < invGui.getInventory().getSize()) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player) {
                    if (!botManager.canAccess(player, invGui.getBot())) {
                        invGui.invalidate();
                        player.closeInventory();
                        player.sendMessage(Component.text("你沒有權限操作這隻隨從的背包。", NamedTextColor.RED));
                        return;
                    }
                    int delta = (rawSlot == invGui.getPrevSlot()) ? -1
                            : (rawSlot == invGui.getNextSlot()) ? 1 : 0;
                    if (delta != 0 && invGui.getOpenedMode() == InventoryMode.INDEPENDENT) {
                        saveInventoryGuiContents(invGui, event.getInventory());
                        invGui.invalidate();
                        BotInventoryGui.switchPage(player, invGui, botManager, delta);
                    }
                }
                return;
            }
            // 防止 Shift-Click 將物品塞入底部導覽列
            if (event.isShiftClick() && rawSlot >= invGui.getInventory().getSize()) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player) {
                    org.bukkit.inventory.ItemStack current = event.getCurrentItem();
                    if (current != null && !current.getType().isAir()) {
                        org.bukkit.inventory.ItemStack[] storage = InventoryHelper.extractStorageContents(
                                event.getInventory(), invGui.getStorageSize()
                        );
                        org.bukkit.inventory.ItemStack leftover = InventoryHelper.addItem(storage, current);
                        InventoryHelper.syncToOpenInventory(event.getInventory(), storage, invGui.getStorageSize());
                        event.setCurrentItem(leftover);
                        saveInventoryGuiContents(invGui, event.getInventory());
                    }
                }
            }
            return;
        }
        if (!(holder instanceof ControlGui)
                && !(holder instanceof BuildManagerGui)
                && !(holder instanceof BuildProjectsGui)
                && !(holder instanceof SelectionManagerGui)
                && !(holder instanceof CoopDispatchGui)) {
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
        if (holder instanceof BuildProjectsGui projectsGui) {
            handleBuildProjectsClick(player, projectsGui, event.getRawSlot(), event.isShiftClick());
            return;
        }
        if (holder instanceof SelectionManagerGui selGui) {
            handleSelectionManagerClick(player, selGui, event.getRawSlot(), event.isShiftClick());
            return;
        }
        if (holder instanceof CoopDispatchGui coopGui) {
            handleCoopDispatchClick(player, coopGui, event.getRawSlot());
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
                BotManager.DismissResult result = botManager.dismissBotWithReturn(bot, player.getLocation());
                player.sendMessage(Component.text(formatDismissMessage("已收回聰明的村名 " + shortLabel + "。", result.items()), NamedTextColor.GRAY));
                player.closeInventory();
            }
            case ControlGui.SLOT_PROMPT -> {
                player.sendMessage(PromptExporter.createCopyComponent(bot));
                player.closeInventory();
            }
            case ControlGui.SLOT_RESUME -> {
                botManager.resumeTaskOrBuild(player, bot);
                player.closeInventory();
            }
            default -> {
                // 忽略其他格位
            }
        }
    }

    /**
     * 二次驗證玩家是否具備操作指定擁有者／隨從管理介面的權限。
     */
    private boolean canManage(Player player, UUID ownerUuid, BotInstance bot) {
        boolean isOwner = player.getUniqueId().equals(ownerUuid);
        return (bot != null) ? botManager.canAccess(player, bot)
                : (isOwner || player.hasPermission(BotManager.ADMIN_PERMISSION));
    }

    private void handleBuildManagerClick(Player player, UUID ownerUuid, BotInstance bot, int slot, boolean shiftClick) {
        if (!canManage(player, ownerUuid, bot)) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這個建築面板。", NamedTextColor.RED));
            return;
        }

        switch (slot) {
            case BuildManagerGui.SLOT_PROJECTS -> BuildProjectsGui.open(player, bot, botManager);
            case BuildManagerGui.SLOT_SELECTION_MENU -> SelectionManagerGui.open(player, bot, botManager);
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
                    botManager.pauseAllWorkersForBuild(ownerUuid, job);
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
                org.bukkit.inventory.ItemStack[] inv = botManager.getCombinedInventorySnapshot(ownerUuid, bot);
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
                    player.sendMessage(Component.text("目前沒有進行中的建築專案，請先建立或切換未完成的專案。", NamedTextColor.YELLOW));
                    return;
                }
                CoopDispatchGui.open(player, bot, botManager, CoopDispatchGui.TargetType.BUILD);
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

    private void handleBuildProjectsClick(Player player, BuildProjectsGui gui, int slot, boolean shiftClick) {
        UUID ownerUuid = gui.getOwnerUuid();
        BotInstance bot = gui.getBot();
        if (!canManage(player, ownerUuid, bot)) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這個建築專案列表。", NamedTextColor.RED));
            return;
        }
        if (slot == BuildProjectsGui.SLOT_BACK) {
            BuildManagerGui.open(player, bot, botManager);
            return;
        }
        java.util.UUID projectId = gui.getProjectIdAtSlot(slot);
        if (projectId == null) {
            return;
        }
        BuildJob job = botManager.getBuildProjectById(ownerUuid, projectId);
        if (job == null) {
            BuildProjectsGui.open(player, bot, botManager);
            return;
        }
        if (shiftClick) {
            botManager.removeBuildProject(ownerUuid, projectId);
            player.sendMessage(Component.text("已手動移除建築專案「" + job.getLabel() + "」。", NamedTextColor.GRAY));
        } else {
            botManager.selectBuildProject(ownerUuid, projectId);
            player.sendMessage(Component.text(
                    "已切換目前專案為「" + job.getLabel() + "」（固定起點：" + job.formatOrigin() + "）。",
                    NamedTextColor.GREEN
            ));
        }
        BuildProjectsGui.open(player, bot, botManager);
    }

    private void handleSelectionManagerClick(Player player, SelectionManagerGui gui, int slot, boolean shiftClick) {
        UUID ownerUuid = gui.getOwnerUuid();
        BotInstance bot = gui.getBot();
        if (!canManage(player, ownerUuid, bot)) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這個選區管理面板。", NamedTextColor.RED));
            return;
        }
        switch (slot) {
            case SelectionManagerGui.SLOT_POS1 -> {
                Location loc = player.getLocation().getBlock().getLocation();
                botManager.setSelectionPos1(ownerUuid, loc);
                player.sendMessage(Component.text(
                        "已設定選區 Pos1：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                        NamedTextColor.AQUA
                ));
                SelectionManagerGui.open(player, bot, botManager);
            }
            case SelectionManagerGui.SLOT_POS2 -> {
                Location loc = player.getLocation().getBlock().getLocation();
                botManager.setSelectionPos2(ownerUuid, loc);
                player.sendMessage(Component.text(
                        "已設定選區 Pos2：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")",
                        NamedTextColor.AQUA
                ));
                SelectionManagerGui.open(player, bot, botManager);
            }
            case SelectionManagerGui.SLOT_MINE_START -> {
                MineJob mineJob = ensureMineJob(player, ownerUuid);
                if (mineJob == null) {
                    return;
                }
                BotInstance target = (bot != null) ? bot : botManager.getPrimaryBot(ownerUuid);
                if (target == null) {
                    target = botManager.summonBot(player, BotMode.SURVIVAL);
                    if (target == null) {
                        return;
                    }
                }
                target.setTask(new MineAction(botManager.getConfig(), botManager.getAdapter(), botManager, mineJob));
                player.sendMessage(Component.text("已開始協作挖掘選區 " + mineJob.getRegion().formatSummary(), NamedTextColor.GREEN));
                SelectionManagerGui.open(player, target, botManager);
            }
            case SelectionManagerGui.SLOT_MINE_PAUSE -> {
                MineJob mineJob = botManager.getMineJob(ownerUuid);
                if (mineJob == null) {
                    player.sendMessage(Component.text("目前沒有進行中的挖掘任務。", NamedTextColor.YELLOW));
                } else {
                    int stopped = botManager.stopAllWorkersForMine(ownerUuid, mineJob);
                    player.sendMessage(Component.text("已暫停協作挖掘（已停止 " + stopped + " 隻隨從）。", NamedTextColor.YELLOW));
                }
                SelectionManagerGui.open(player, bot, botManager);
            }
            case SelectionManagerGui.SLOT_COOP_DISPATCH -> {
                MineJob mineJob = ensureMineJob(player, ownerUuid);
                if (mineJob == null) {
                    return;
                }
                CoopDispatchGui.open(player, bot, botManager, CoopDispatchGui.TargetType.MINE);
            }
            case SelectionManagerGui.SLOT_CLEAR -> {
                if (!shiftClick) {
                    player.sendMessage(Component.text("為避免誤操作，請使用「Shift + 左鍵」點擊以確認清除選區與挖掘任務。", NamedTextColor.YELLOW));
                    return;
                }
                botManager.clearSelection(ownerUuid);
                player.sendMessage(Component.text("已清除選區座標與挖掘任務。", NamedTextColor.GRAY));
                SelectionManagerGui.open(player, bot, botManager);
            }
            case SelectionManagerGui.SLOT_BACK -> BuildManagerGui.open(player, bot, botManager);
            default -> {
            }
        }
    }

    private MineJob ensureMineJob(Player player, java.util.UUID ownerUuid) {
        BlockRegion region = botManager.getSelectionRegion(ownerUuid);
        MineJob existing = botManager.getMineJob(ownerUuid);
        if (existing != null && !existing.isCompleted()
                && (region == null || existing.getRegion().sameBounds(region))) {
            return existing;
        }
        if (region == null) {
            player.sendMessage(Component.text("請先在選區面板設定 Pos1 與 Pos2。", NamedTextColor.YELLOW));
            return null;
        }
        if (existing != null) {
            botManager.clearMineJob(ownerUuid);
        }
        MineJob created = new MineJob(region, null);
        botManager.setMineJob(ownerUuid, created);
        return created;
    }

    private void handleCoopDispatchClick(Player player, CoopDispatchGui gui, int slot) {
        UUID ownerUuid = gui.getOwnerUuid();
        BotInstance bot = gui.getBot();
        if (!canManage(player, ownerUuid, bot)) {
            player.closeInventory();
            player.sendMessage(Component.text("你沒有權限操作這個協作派出面板。", NamedTextColor.RED));
            return;
        }
        CoopDispatchGui.TargetType targetType = gui.getTargetType();

        if (slot == CoopDispatchGui.SLOT_BACK) {
            if (targetType == CoopDispatchGui.TargetType.BUILD) {
                BuildManagerGui.open(player, bot, botManager);
            } else {
                SelectionManagerGui.open(player, bot, botManager);
            }
            return;
        }

        if (slot == CoopDispatchGui.SLOT_STOP_ALL) {
            if (targetType == CoopDispatchGui.TargetType.BUILD) {
                BuildJob job = botManager.getBuildJob(ownerUuid);
                int stopped = botManager.stopAllWorkersForBuild(ownerUuid, job);
                player.sendMessage(Component.text("已停止 " + stopped + " 隻建築協作隨從（專案進度已保留）。", NamedTextColor.YELLOW));
            } else {
                MineJob job = botManager.getMineJob(ownerUuid);
                int stopped = botManager.stopAllWorkersForMine(ownerUuid, job);
                player.sendMessage(Component.text("已停止 " + stopped + " 隻挖掘協作隨從（選區與進度已保留）。", NamedTextColor.YELLOW));
            }
            CoopDispatchGui.open(player, bot, botManager, targetType);
            return;
        }

        int requested = switch (slot) {
            case CoopDispatchGui.SLOT_DISPATCH_1 -> 1;
            case CoopDispatchGui.SLOT_DISPATCH_3 -> 3;
            case CoopDispatchGui.SLOT_DISPATCH_5 -> 5;
            case CoopDispatchGui.SLOT_DISPATCH_10 -> 10;
            case CoopDispatchGui.SLOT_DISPATCH_ALL -> Integer.MAX_VALUE;
            default -> 0;
        };
        if (requested <= 0) {
            return;
        }
        boolean allowSummon = (requested != Integer.MAX_VALUE);
        BotMode summonMode = (bot != null) ? bot.getMode() : BotMode.SURVIVAL;

        BotManager.DispatchResult result;
        if (targetType == CoopDispatchGui.TargetType.BUILD) {
            BuildJob job = botManager.getBuildJob(ownerUuid);
            if (job == null || job.isCompleted()) {
                player.sendMessage(Component.text("目前沒有可施工的建築專案。", NamedTextColor.YELLOW));
                return;
            }
            result = botManager.dispatchBotsToBuild(player, job, requested, summonMode, allowSummon);
            player.sendMessage(Component.text(
                    "建築「" + job.getLabel() + "」派遣完成：新召喚 " + result.newlySummoned()
                            + " 隻、調度現有 " + result.joinedExisting()
                            + " 隻，目前共 " + result.totalWorkers() + " 隻協作施工！",
                    NamedTextColor.GREEN
            ));
        } else {
            MineJob job = ensureMineJob(player, ownerUuid);
            if (job == null) {
                return;
            }
            result = botManager.dispatchBotsToMine(player, job, requested, summonMode, allowSummon);
            player.sendMessage(Component.text(
                    job.formatLabel() + " 派遣完成：新召喚 " + result.newlySummoned()
                            + " 隻、調度現有 " + result.joinedExisting()
                            + " 隻，目前共 " + result.totalWorkers() + " 隻協作挖掘！",
                    NamedTextColor.GREEN
            ));
        }
        if (result.hitLimit()) {
            player.sendMessage(Component.text(
                    "已達一般玩家隨從上限（" + botManager.getConfig().getMaxBotsPerPlayer() + " 隻）。",
                    NamedTextColor.YELLOW
            ));
        }
        CoopDispatchGui.open(player, bot != null ? bot : botManager.getPrimaryBot(ownerUuid), botManager, targetType);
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
            boolean alreadyOnJob = (bot.getCurrentTask() instanceof FillAction fill
                    && fill.getJob().getJobId().equals(job.getJobId()));
            if (!alreadyOnJob) {
                bot.setTask(new FillAction(botManager.getConfig(), botManager.getAdapter(), botManager, job));
            }
            int workerCount = botManager.resumeAllWorkersForBuild(bot.getOwnerUuid(), job);
            player.sendMessage(Component.text(
                    "已繼續建築「" + job.getLabel() + "」（進度：" + job.formatProgress()
                            + "，共 " + workerCount + " 隻協作隨從）。",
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

    private void saveInventoryGuiContents(BotInventoryGui invGui, org.bukkit.inventory.Inventory inventory) {
        org.bukkit.inventory.ItemStack[] contents = InventoryHelper.extractStorageContents(inventory, invGui.getStorageSize());
        BotInstance bot = invGui.getBot();
        if (invGui.isShared()) {
            botManager.commitSharedInventory(bot.getOwnerUuid(), contents);
        } else {
            botManager.commitEffectiveInventory(bot, contents, invGui.getOpenedMode());
        }
    }

    private static String formatDismissMessage(String base, BotManager.ReturnResult items) {
        if (items == null || !items.hasItems()) {
            return base;
        }
        StringBuilder sb = new StringBuilder(base).append(" 已歸還 ").append(items.returnedStacks()).append(" 組物品");
        if (items.droppedStacks() > 0) {
            sb.append("（").append(items.droppedStacks()).append(" 組因背包已滿掉落在腳邊）");
        }
        sb.append("。");
        return sb.toString();
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof BotInventoryGui invGui) {
            if (invGui.isInvalidated()) {
                return;
            }
            saveInventoryGuiContents(invGui, event.getInventory());
            botManager.saveAll();
        }
    }
}
