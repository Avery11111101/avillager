package com.avery.avillager.gui;

import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

/**
 * 隨從虛擬背包 GUI（支援共用背包池與獨立背包）。
 * 若為 {@link InventoryMode#PLAYER} 模式，則直接提示並開啟/操作玩家自己的背包。
 */
public class BotInventoryGui implements InventoryHolder {

    private final BotInstance bot;
    private final boolean shared;
    private final Inventory inventory;

    public BotInventoryGui(BotInstance bot, int size, boolean shared, org.bukkit.inventory.ItemStack[] contents) {
        this.bot = bot;
        this.shared = shared;
        String title = shared
                ? "聰明的村名 - 共用背包"
                : "聰明的村名 - " + bot.getShortLabel() + " 獨立背包";
        this.inventory = Bukkit.createInventory(this, size, Component.text(title));
        this.inventory.setContents(contents);
    }

    public BotInstance getBot() {
        return bot;
    }

    public boolean isShared() {
        return shared;
    }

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
            boolean isShared = (mode == InventoryMode.SHARED);
            player.openInventory(new BotInventoryGui(bot, size, isShared, botManager.getEffectiveInventory(bot)).getInventory());
            return;
        }
        player.openInventory(new BotInventoryGui(bot, size, false, bot.getInventoryContents()).getInventory());
    }
}
