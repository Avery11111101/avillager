package com.avery.avillager.actions;

import com.avery.avillager.actions.ToolSelector.ToolCategory;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolSelectorTest {

    @Test
    void mapsPreferredToolCategoriesAndMaterialTiers() {
        assertEquals(ToolCategory.PICKAXE, ToolSelector.getPreferredToolCategory(Material.STONE));
        assertEquals(ToolCategory.PICKAXE, ToolSelector.getPreferredToolCategory(Material.IRON_ORE));
        assertEquals(ToolCategory.AXE, ToolSelector.getPreferredToolCategory(Material.OAK_LOG));
        assertEquals(ToolCategory.SHOVEL, ToolSelector.getPreferredToolCategory(Material.DIRT));
        assertEquals(ToolCategory.SHEARS, ToolSelector.getPreferredToolCategory(Material.WHITE_WOOL));
        assertEquals(ToolCategory.HOE, ToolSelector.getPreferredToolCategory(Material.OAK_LEAVES));

        assertTrue(ToolSelector.getMaterialTierScore(Material.NETHERITE_PICKAXE)
                > ToolSelector.getMaterialTierScore(Material.DIAMOND_PICKAXE));
        assertTrue(ToolSelector.getMaterialTierScore(Material.DIAMOND_PICKAXE)
                > ToolSelector.getMaterialTierScore(Material.IRON_PICKAXE));
        assertTrue(ToolSelector.getMaterialTierScore(Material.IRON_PICKAXE)
                > ToolSelector.getMaterialTierScore(Material.WOODEN_PICKAXE));
    }

    @Test
    void protectsLastDurabilityPointAndRespectsUnbreaking() {
        assertFalse(ToolSelector.hasEnoughDurability(1, 1));
        assertTrue(ToolSelector.hasEnoughDurability(2, 1));
        assertTrue(ToolSelector.hasEnoughDurability(1, 0));

        assertTrue(ToolSelector.shouldConsumeDurability(0, 0.99));
        assertTrue(ToolSelector.shouldConsumeDurability(3, 0.24));
        assertFalse(ToolSelector.shouldConsumeDurability(3, 0.30));
    }

    @Test
    void scoresSuitableToolsAndEfficiencyAboveWrongTools() {
        double diamondPickScore = ToolSelector.computeToolScore(true, 8, 2, 8.0f);
        double woodPickScore = ToolSelector.computeToolScore(true, 2, 0, 2.0f);
        double wrongAxeScore = ToolSelector.computeToolScore(false, 9, 5, 1.0f);

        assertTrue(diamondPickScore > woodPickScore);
        assertTrue(woodPickScore > wrongAxeScore);
    }

    @Test
    void calculatesRealisticBreakTicks() {
        assertEquals(-1, ToolSelector.calculateBreakTicks(-1.0f, 1.0f, false, 0, 1.0));
        assertEquals(1, ToolSelector.calculateBreakTicks(0.0f, 1.0f, false, 0, 1.0));

        int bareHandStone = ToolSelector.calculateBreakTicks(1.5f, 1.0f, false, 0, 1.0);
        int ironPickStone = ToolSelector.calculateBreakTicks(1.5f, 6.0f, true, 0, 1.0);
        int effPickStone = ToolSelector.calculateBreakTicks(1.5f, 6.0f, true, 4, 1.0);

        assertTrue(bareHandStone > ironPickStone);
        assertTrue(ironPickStone > effPickStone);
    }
}
