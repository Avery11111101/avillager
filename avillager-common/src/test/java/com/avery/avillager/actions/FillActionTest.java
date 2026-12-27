package com.avery.avillager.actions;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FillActionTest {

    @Test
    void isDoubleTallPlantRecognizesTwoBlockPlants() {
        assertTrue(FillAction.isDoubleTallPlant(Material.TALL_GRASS));
        assertTrue(FillAction.isDoubleTallPlant(Material.LARGE_FERN));
        assertTrue(FillAction.isDoubleTallPlant(Material.SUNFLOWER));
        assertTrue(FillAction.isDoubleTallPlant(Material.LILAC));
        assertTrue(FillAction.isDoubleTallPlant(Material.ROSE_BUSH));
        assertTrue(FillAction.isDoubleTallPlant(Material.PEONY));
        assertTrue(FillAction.isDoubleTallPlant(Material.TALL_SEAGRASS));

        assertFalse(FillAction.isDoubleTallPlant(Material.SHORT_GRASS));
        assertFalse(FillAction.isDoubleTallPlant(Material.FERN));
        assertFalse(FillAction.isDoubleTallPlant(Material.GRASS_BLOCK));
        assertFalse(FillAction.isDoubleTallPlant(Material.STONE));
    }

    @Test
    void isEquivalentForVerifyAcceptsGrassAndFoliageFallbacks() {
        assertTrue(FillAction.isEquivalentForVerify(Material.AIR, Material.AIR));
        assertFalse(FillAction.isEquivalentForVerify(Material.STONE, Material.AIR));

        assertTrue(FillAction.isEquivalentForVerify(Material.OAK_PLANKS, Material.OAK_PLANKS));
        assertTrue(FillAction.isEquivalentForVerify(Material.SHORT_GRASS, Material.TALL_GRASS));
        assertTrue(FillAction.isEquivalentForVerify(Material.FERN, Material.LARGE_FERN));
        assertTrue(FillAction.isEquivalentForVerify(Material.DIRT, Material.GRASS_BLOCK));
        assertTrue(FillAction.isEquivalentForVerify(Material.DIRT, Material.DIRT_PATH));

        assertFalse(FillAction.isEquivalentForVerify(Material.AIR, Material.TALL_GRASS));
        assertFalse(FillAction.isEquivalentForVerify(Material.STONE, Material.GRASS_BLOCK));
        assertFalse(FillAction.isEquivalentForVerify(Material.COBBLESTONE, Material.OAK_PLANKS));
    }
}
