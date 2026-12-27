package com.avery.avillager.gui;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.core.BotInstance;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotInventoryGuiTest {

    private static Inventory dummyInventory() {
        return (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(),
                new Class<?>[]{Inventory.class},
                (proxy, method, args) -> null
        );
    }

    @Test
    void recordsOpenedModeAndDefaultsToIndependentWhenNull() {
        BotInstance bot = new BotInstance(UUID.randomUUID(), UUID.randomUUID(), null, BotMode.SURVIVAL, 27);
        Inventory inv = dummyInventory();

        BotInventoryGui sharedGui = new BotInventoryGui(bot, true, InventoryMode.SHARED, inv);
        assertTrue(sharedGui.isShared());
        assertEquals(InventoryMode.SHARED, sharedGui.getOpenedMode());

        BotInventoryGui defaultGui = new BotInventoryGui(bot, false, null, inv);
        assertFalse(defaultGui.isShared());
        assertEquals(InventoryMode.INDEPENDENT, defaultGui.getOpenedMode());
    }

    @Test
    void invalidateMarksGuiAsInvalidated() {
        BotInstance bot = new BotInstance(UUID.randomUUID(), UUID.randomUUID(), null, BotMode.SURVIVAL, 54);
        BotInventoryGui gui = new BotInventoryGui(bot, true, InventoryMode.SHARED, dummyInventory());

        assertFalse(gui.isInvalidated());
        gui.invalidate();
        assertTrue(gui.isInvalidated());
    }

    @Test
    void navBarSlotsSitBelowStorageArea() {
        BotInstance bot = new BotInstance(UUID.randomUUID(), UUID.randomUUID(), null, BotMode.SURVIVAL, 27);
        BotInventoryGui gui = new BotInventoryGui(bot, false, InventoryMode.INDEPENDENT, dummyInventory());

        assertEquals(27, gui.getStorageSize());
        assertEquals(27, gui.getPrevSlot());
        assertEquals(31, gui.getInfoSlot());
        assertEquals(35, gui.getNextSlot());
    }
}
