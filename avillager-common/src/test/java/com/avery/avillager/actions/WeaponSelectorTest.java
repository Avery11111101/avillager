package com.avery.avillager.actions;

import com.avery.avillager.actions.WeaponSelector.WeaponCategory;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeaponSelectorTest {

    @Test
    void mapsWeaponCategoriesAndBaseDamage() {
        assertEquals(WeaponCategory.SWORD, WeaponSelector.getWeaponCategory(Material.DIAMOND_SWORD));
        assertEquals(WeaponCategory.AXE, WeaponSelector.getWeaponCategory(Material.IRON_AXE));
        assertEquals(WeaponCategory.TRIDENT, WeaponSelector.getWeaponCategory(Material.TRIDENT));
        assertEquals(WeaponCategory.MACE, WeaponSelector.getWeaponCategory(Material.MACE));
        assertEquals(WeaponCategory.NONE, WeaponSelector.getWeaponCategory(Material.IRON_PICKAXE));
        assertEquals(WeaponCategory.NONE, WeaponSelector.getWeaponCategory(Material.DIRT));

        assertEquals(8.0, WeaponSelector.getBaseDamage(Material.NETHERITE_SWORD));
        assertEquals(7.0, WeaponSelector.getBaseDamage(Material.DIAMOND_SWORD));
        assertEquals(6.0, WeaponSelector.getBaseDamage(Material.IRON_SWORD));
        assertEquals(9.0, WeaponSelector.getBaseDamage(Material.IRON_AXE));
        assertEquals(10.0, WeaponSelector.getBaseDamage(Material.NETHERITE_AXE));
        assertEquals(9.0, WeaponSelector.getBaseDamage(Material.TRIDENT));
        assertEquals(6.0, WeaponSelector.getBaseDamage(Material.MACE));
    }

    @Test
    void calculatesEnchantmentDamageBonuses() {
        // Sharpness V: +0.5*5 + 0.5 = +3.0
        assertEquals(10.0, WeaponSelector.calculateTotalDamage(7.0, 5, 0, 0, false, false));
        // Smite IV vs Zombie: +2.5*4 = +10.0
        assertEquals(16.0, WeaponSelector.calculateTotalDamage(6.0, 0, 4, 0, true, false));
        // Smite IV vs Spider: +0.0
        assertEquals(6.0, WeaponSelector.calculateTotalDamage(6.0, 0, 4, 0, false, true));
        // Bane of Arthropods II vs Spider: +2.5*2 = +5.0
        assertEquals(11.0, WeaponSelector.calculateTotalDamage(6.0, 0, 0, 2, false, true));
    }

    @Test
    void scoresHigherDamageAndEnchantmentsAboveWeakerWeapons() {
        double diamondSword = WeaponSelector.computeWeaponScore(7.0, 0, 0, WeaponCategory.SWORD);
        double sharpIronSword = WeaponSelector.computeWeaponScore(8.0, 0, 0, WeaponCategory.SWORD);
        double ironAxe = WeaponSelector.computeWeaponScore(9.0, 0, 0, WeaponCategory.AXE);
        double fireDiamondSword = WeaponSelector.computeWeaponScore(7.0, 2, 0, WeaponCategory.SWORD);

        assertTrue(sharpIronSword > diamondSword);
        assertTrue(ironAxe > sharpIronSword);
        assertTrue(fireDiamondSword > diamondSword);
    }

    @Test
    void classifiesUndeadAndArthropodTargets() {
        assertTrue(WeaponSelector.isUndead(EntityType.ZOMBIE));
        assertTrue(WeaponSelector.isUndead(EntityType.SKELETON));
        assertFalse(WeaponSelector.isUndead(EntityType.SPIDER));

        assertTrue(WeaponSelector.isArthropod(EntityType.SPIDER));
        assertTrue(WeaponSelector.isArthropod(EntityType.CAVE_SPIDER));
        assertFalse(WeaponSelector.isArthropod(EntityType.ZOMBIE));
    }
}
