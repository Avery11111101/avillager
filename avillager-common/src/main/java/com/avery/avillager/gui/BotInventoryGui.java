package com.avery.avillager.gui;

import com.avery.avillager.api.InventoryMode;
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
 * 隨從虛擬背包 GUI（支援共用背包池與獨立背包＋共用物資空間）。
 * 底部保留 1 排導覽列：左下角切換上一個背包、右下角切換下一個背包。
 * 若為 {@link InventoryMode#PLAYER} 模式，則直接提示使用玩家自己的本體背包。
 */
public class BotInventoryGui implements InventoryHolder {

    private static final int NAV_BAR_SIZE = 9;
    private static final int MAX_CHEST_SIZE = 54;

    private final BotInstance bot;
    private final boolean shared;
    private final InventoryMode openedMode;
    private final int storageSize;
    private final int prevSlot;
    private final int infoSlot;
    private final int nextSlot;
    private final Inventory inventory;
    private boolean invalidated = false;

    public BotInventoryGui(BotInstance bot, int size, boolean shared, ItemStack[] contents) {
        this(bot, size, shared, InventoryMode.INDEPENDENT, contents, 0, 1);
    }

    public BotInventoryGui(
            BotInstance bot,
            int size,
            boolean shared,
            InventoryMode openedMode,
            ItemStack[] contents
    ) {
        this(bot, size, shared, openedMode, contents, 0, 1);
    }

    public BotInventoryGui(
            BotInstance bot,
            int size,
            boolean shared,
            InventoryMode openedMode,
            ItemStack[] contents,
            int pageIndex,
            int totalPages
    ) {
        this.bot = bot;
        this.shared = shared;
        this.openedMode = (openedMode != null) ? openedMode : InventoryMode.INDEPENDENT;
        int normalizedStorage = Math.max(9, Math.min(size, MAX_CHEST_SIZE - NAV_BAR_SIZE));
        normalizedStorage = ((normalizedStorage + 8) / 9) * 9;
        this.storageSize = normalizedStorage;
        int totalSize = Math.min(MAX_CHEST_SIZE, normalizedStorage + NAV_BAR_SIZE);
        this.prevSlot = normalizedStorage;
        this.infoSlot = normalizedStorage + 4;
        this.nextSlot = normalizedStorage + 8;

        String title;
        if (shared) {
            title = (this.openedMode == InventoryMode.INDEPENDENT)
                    ? "聰明的村名 - 共用物資空間"
                    : "聰明的村名 - 共用背包";
        } else {
            title = "聰明的村名 - " + bot.getShortLabel() + " 獨立背包";
        }
        this.inventory = Bukkit.createInventory(this, totalSize, Component.text(title));

        if (contents != null) {
            int limit = Math.min(contents.length, normalizedStorage);
            for (int i = 0; i < limit; i++) {
                this.inventory.setItem(i, contents[i]);
            }
        }
        renderNavBar(pageIndex, Math.max(1, totalPages));
    }

    /**
     * 供單元測試使用，無需依賴 Bukkit 伺服器建立實際 Inventory。
     */
    BotInventoryGui(BotInstance bot, boolean shared, InventoryMode openedMode, Inventory inventory) {
        this.bot = bot;
        this.shared = shared;
        this.openedMode = (openedMode != null) ? openedMode : InventoryMode.INDEPENDENT;
        this.storageSize = 27;
        this.prevSlot = 27;
        this.infoSlot = 31;
        this.nextSlot = 35;
        this.inventory = inventory;
    }

    private void renderNavBar(int pageIndex, int totalPages) {
        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = storageSize; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        boolean canSwitch = totalPages > 1;
        ItemStack prevBtn = createItem(
                canSwitch ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
                Component.text(canSwitch ? "◀ 上一個背包" : "上一個背包（無其他背包）",
                        canSwitch ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY),
                canSwitch
                        ? List.of(Component.text("點擊切換至上一個隨從或共用空間", NamedTextColor.GRAY))
                        : List.of(Component.text("目前僅有此背包可檢視", NamedTextColor.DARK_GRAY))
        );
        inventory.setItem(prevSlot, prevBtn);

        String pageLabel = (pageIndex + 1) + " / " + totalPages;
        String currentName = shared
                ? ((openedMode == InventoryMode.INDEPENDENT) ? "共用物資空間" : "共用背包池")
                : bot.getShortLabel() + " 獨立背包";
        List<Component> infoLore = (openedMode == InventoryMode.INDEPENDENT)
                ? List.of(
                        Component.text("頁次：" + pageLabel, NamedTextColor.AQUA),
                        Component.text("獨立模式：隨從可互拿物資與工具", NamedTextColor.GRAY),
                        Component.text("並優先取用「共用物資空間」", NamedTextColor.GRAY)
                )
                : List.of(
                        Component.text("頁次：" + pageLabel, NamedTextColor.AQUA),
                        Component.text("全部隨從共用此背包池", NamedTextColor.GRAY)
                );
        inventory.setItem(infoSlot, createItem(
                shared ? Material.ENDER_CHEST : Material.CHEST,
                Component.text(currentName, NamedTextColor.GOLD),
                infoLore
        ));

        ItemStack nextBtn = createItem(
                canSwitch ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
                Component.text(canSwitch ? "下一個背包 ▶" : "下一個背包（無其他背包）",
                        canSwitch ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY),
                canSwitch
                        ? List.of(Component.text("點擊切換至下一個隨從或共用空間", NamedTextColor.GRAY))
                        : List.of(Component.text("目前僅有此背包可檢視", NamedTextColor.DARK_GRAY))
        );
        inventory.setItem(nextSlot, nextBtn);
    }

    private static ItemStack createItem(Material material, Component name) {
        return createItem(material, name, List.of());
    }

    private static ItemStack createItem(Material material, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(name);
            if (lore != null && !lore.isEmpty()) {
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public BotInstance getBot() { return bot; }
    public boolean isShared() { return shared; }
    public InventoryMode getOpenedMode() { return openedMode; }
    public int getStorageSize() { return storageSize; }
    public int getPrevSlot() { return prevSlot; }
    public int getInfoSlot() { return infoSlot; }
    public int getNextSlot() { return nextSlot; }
    public boolean isInvalidated() { return invalidated; }
    public void invalidate() { this.invalidated = true; }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public static void open(Player player, BotInstance bot, int size) {
        open(player, bot, null, size);
    }

    public static void open(Player player, BotInstance bot, BotManager botManager, int size) {
        if (botManager != null) {
            InventoryMode mode = botManager.getEffectiveInventoryMode(bot.getOwnerUuid());
            if (mode == InventoryMode.PLAYER) {
                player.closeInventory();
                player.sendMessage(Component.text(
                        "目前背包模式為「與玩家共用背包」，隨從會直接使用你的本體背包！",
                        NamedTextColor.AQUA
                ));
                return;
            }
            if (mode == InventoryMode.SHARED) {
                player.openInventory(new BotInventoryGui(
                        bot, size, true, mode, botManager.getSharedInventory(bot.getOwnerUuid()), 0, 1
                ).getInventory());
                return;
            }
            // INDEPENDENT 模式：頁面順序為 [共用物資空間, 隨從 #1, 隨從 #2, ...]
            List<BotInstance> bots = botManager.getBotsByOwner(bot.getOwnerUuid());
            int totalPages = 1 + bots.size();
            int pageIndex = 1 + findBotIndex(bots, bot);
            player.openInventory(new BotInventoryGui(
                    bot, size, false, mode, bot.getInventoryContents(), pageIndex, totalPages
            ).getInventory());
            return;
        }
        player.openInventory(new BotInventoryGui(bot, size, false, InventoryMode.INDEPENDENT, bot.getInventoryContents()).getInventory());
    }

    public static void openSharedPool(Player player, BotInstance anchorBot, BotManager botManager, int size) {
        if (anchorBot == null || botManager == null) {
            return;
        }
        InventoryMode mode = botManager.getEffectiveInventoryMode(anchorBot.getOwnerUuid());
        if (mode == InventoryMode.PLAYER) {
            player.closeInventory();
            player.sendMessage(Component.text(
                    "目前背包模式為「與玩家共用背包」，隨從會直接使用你的本體背包！",
                    NamedTextColor.AQUA
            ));
            return;
        }
        int totalPages = (mode == InventoryMode.INDEPENDENT)
                ? 1 + botManager.getBotsByOwner(anchorBot.getOwnerUuid()).size()
                : 1;
        player.openInventory(new BotInventoryGui(
                anchorBot, size, true, mode, botManager.getSharedInventory(anchorBot.getOwnerUuid()), 0, totalPages
        ).getInventory());
    }

    /**
     * 切換至上一個（{@code delta = -1}）或下一個（{@code delta = +1}）背包頁面。
     */
    public static void switchPage(Player player, BotInventoryGui current, BotManager botManager, int delta) {
        if (current == null || botManager == null) {
            return;
        }
        BotInstance anchor = current.getBot();
        InventoryMode mode = current.getOpenedMode();
        if (mode != InventoryMode.INDEPENDENT) {
            return;
        }
        List<BotInstance> bots = botManager.getBotsByOwner(anchor.getOwnerUuid());
        int totalPages = 1 + bots.size();
        if (totalPages <= 1) {
            return;
        }
        int currentIndex = current.isShared() ? 0 : (1 + findBotIndex(bots, anchor));
        int nextIndex = (currentIndex + delta % totalPages + totalPages) % totalPages;
        int size = botManager.getConfig().getInventorySize();
        if (nextIndex == 0) {
            openSharedPool(player, anchor, botManager, size);
        } else {
            BotInstance nextBot = bots.get(nextIndex - 1);
            open(player, nextBot, botManager, size);
        }
    }

    private static int findBotIndex(List<BotInstance> bots, BotInstance target) {
        for (int i = 0; i < bots.size(); i++) {
            if (bots.get(i).getBotId().equals(target.getBotId())) {
                return i;
            }
        }
        return 0;
    }
}
