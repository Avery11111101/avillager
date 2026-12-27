package com.avery.avillager.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InventoryHelperMaterialTest {

    @Test
    void mapsWallTorchesAndWiresToInventoryItemNames() {
        assertEquals("TORCH", InventoryHelper.toInventoryMaterialName("WALL_TORCH"));
        assertEquals("SOUL_TORCH", InventoryHelper.toInventoryMaterialName("SOUL_WALL_TORCH"));
        assertEquals("REDSTONE_TORCH", InventoryHelper.toInventoryMaterialName("REDSTONE_WALL_TORCH"));
        assertEquals("REDSTONE", InventoryHelper.toInventoryMaterialName("REDSTONE_WIRE"));
        assertEquals("STRING", InventoryHelper.toInventoryMaterialName("TRIPWIRE"));
    }

    @Test
    void mapsWallSignsAndBannersToInventoryItemNames() {
        assertEquals("OAK_SIGN", InventoryHelper.toInventoryMaterialName("OAK_WALL_SIGN"));
        assertEquals("SPRUCE_SIGN", InventoryHelper.toInventoryMaterialName("SPRUCE_WALL_SIGN"));
        assertEquals("OAK_HANGING_SIGN", InventoryHelper.toInventoryMaterialName("OAK_WALL_HANGING_SIGN"));
        assertEquals("WHITE_BANNER", InventoryHelper.toInventoryMaterialName("WHITE_WALL_BANNER"));
    }

    @Test
    void keepsNormalItemNamesUnchanged() {
        assertEquals("TORCH", InventoryHelper.toInventoryMaterialName("TORCH"));
        assertEquals("OAK_SIGN", InventoryHelper.toInventoryMaterialName("OAK_SIGN"));
        assertEquals("STONE", InventoryHelper.toInventoryMaterialName("STONE"));
    }
}
