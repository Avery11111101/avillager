package com.avery.avillager.actions;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * 護衛戰鬥武器選擇器：
 * 1. 識別背包內的近戰武器（劍、斧、三叉戟、重錘）
 * 2. 依基礎傷害與附魔加成（鋒利、不死剋星、節肢剋星、火焰附加、擊退）計算實際傷害與評分
 * 3. 保護低耐久武器（共用 ToolSelector 耐久保護邏輯）
 */
public final class WeaponSelector {

    private static final Set<EntityType> UNDEAD_TYPES = EnumSet.of(
            EntityType.ZOMBIE,
            EntityType.ZOMBIE_VILLAGER,
            EntityType.HUSK,
            EntityType.DROWNED,
            EntityType.ZOMBIFIED_PIGLIN,
            EntityType.SKELETON,
            EntityType.STRAY,
            EntityType.WITHER_SKELETON,
            EntityType.BOGGED,
            EntityType.WITHER,
            EntityType.PHANTOM,
            EntityType.ZOGLIN,
            EntityType.SKELETON_HORSE,
            EntityType.ZOMBIE_HORSE
    );

    private static final Set<EntityType> ARTHROPOD_TYPES = EnumSet.of(
            EntityType.SPIDER,
            EntityType.CAVE_SPIDER,
            EntityType.SILVERFISH,
            EntityType.ENDERMITE,
            EntityType.BEE
    );

    public enum WeaponCategory {
        SWORD,
        AXE,
        TRIDENT,
        MACE,
        NONE
    }

    public record SelectedWeapon(
            int slot,
            ItemStack item,
            double damage,
            int fireAspectLevel,
            int knockbackLevel,
            boolean skippedLowDurability
    ) {
        public boolean hasWeapon() {
            return slot >= 0 && item != null && !item.getType().isAir();
        }
    }

    private WeaponSelector() {
    }

    public static SelectedWeapon selectBestWeapon(
            ItemStack[] inventory,
            LivingEntity target,
            int minDurabilityReserve,
            boolean ignoreDurabilityReserve
    ) {
        return selectBestWeapon(inventory, target, minDurabilityReserve, ignoreDurabilityReserve, null);
    }

    public static SelectedWeapon selectBestWeapon(
            ItemStack[] inventory,
            LivingEntity target,
            int minDurabilityReserve,
            boolean ignoreDurabilityReserve,
            IntPredicate isSlotLocked
    ) {
        if (inventory == null) {
            return new SelectedWeapon(-1, null, 0.0, 0, 0, false);
        }

        boolean isUndead = target != null && isUndead(target.getType());
        boolean isArthropod = target != null && isArthropod(target.getType());

        int bestSlot = -1;
        ItemStack bestItem = null;
        double bestDamage = -1.0;
        double bestScore = -1.0;
        int bestFireAspect = 0;
        int bestKnockback = 0;
        boolean skippedLowDurability = false;

        for (int i = 0; i < inventory.length; i++) {
            if (isSlotLocked != null && isSlotLocked.test(i)) {
                continue;
            }
            ItemStack candidate = inventory[i];
            if (candidate == null || candidate.getType().isAir()) {
                continue;
            }

            Material mat = candidate.getType();
            WeaponCategory category = getWeaponCategory(mat);
            if (category == WeaponCategory.NONE) {
                continue;
            }

            if (!ignoreDurabilityReserve) {
                int remaining = ToolSelector.getRemainingDurability(candidate);
                if (remaining >= 0 && !ToolSelector.hasEnoughDurability(remaining, minDurabilityReserve)) {
                    skippedLowDurability = true;
                    continue;
                }
            }

            double baseDamage = getBaseDamage(mat);
            int sharpness = safeGetEnchantmentLevel(candidate, Enchantment.SHARPNESS);
            int smite = safeGetEnchantmentLevel(candidate, Enchantment.SMITE);
            int bane = safeGetEnchantmentLevel(candidate, Enchantment.BANE_OF_ARTHROPODS);
            int fireAspect = safeGetEnchantmentLevel(candidate, Enchantment.FIRE_ASPECT);
            int knockback = safeGetEnchantmentLevel(candidate, Enchantment.KNOCKBACK);

            double totalDamage = calculateTotalDamage(baseDamage, sharpness, smite, bane, isUndead, isArthropod);
            double score = computeWeaponScore(totalDamage, fireAspect, knockback, category);

            if (score > bestScore) {
                bestScore = score;
                bestDamage = totalDamage;
                bestSlot = i;
                bestItem = candidate;
                bestFireAspect = fireAspect;
                bestKnockback = knockback;
            }
        }

        if (bestSlot == -1) {
            return new SelectedWeapon(-1, null, 0.0, 0, 0, skippedLowDurability);
        }
        return new SelectedWeapon(bestSlot, bestItem, bestDamage, bestFireAspect, bestKnockback, skippedLowDurability);
    }

    public static WeaponCategory getWeaponCategory(Material material) {
        if (material == null) {
            return WeaponCategory.NONE;
        }
        String name = material.name().toUpperCase(Locale.ROOT);
        if (name.endsWith("_SWORD")) return WeaponCategory.SWORD;
        if (name.endsWith("_AXE")) return WeaponCategory.AXE;
        if (name.equals("TRIDENT")) return WeaponCategory.TRIDENT;
        if (name.equals("MACE")) return WeaponCategory.MACE;
        return WeaponCategory.NONE;
    }

    public static double getBaseDamage(Material material) {
        if (material == null) {
            return 0.0;
        }
        String name = material.name().toUpperCase(Locale.ROOT);
        if (name.equals("TRIDENT")) return 9.0;
        if (name.equals("MACE")) return 6.0;

        if (name.endsWith("_SWORD")) {
            if (name.startsWith("NETHERITE_")) return 8.0;
            if (name.startsWith("DIAMOND_")) return 7.0;
            if (name.startsWith("IRON_")) return 6.0;
            if (name.startsWith("COPPER_")) return 5.0;
            if (name.startsWith("STONE_")) return 5.0;
            if (name.startsWith("GOLDEN_")) return 4.0;
            if (name.startsWith("WOODEN_")) return 4.0;
            return 4.0;
        }
        if (name.endsWith("_AXE")) {
            if (name.startsWith("NETHERITE_")) return 10.0;
            if (name.startsWith("DIAMOND_")) return 9.0;
            if (name.startsWith("IRON_")) return 9.0;
            if (name.startsWith("COPPER_")) return 8.0;
            if (name.startsWith("STONE_")) return 9.0;
            if (name.startsWith("GOLDEN_")) return 7.0;
            if (name.startsWith("WOODEN_")) return 7.0;
            return 7.0;
        }
        return 0.0;
    }

    public static double calculateTotalDamage(
            double baseDamage,
            int sharpnessLevel,
            int smiteLevel,
            int baneLevel,
            boolean isUndead,
            boolean isArthropod
    ) {
        double damage = Math.max(0.0, baseDamage);
        if (sharpnessLevel > 0) {
            damage += 0.5 * sharpnessLevel + 0.5;
        }
        if (isUndead && smiteLevel > 0) {
            damage += 2.5 * smiteLevel;
        }
        if (isArthropod && baneLevel > 0) {
            damage += 2.5 * baneLevel;
        }
        return damage;
    }

    public static double computeWeaponScore(
            double totalDamage,
            int fireAspectLevel,
            int knockbackLevel,
            WeaponCategory category
    ) {
        // 傷害為主，附魔效果為加分；同傷害時略微偏好劍類
        double categoryTieBreak = switch (category) {
            case SWORD -> 0.3;
            case TRIDENT -> 0.2;
            case MACE -> 0.15;
            case AXE -> 0.1;
            case NONE -> 0.0;
        };
        return totalDamage + Math.max(0, fireAspectLevel) * 0.5 + Math.max(0, knockbackLevel) * 0.15 + categoryTieBreak;
    }

    public static boolean isUndead(EntityType type) {
        return type != null && UNDEAD_TYPES.contains(type);
    }

    public static boolean isArthropod(EntityType type) {
        return type != null && ARTHROPOD_TYPES.contains(type);
    }

    private static int safeGetEnchantmentLevel(ItemStack item, Enchantment enchantment) {
        if (item == null || enchantment == null) {
            return 0;
        }
        return item.getEnchantmentLevel(enchantment);
    }
}
