package com.avery.avillager.gui;

import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.MineJob;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 藍圖管理子頁面：選區設定與協作挖掘面板。
 */
public class SelectionManagerGui implements InventoryHolder {

    public static final int SLOT_STATUS = 4;
    public static final int SLOT_POS1 = 10;
    public static final int SLOT_POS2 = 12;
    public static final int SLOT_MINE_START = 14;
    public static final int SLOT_MINE_PAUSE = 16;
    public static final int SLOT_COOP_DISPATCH = 20;
    public static final int SLOT_CLEAR = 22;
    public static final int SLOT_BACK = 26;

    private final UUID ownerUuid;
    private final @Nullable BotInstance bot;
    private final BotManager botManager;
    private final Inventory inventory;

    public SelectionManagerGui(UUID ownerUuid, @Nullable BotInstance bot, BotManager botManager) {
        this.ownerUuid = ownerUuid;
        this.bot = bot;
        this.botManager = botManager;
        this.inventory = Bukkit.createInventory(this, 27, Component.text("聰明的村名 - 選區與協作挖掘"));
        populateItems();
    }

    private void populateItems() {
        ItemStack filler = buildButton(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        Location pos1 = botManager.getSelectionPos1(ownerUuid);
        Location pos2 = botManager.getSelectionPos2(ownerUuid);
        BlockRegion region = botManager.getSelectionRegion(ownerUuid);
        MineJob mineJob = botManager.getMineJob(ownerUuid);

        inventory.setItem(SLOT_STATUS, buildButton(
                Material.SPYGLASS,
                region == null ? "尚未設定完整選區" : "目前選區：" + region.formatSummary(),
                region == null ? NamedTextColor.GRAY : NamedTextColor.AQUA,
                List.of(
                        formatCoordLine("Pos1", pos1),
                        formatCoordLine("Pos2", pos2),
                        mineJob == null
                                ? "挖掘任務：尚未開始"
                                : "挖掘進度：" + mineJob.formatProgress() + "｜協作：" + mineJob.getActiveWorkerCount() + " 隻"
                )
        ));

        inventory.setItem(SLOT_POS1, buildButton(
                Material.WOODEN_AXE,
                "設定選區 Pos1",
                NamedTextColor.AQUA,
                List.of(formatCoordLine("目前", pos1), "將你目前腳下位置設為 Pos1")
        ));

        inventory.setItem(SLOT_POS2, buildButton(
                Material.IRON_AXE,
                "設定選區 Pos2",
                NamedTextColor.AQUA,
                List.of(formatCoordLine("目前", pos2), "將你目前腳下位置設為 Pos2")
        ));

        inventory.setItem(SLOT_MINE_START, buildButton(
                Material.IRON_PICKAXE,
                "開始 / 繼續挖掘選區",
                NamedTextColor.GREEN,
                List.of(
                        region == null ? "請先設定 Pos1 與 Pos2" : "點擊開始逐格由上往下挖掘",
                        "若尚未召喚隨從，點擊會自動召喚 1 隻"
                )
        ));

        inventory.setItem(SLOT_MINE_PAUSE, buildButton(
                Material.YELLOW_CONCRETE,
                "暫停協作挖掘",
                NamedTextColor.YELLOW,
                List.of("停止所有參與此選區挖掘的隨從", "選區座標與進度會保留")
        ));

        inventory.setItem(SLOT_COOP_DISPATCH, buildButton(
                Material.BELL,
                "協作大量派出（挖掘）",
                NamedTextColor.GOLD,
                List.of(
                        "針對此挖掘選區一次派出多隻隨從",
                        "支援 +1 / +3 / +5 / +10 與全部加入"
                )
        ));

        inventory.setItem(SLOT_CLEAR, buildButton(
                Material.TNT,
                "清除選區與挖掘任務",
                NamedTextColor.RED,
                List.of("移除 Pos1 / Pos2 與目前挖掘進度", "需使用 Shift + 左鍵 確認")
        ));

        inventory.setItem(SLOT_BACK, buildButton(
                Material.ARROW,
                "返回藍圖管理面板",
                NamedTextColor.GRAY,
                List.of("回到聰明的村名建築與藍圖管理")
        ));
    }

    private static String formatCoordLine(String prefix, Location loc) {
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
            List<Component> lore = new ArrayList<>();
            for (String line : loreLines) {
                lore.add(Component.text(line, NamedTextColor.GRAY));
            }
            meta.lore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public UUID getOwnerUuid() { return ownerUuid; }
    public @Nullable BotInstance getBot() { return bot; }

    @Override
    public @NotNull Inventory getInventory() { return inventory; }

    public static void open(Player player, @Nullable BotInstance bot, BotManager botManager) {
        UUID owner = (bot != null) ? bot.getOwnerUuid() : player.getUniqueId();
        player.openInventory(new SelectionManagerGui(owner, bot, botManager).getInventory());
    }
}
