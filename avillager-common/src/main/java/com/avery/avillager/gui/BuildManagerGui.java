package com.avery.avillager.gui;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 建築管理面板：
 * - 建築進度獨立保存於擁有者名下（{@link BotManager#getBuildJob(UUID)}），即使隨從死亡或收回也不會遺失。
 * - 可在尚未召喚隨從前先設定建築起點與讀取藍圖，再一鍵召喚隨從出來施工。
 * - 支援呼叫多隻隨從加入同一個建築一同協作（受設定檔 max-bots-per-player 與管理員權限控管）。
 */
public class BuildManagerGui implements InventoryHolder {

    public static final int SLOT_STATUS = 4;
    public static final int SLOT_RESUME = 10;
    public static final int SLOT_PAUSE = 12;
    public static final int SLOT_MISSING = 14;
    public static final int SLOT_DC_FETCH = 16;
    public static final int SLOT_SET_ORIGIN = 18;
    public static final int SLOT_NEW_HOUSE = 20;
    public static final int SLOT_CLEAR = 22;
    public static final int SLOT_COOP_SUMMON = 24;
    public static final int SLOT_BACK = 26;

    private final UUID ownerUuid;
    private final @Nullable BotInstance bot;
    private final @Nullable BotManager botManager;
    private final Inventory inventory;

    public BuildManagerGui(BotInstance bot) {
        this(bot.getOwnerUuid(), bot, null);
    }

    public BuildManagerGui(BotInstance bot, BotManager botManager) {
        this(bot.getOwnerUuid(), bot, botManager);
    }

    public BuildManagerGui(UUID ownerUuid, @Nullable BotInstance bot, @Nullable BotManager botManager) {
        this.ownerUuid = ownerUuid;
        this.bot = bot;
        this.botManager = botManager;
        String titleSuffix = (bot != null) ? bot.getShortLabel() : "規劃模式";
        this.inventory = Bukkit.createInventory(this, 27, Component.text("聰明的村名 - 建築管理 (" + titleSuffix + ")"));
        populateItems();
    }

    private void populateItems() {
        ItemStack filler = buildButton(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        BuildJob job = (botManager != null) ? botManager.getBuildJob(ownerUuid)
                : (bot != null ? bot.getBuildJob() : null);
        Location presetOrigin = (botManager != null) ? botManager.getBuildOrigin(ownerUuid) : null;
        String originLine = (presetOrigin != null)
                ? "預設起點：(" + presetOrigin.getBlockX() + ", " + presetOrigin.getBlockY() + ", " + presetOrigin.getBlockZ() + ")"
                : "預設起點：未設定（以目前腳下位置為準）";

        if (job == null) {
            inventory.setItem(SLOT_STATUS, buildButton(
                    Material.BOOK,
                    "目前沒有進行中的建築",
                    NamedTextColor.GRAY,
                    List.of(
                            originLine,
                            "可先設定建築起點並建立木屋藍圖",
                            "或使用 /avillager dc fetch 讀取 AI 藍圖"
                    )
            ));
        } else {
            String stateText = job.isCompleted() ? "已完成" : (job.isPaused() ? "已暫停（進度已保留）" : "施工中");
            World world = Bukkit.getWorld(job.getWorldUuid());
            ItemStack[] inv = (botManager != null && bot != null)
                    ? botManager.getEffectiveInventory(bot)
                    : (bot != null ? bot.getInventoryContents() : new ItemStack[0]);
            Map<Material, Integer> missing = job.calculateMissingMaterials(world, inv);
            int[] minOrigin = job.getMinOrigin();
            String jobOriginLine = (minOrigin != null)
                    ? "藍圖位置：(" + minOrigin[0] + ", " + minOrigin[1] + ", " + minOrigin[2] + ")"
                    : originLine;
            inventory.setItem(SLOT_STATUS, buildButton(
                    Material.BRICKS,
                    "目前建築：" + job.getLabel(),
                    NamedTextColor.GOLD,
                    List.of(
                            "狀態：" + stateText,
                            "進度：" + job.formatProgress() + " 格｜協作隨從：" + job.getActiveWorkerCount() + " 隻",
                            jobOriginLine,
                            missing.isEmpty() ? "建材充足" : "尚缺 " + missing.size() + " 種建材（點擊缺料按鈕查看）"
                    )
            ));
        }

        inventory.setItem(SLOT_RESUME, buildButton(
                Material.EMERALD,
                "繼續 / 開始施工",
                NamedTextColor.GREEN,
                List.of(
                        "將保留的建築進度載入並繼續建造",
                        bot == null ? "若尚未召喚隨從，點擊時會自動召喚出來施工" : "就算剛才死亡或切換去跟隨也不會遺失進度"
                )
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
                List.of("讀取設定頻道內最新 AI 建築藍圖", "優先放置於你預設的建築起點")
        ));

        inventory.setItem(SLOT_SET_ORIGIN, buildButton(
                Material.LODESTONE,
                "設定建築起點（錨點）",
                NamedTextColor.AQUA,
                List.of(
                        originLine,
                        "將你目前腳下位置設為建築起點",
                        "若藍圖尚未開始放置方塊，會一併平移到新位置"
                )
        ));

        inventory.setItem(SLOT_NEW_HOUSE, buildButton(
                Material.OAK_PLANKS,
                "建立斜頂木屋藍圖",
                NamedTextColor.GOLD,
                List.of("優先使用已設定的起點（否則為目前腳下）", "建立 9×7 高 4 的斜頂木屋施工任務")
        ));

        inventory.setItem(SLOT_CLEAR, buildButton(
                Material.TNT,
                "清除目前建築任務",
                NamedTextColor.RED,
                List.of("放棄並移除目前保留的建築進度", "需使用 Shift + 左鍵 確認")
        ));

        inventory.setItem(SLOT_COOP_SUMMON, buildButton(
                Material.BELL,
                "呼叫協作隨從一同建築",
                NamedTextColor.GREEN,
                List.of(
                        "召喚額外隨從並讓所有閒置隨從加入同一個建築",
                        "普通玩家預設上限依 config.yml 設定（管理員無限制）"
                )
        ));

        inventory.setItem(SLOT_BACK, buildButton(
                Material.ARROW,
                "返回控制面板",
                NamedTextColor.GRAY,
                List.of(bot != null ? "回到聰明的村名主控制面板" : "關閉面板")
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

    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public @Nullable BotInstance getBot() {
        return bot;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public static void open(Player player, BotInstance bot) {
        open(player, bot, null);
    }

    public static void open(Player player, @Nullable BotInstance bot, @Nullable BotManager botManager) {
        UUID owner = (bot != null) ? bot.getOwnerUuid() : player.getUniqueId();
        player.openInventory(new BuildManagerGui(owner, bot, botManager).getInventory());
    }
}
