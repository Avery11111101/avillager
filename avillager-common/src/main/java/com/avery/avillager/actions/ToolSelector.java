package com.avery.avillager.actions;

import com.avery.avillager.api.VersionAdapter;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Locale;
import java.util.Random;
import java.util.function.IntPredicate;

/**
 * 最佳挖掘工具選擇器：
 * 1. 檢查工具類型適配度（鎬、斧、鏟、鋤、剪刀）
 * 2. 比較材質等級與效率附魔分數
 * 3. 保護低耐久工具（預設保留最後 1 點耐久）
 * 4. 扣耐久時正確套用耐久（Unbreaking）附魔機率
 */
public final class ToolSelector {

    public enum ToolCategory {
        PICKAXE,
        AXE,
        SHOVEL,
        HOE,
        SHEARS,
        NONE
    }

    public record SelectedTool(
            int slot,
            ItemStack item,
            float destroySpeed,
            boolean skippedLowDurability
    ) {
        public boolean hasTool() {
            return slot >= 0 && item != null && !item.getType().isAir();
        }
    }

    private ToolSelector() {
    }

    public static SelectedTool selectBestTool(
            ItemStack[] inventory,
            Block block,
            VersionAdapter adapter,
            int minDurabilityReserve
    ) {
        return selectBestTool(inventory, block, adapter, minDurabilityReserve, null);
    }

    public static SelectedTool selectBestTool(
            ItemStack[] inventory,
            Block block,
            VersionAdapter adapter,
            int minDurabilityReserve,
            IntPredicate isSlotLocked
    ) {
        if (inventory == null || block == null) {
            return new SelectedTool(-1, null, 1.0f, false);
        }

        Material blockMat = block.getType();
        ToolCategory preferred = getPreferredToolCategory(blockMat);
        int bestSlot = -1;
        ItemStack bestItem = null;
        double bestScore = -1.0;
        float bestSpeed = 1.0f;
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
            ToolCategory category = getToolCategory(mat);
            if (category == ToolCategory.NONE) {
                continue;
            }

            boolean suitable = (category == preferred);
            int remaining = getRemainingDurability(candidate);
            if (remaining >= 0 && !hasEnoughDurability(remaining, minDurabilityReserve)) {
                if (suitable) {
                    skippedLowDurability = true;
                }
                continue;
            }

            float speed = adapter.getDestroySpeed(candidate, block);
            int tier = getMaterialTierScore(mat);
            int eff = candidate.getEnchantmentLevel(Enchantment.EFFICIENCY);
            double score = computeToolScore(suitable, tier, eff, speed);

            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
                bestItem = candidate;
                bestSpeed = speed;
            }
        }

        if (bestSlot == -1) {
            return new SelectedTool(-1, null, 1.0f, skippedLowDurability);
        }
        return new SelectedTool(bestSlot, bestItem, bestSpeed, skippedLowDurability);
    }

    public static boolean applyDurabilityDamage(ItemStack[] inventory, int slot, Random random) {
        if (inventory == null || slot < 0 || slot >= inventory.length) {
            return false;
        }
        ItemStack tool = inventory[slot];
        if (tool == null || tool.getType().isAir()) {
            return false;
        }
        ItemMeta meta = tool.getItemMeta();
        if (!(meta instanceof Damageable damageable)) {
            return false;
        }
        int maxDurability = tool.getType().getMaxDurability();
        if (maxDurability <= 0) {
            return false;
        }

        int unbreaking = tool.getEnchantmentLevel(Enchantment.UNBREAKING);
        if (!shouldConsumeDurability(unbreaking, random.nextDouble())) {
            return false;
        }

        int newDamage = damageable.getDamage() + 1;
        damageable.setDamage(Math.min(maxDurability, newDamage));
        tool.setItemMeta(meta);
        inventory[slot] = tool;
        return true;
    }

    public static int getRemainingDurability(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return -1;
        }
        int maxDurability = item.getType().getMaxDurability();
        if (maxDurability <= 0) {
            return -1;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof Damageable damageable) {
            return Math.max(0, maxDurability - damageable.getDamage());
        }
        return maxDurability;
    }

    public static boolean hasEnoughDurability(int remainingDurability, int minReserve) {
        return remainingDurability > Math.max(0, minReserve);
    }

    public static boolean shouldConsumeDurability(int unbreakingLevel, double randomRoll) {
        if (unbreakingLevel <= 0) {
            return true;
        }
        double consumeChance = 1.0 / (unbreakingLevel + 1.0);
        return randomRoll < consumeChance;
    }

    public static double computeToolScore(boolean suitableType, int tierScore, int efficiencyLevel, float destroySpeed) {
        double typeBonus = suitableType ? 100.0 : 0.0;
        double effBonus = Math.max(0, efficiencyLevel) * 5.0;
        return typeBonus + tierScore * 3.0 + effBonus + Math.max(0.0, destroySpeed);
    }

    public static int calculateBreakTicks(
            float hardness,
            float destroySpeed,
            boolean hasPreferredTool,
            int efficiencyLevel,
            double speedMultiplier
    ) {
        if (hardness < 0.0f) {
            return -1;
        }
        if (hardness == 0.0f) {
            return 1;
        }
        double speed = Math.max(1.0, destroySpeed);
        if (hasPreferredTool && efficiencyLevel > 0) {
            speed += (efficiencyLevel * efficiencyLevel) + 1;
        }
        double factor = hasPreferredTool ? 1.5 : 5.0;
        double seconds = (hardness * factor) / speed;
        double adjustedTicks = (seconds * 20.0) / Math.max(0.1, speedMultiplier);
        return Math.max(1, (int) Math.ceil(adjustedTicks));
    }

    public static ToolCategory getToolCategory(Material material) {
        if (material == null) {
            return ToolCategory.NONE;
        }
        if (material == Material.SHEARS) {
            return ToolCategory.SHEARS;
        }
        String name = material.name();
        if (name.endsWith("_PICKAXE")) return ToolCategory.PICKAXE;
        if (name.endsWith("_AXE")) return ToolCategory.AXE;
        if (name.endsWith("_SHOVEL")) return ToolCategory.SHOVEL;
        if (name.endsWith("_HOE")) return ToolCategory.HOE;
        return ToolCategory.NONE;
    }

    public static int getMaterialTierScore(Material material) {
        if (material == null) {
            return 0;
        }
        if (material == Material.SHEARS) {
            return 5;
        }
        String name = material.name();
        if (name.startsWith("NETHERITE_")) return 9;
        if (name.startsWith("DIAMOND_")) return 8;
        if (name.startsWith("GOLDEN_")) return 7;
        if (name.startsWith("IRON_")) return 6;
        if (name.startsWith("STONE_")) return 4;
        if (name.startsWith("WOODEN_")) return 2;
        return 1;
    }

    public static ToolCategory getPreferredToolCategory(Material blockMaterial) {
        if (blockMaterial == null) {
            return ToolCategory.NONE;
        }
        String n = blockMaterial.name().toUpperCase(Locale.ROOT);
        if (n.contains("WOOL") || n.contains("VINE") || n.contains("COBWEB") || n.contains("GLOW_LICHEN")) {
            return ToolCategory.SHEARS;
        }
        if (n.contains("LEAVES") || n.contains("HAY_BLOCK") || n.contains("SPONGE")
                || n.contains("MOSS") || n.contains("SCULK") || n.contains("TARGET")) {
            return ToolCategory.HOE;
        }
        if (n.contains("LOG") || n.contains("WOOD") || n.contains("PLANKS") || n.contains("STEM")
                || n.contains("HYPHAE") || n.contains("BAMBOO") || n.contains("FENCE")
                || n.contains("DOOR") || n.contains("CHEST") || n.contains("BARREL")
                || n.contains("BOOKSHELF") || n.contains("CRAFTING_TABLE") || n.contains("SIGN")) {
            return ToolCategory.AXE;
        }
        if (n.contains("DIRT") || n.contains("GRASS_BLOCK") || n.contains("SAND") || n.contains("GRAVEL")
                || n.contains("CLAY") || n.contains("MUD") || n.contains("SOIL") || n.contains("SNOW")
                || n.contains("MYCELIUM") || n.contains("PODZOL") || n.contains("POWDER")) {
            return ToolCategory.SHOVEL;
        }
        if (n.contains("STONE") || n.contains("ORE") || n.contains("DEEPSLATE") || n.contains("OBSIDIAN")
                || n.contains("NETHERRACK") || n.contains("BASALT") || n.contains("BLACKSTONE")
                || n.contains("BRICK") || n.contains("TERRACOTTA") || n.contains("CONCRETE")
                || n.contains("AMETHYST") || n.contains("QUARTZ") || n.contains("ANDESITE")
                || n.contains("DIORITE") || n.contains("GRANITE") || n.contains("TUFF")
                || n.contains("PRISMARINE") || n.contains("END_STONE") || n.contains("COPPER")
                || n.contains("IRON_BLOCK") || n.contains("GOLD_BLOCK") || n.contains("DIAMOND_BLOCK")
                || n.contains("EMERALD_BLOCK") || n.contains("RAW_")) {
            return ToolCategory.PICKAXE;
        }
        return ToolCategory.NONE;
    }
}
