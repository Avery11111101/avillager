package com.avery.avillager.gui;

import com.avery.avillager.core.BotInstance;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

/**
 * 隨從專屬 27 格虛擬背包 GUI。
 */
public class BotInventoryGui implements InventoryHolder {

    private final BotInstance bot;
    private final Inventory inventory;

    public BotInventoryGui(BotInstance bot, int size) {
        this.bot = bot;
        this.inventory = Bukkit.createInventory(this, size, Component.text("聰明的村名 - 隨從背包"));
        this.inventory.setContents(bot.getInventoryContents());
    }

    public BotInstance getBot() {
        return bot;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public static void open(Player player, BotInstance bot, int size) {
        player.openInventory(new BotInventoryGui(bot, size).getInventory());
    }
}
