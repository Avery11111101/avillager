package com.avery.avillager.gui;

import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * 隨從控制面板箱子 GUI。
 */
public class ControlGui implements InventoryHolder {

    public static final int SLOT_STATUS = 4;
    public static final int SLOT_FOLLOW = 10;
    public static final int SLOT_PICKUP = 11;
    public static final int SLOT_STOP = 12;
    public static final int SLOT_BUILD_MANAGER = 13;
    public static final int SLOT_INVENTORY = 14;
    public static final int SLOT_INV_MODE = 15;
    public static final int SLOT_MODE = 16;
    public static final int SLOT_SELECT = 17;
    public static final int SLOT_POS1 = 18;
    public static final int SLOT_POS2 = 19;
    public static final int SLOT_MINE = 20;
    public static final int SLOT_HOUSE = 21;
    public static final int SLOT_DISMISS = 22;
    public static final int SLOT_PROMPT = 23;
    public static final int SLOT_RESUME = 24;

    private final BotInstance bot;
    private final BotManager botManager;
    private final Inventory inventory;

    public ControlGui(Player viewer, BotInstance bot) {
        this(viewer, bot, null);
    }

    public ControlGui(Player viewer, BotInstance bot, BotManager botManager) {
        this.bot = bot;
        this.botManager = botManager;
        this.inventory = Bukkit.createInventory(this, 27, Component.text("聰明的村名 - " + bot.getShortLabel()));
        populateItems(viewer);
    }

    private void populateItems(Player viewer) {
        ItemStack filler = buildButton(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        int invSize = (botManager != null) ? botManager.getConfig().getInventorySize() : 27;
        String invModeName = (botManager != null)
                ? botManager.getEffectiveInventoryMode(bot.getOwnerUuid()).getDisplayName()
                : "預設";
        boolean isPlayerMode = (botManager != null)
                && botManager.getEffectiveInventoryMode(bot.getOwnerUuid()) == com.avery.avillager.api.InventoryMode.PLAYER;
        boolean isSelected = (botManager != null) && botManager.isSelectedBot(bot);

        inventory.setItem(SLOT_STATUS, buildButton(
                Material.NAME_TAG,
                "隨從：" + bot.getShortLabel(),
                NamedTextColor.GOLD,
                List.of(
                        "狀態：" + bot.getStatusText(),
                        "模式：" + bot.getMode().getDisplayName(),
                        "背包：" + invModeName,
                        isSelected ? "目前是指令預設控制目標" : "可用 /avillager select " + bot.getBotNumber() + " 設為預設目標"
                )
        ));
        inventory.setItem(SLOT_FOLLOW, buildButton(
                Material.LEAD,
                "跟隨護衛",
                NamedTextColor.GREEN,
                List.of("目前狀態：" + bot.getStatusText(), "點擊讓隨從跟隨並保護你（不覆蓋建築進度）")
        ));

        inventory.setItem(SLOT_PICKUP, buildButton(
                Material.HOPPER,
                "撿掉落物模式",
                NamedTextColor.AQUA,
                List.of("主動幫你撿取周圍的地面掉落物", "自動收進隨從的 " + invSize + " 格背包")
        ));

        inventory.setItem(SLOT_STOP, buildButton(
                Material.BARRIER,
                "停止待命",
                NamedTextColor.YELLOW,
                List.of("停止目前進行中的任務")
        ));

        com.avery.avillager.core.BuildJob activeJob = (botManager != null)
                ? botManager.getBuildJob(bot.getOwnerUuid())
                : bot.getBuildJob();
        inventory.setItem(SLOT_BUILD_MANAGER, buildButton(
                Material.CRAFTING_TABLE,
                "建築管理面板",
                NamedTextColor.GOLD,
                List.of(
                        activeJob == null
                                ? "目前無進行中的建築"
                                : "保留進度：" + activeJob.getLabel() + "（" + activeJob.formatProgress() + "）",
                        "管理、暫停、繼續、協作建築或讀取 DC 藍圖"
                )
        ));

        inventory.setItem(SLOT_INVENTORY, buildButton(
                Material.CHEST,
                "開啟隨從背包",
                NamedTextColor.AQUA,
                isPlayerMode
                        ? List.of("目前模式：" + invModeName, "隨從直接使用你的本體背包，無需另開介面")
                        : List.of("目前模式：" + invModeName, "僅擁有者與管理員可開啟")
        ));

        if (botManager == null || botManager.getConfig().isAllowPlayerInventoryModeSwitch()
                || viewer.hasPermission(BotManager.ADMIN_PERMISSION)) {
            inventory.setItem(SLOT_INV_MODE, buildButton(
                    Material.ENDER_CHEST,
                    "切換背包模式",
                    NamedTextColor.AQUA,
                    List.of("目前：" + invModeName, "點擊循環：共用背包 → 與玩家共用 → 獨立背包")
            ));
        }

        inventory.setItem(SLOT_SELECT, buildButton(
                Material.COMPASS,
                isSelected ? "已是指令預設目標" : "設為指令預設目標",
                isSelected ? NamedTextColor.GREEN : NamedTextColor.YELLOW,
                List.of("下指令時會優先控制這隻 " + bot.getShortLabel(), "也可用 /avillager select " + bot.getBotNumber())
        ));

        if (viewer.hasPermission(BotManager.ADMIN_PERMISSION)) {
            inventory.setItem(SLOT_MODE, buildButton(
                    Material.NETHER_STAR,
                    "切換模式（管理員）",
                    NamedTextColor.LIGHT_PURPLE,
                    List.of("目前模式：" + bot.getMode().getDisplayName(), "點擊切換生存 / 創造模式")
            ));
        }

        BlockRegion region = bot.getRegion();
        inventory.setItem(SLOT_POS1, buildButton(
                Material.WOODEN_AXE,
                "設定選區 Pos1",
                NamedTextColor.AQUA,
                List.of(
                        formatCoordLine("目前", bot.getPos1()),
                        "將你目前站立位置設為 pos1"
                )
        ));

        inventory.setItem(SLOT_POS2, buildButton(
                Material.IRON_AXE,
                "設定選區 Pos2",
                NamedTextColor.AQUA,
                List.of(
                        formatCoordLine("目前", bot.getPos2()),
                        "將你目前站立位置設為 pos2"
                )
        ));

        inventory.setItem(SLOT_MINE, buildButton(
                Material.IRON_PICKAXE,
                "挖掘選區",
                NamedTextColor.GOLD,
                List.of(
                        region == null ? "尚未設定完整選區" : "目前選區：" + region.formatSummary(),
                        "點擊開始逐格挖掘選區"
                )
        ));

        inventory.setItem(SLOT_HOUSE, buildButton(
                Material.OAK_PLANKS,
                "蓋房範本（木屋）",
                NamedTextColor.GOLD,
                List.of("以你目前位置為起點建造斜頂木屋", "9×7 高 4（生存模式需備妥建材）")
        ));

        inventory.setItem(SLOT_DISMISS, buildButton(
                Material.TNT,
                "收回隨從",
                NamedTextColor.RED,
                List.of("移除此隨從實體並清除紀錄", "需使用 Shift + 左鍵 確認")
        ));

        inventory.setItem(SLOT_PROMPT, buildButton(
                Material.PAPER,
                "複製 AI 提示詞",
                NamedTextColor.AQUA,
                List.of("在聊天欄輸出可點擊複製的提示詞", "內含座標、選區與 " + invSize + " 格背包摘要")
        ));

        inventory.setItem(SLOT_RESUME, buildButton(
                Material.EMERALD,
                "繼續暫停任務",
                NamedTextColor.GREEN,
                List.of("目前狀態：" + bot.getStatusText(), "補料後點擊繼續執行")
        ));
    }

    private static String formatCoordLine(String prefix, org.bukkit.Location loc) {
        if (loc == null) {
            return prefix + "：未設定";
        }
        return prefix + "：(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")";
    }

    private ItemStack buildButton(Material material, String name, NamedTextColor color, List<String> loreLines) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, color));
            meta.lore(loreLines.stream()
                    .map(line -> Component.text(line, NamedTextColor.GRAY))
                    .toList());
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public BotInstance getBot() {
        return bot;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public static void open(Player player, BotInstance bot) {
        open(player, bot, null);
    }

    public static void open(Player player, BotInstance bot, BotManager botManager) {
        player.openInventory(new ControlGui(player, bot, botManager).getInventory());
    }
}
