package com.avery.avillager.gui;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 建築管理面板：
 * 即使切換隨從去跟隨或撿物，施工進度仍獨立保存於 {@link BuildJob}，可於此隨時繼續、暫停、檢查缺料或從 Discord 讀取新藍圖。
 */
public class BuildManagerGui implements InventoryHolder {

    public static final int SLOT_STATUS = 4;
    public static final int SLOT_RESUME = 10;
    public static final int SLOT_PAUSE = 12;
    public static final int SLOT_MISSING = 14;
    public static final int SLOT_DC_FETCH = 16;
    public static final int SLOT_NEW_HOUSE = 20;
    public static final int SLOT_CLEAR = 22;
    public static final int SLOT_BACK = 26;

    private final BotInstance bot;
    private final BotManager botManager;
    private final Inventory inventory;

    public BuildManagerGui(BotInstance bot) {
        this(bot, null);
    }

    public BuildManagerGui(BotInstance bot, BotManager botManager) {
        this.bot = bot;
        this.botManager = botManager;
        this.inventory = Bukkit.createInventory(this, 27, Component.text("聰明的村名 - 建築管理 (" + bot.getShortLabel() + ")"));
        populateItems();
    }

    private void populateItems() {
        ItemStack filler = buildButton(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        BuildJob job = bot.getBuildJob();

        if (job == null) {
            inventory.setItem(SLOT_STATUS, buildButton(
                    Material.BOOK,
                    "目前沒有進行中的建築",
                    NamedTextColor.GRAY,
                    List.of("可點擊下方「建立木屋藍圖」", "或使用 /avillager dc fetch 讀取 AI 藍圖")
            ));
        } else {
            String stateText = job.isCompleted() ? "已完成" : (job.isPaused() ? "已暫停（進度已保留）" : "施工中");
            World world = Bukkit.getWorld(job.getWorldUuid());
            Map<Material, Integer> missing = job.calculateMissingMaterials(
                    world,
                    (botManager != null) ? botManager.getEffectiveInventory(bot) : bot.getInventoryContents()
            );
            inventory.setItem(SLOT_STATUS, buildButton(
                    Material.BRICKS,
                    "目前建築：" + job.getLabel(),
                    NamedTextColor.GOLD,
                    List.of(
                            "狀態：" + stateText,
                            "進度：" + job.formatProgress() + " 格",
                            missing.isEmpty() ? "建材充足" : "尚缺 " + missing.size() + " 種建材（點擊缺料按鈕查看）"
                    )
            ));
        }

        inventory.setItem(SLOT_RESUME, buildButton(
                Material.EMERALD,
                "繼續 / 開始施工",
                NamedTextColor.GREEN,
                List.of("將保留的建築進度載入並繼續建造", "就算剛才切換去跟隨也不會遺失進度")
        ));

        inventory.setItem(SLOT_PAUSE, buildButton(
                Material.YELLOW_CONCRETE,
                "暫停施工",
                NamedTextColor.YELLOW,
                List.of("暫停建築並保留進度", "可接著讓隨從去跟隨或撿物")
        ));

        inventory.setItem(SLOT_MISSING, buildButton(
                Material.CHEST,
                "查看缺料清單（遊戲語言）",
                NamedTextColor.AQUA,
                List.of("在聊天欄列出所有尚缺的建材名稱", "自動依照你的遊戲語言顯示")
        ));

        inventory.setItem(SLOT_DC_FETCH, buildButton(
                Material.ENDER_PEARL,
                "從 Discord 讀取最新藍圖",
                NamedTextColor.LIGHT_PURPLE,
                List.of("讀取設定頻道內最新 AI 建築藍圖", "亦可手動輸入 /avillager dc fetch [網址]")
        ));

        inventory.setItem(SLOT_NEW_HOUSE, buildButton(
                Material.OAK_PLANKS,
                "建立斜頂木屋藍圖",
                NamedTextColor.GOLD,
                List.of("以你目前腳下位置為起點", "建立 9×7 高 4 的斜頂木屋施工任務")
        ));

        inventory.setItem(SLOT_CLEAR, buildButton(
                Material.TNT,
                "清除目前建築任務",
                NamedTextColor.RED,
                List.of("放棄並移除目前保留的建築進度", "需使用 Shift + 左鍵 確認")
        ));

        inventory.setItem(SLOT_BACK, buildButton(
                Material.ARROW,
                "返回控制面板",
                NamedTextColor.GRAY,
                List.of("回到聰明的村名主控制面板")
        ));
    }

    private ItemStack buildButton(Material material, String name, NamedTextColor color, List<String> loreLines) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, color));
            List<Component> lore = new ArrayList<>();
            for (String line : loreLines) {
                lore.add(Component.text(line, NamedTextColor.GRAY));
            }
            meta.lore(lore);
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
        player.openInventory(new BuildManagerGui(bot, botManager).getInventory());
    }
}
