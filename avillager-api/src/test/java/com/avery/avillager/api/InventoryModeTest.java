package com.avery.avillager.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InventoryModeTest {

    @Test
    void parsesAndCyclesModes() {
        assertEquals(InventoryMode.SHARED, InventoryMode.fromString("shared"));
        assertEquals(InventoryMode.SHARED, InventoryMode.fromString(null));
        assertEquals(InventoryMode.INDEPENDENT, InventoryMode.fromString("independent"));
        assertEquals(InventoryMode.PLAYER, InventoryMode.fromString("player"));
        assertEquals(InventoryMode.PLAYER, InventoryMode.SHARED.next());
        assertEquals(InventoryMode.INDEPENDENT, InventoryMode.PLAYER.next());
        assertEquals(InventoryMode.SHARED, InventoryMode.INDEPENDENT.next());
    }
}
