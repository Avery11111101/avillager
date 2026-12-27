package com.avery.avillager.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Iterator;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * 隨從虛擬背包與多語言物品名稱輔助工具。
 */
public final class InventoryHelper {

    private InventoryHelper() {
    }

    /**
     * 將物品加入隨從背包陣列（先疊加既有同類物品，再填入空格）。
     *
     * @return 若背包已滿，回傳尚未放入的剩餘物品；全部放入則回傳 null
     */
    public static ItemStack addItem(ItemStack[] inventory, ItemStack toAdd) {
        if (inventory == null || toAdd == null || toAdd.getType().isAir() || toAdd.getAmount() <= 0) {
            return null;
        }
        ItemStack remaining = toAdd.clone();

        // 先疊加至現有相同物品格位
        for (int i = 0; i < inventory.length; i++) {
            ItemStack existing = inventory[i];
            if (existing == null || !existing.isSimilar(remaining)) {
                continue;
            }
            int space = existing.getMaxStackSize() - existing.getAmount();
            if (space <= 0) {
                continue;
            }
            int move = Math.min(space, remaining.getAmount());
            existing.setAmount(existing.getAmount() + move);
            remaining.setAmount(remaining.getAmount() - move);
            if (remaining.getAmount() <= 0) {
                return null;
            }
        }

        // 再填入空格位
        for (int i = 0; i < inventory.length; i++) {
            if (inventory[i] == null || inventory[i].getType().isAir()) {
                int move = Math.min(remaining.getMaxStackSize(), remaining.getAmount());
                ItemStack placed = remaining.clone();
                placed.setAmount(move);
                inventory[i] = placed;
                remaining.setAmount(remaining.getAmount() - move);
                if (remaining.getAmount() <= 0) {
                    return null;
                }
            }
        }
        return remaining;
    }

    /**
     * 從隨從背包的所有格位中自動搜尋並消耗 1 個指定材質（跨組自動切換）。
     *
     * @return 若成功消耗 1 個則回傳 true；背包完全沒有該材質則回傳 false
     */
    public static boolean consumeOne(ItemStack[] inventory, Material material) {
        return consumeOne(inventory, material, null);
    }

    /**
     * 將僅能作為方塊存在、無法直接放入背包的材質（如牆上火把、牆上告示牌、紅石線等）
     * 轉為對應的背包物品材質，確保缺料統計與生存模式扣料可正確識別。
     */
    public static Material toInventoryMaterial(Material material) {
        if (material == null) {
            return null;
        }
        String mappedName = toInventoryMaterialName(material.name());
        if (mappedName.equals(material.name())) {
            return material;
        }
        Material candidate = Material.matchMaterial(mappedName);
        if (candidate != null && candidate.isItem()) {
            return candidate;
        }
        return material;
    }

    /**
     * 將無法直接放入背包的方塊材質名稱映射為對應的物品材質名稱。
     */
    static String toInventoryMaterialName(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        return switch (name) {
            case "WALL_TORCH" -> "TORCH";
            case "SOUL_WALL_TORCH" -> "SOUL_TORCH";
            case "REDSTONE_WALL_TORCH" -> "REDSTONE_TORCH";
            case "REDSTONE_WIRE" -> "REDSTONE";
            case "TRIPWIRE" -> "STRING";
            default -> name.contains("_WALL_") ? name.replace("_WALL_", "_") : name;
        };
    }

    /**
     * 從隨從背包的所有格位中自動搜尋並消耗 1 個指定材質，略過正被其他隨從鎖定的格位。
     *
     * @return 若成功消耗 1 個則回傳 true；背包完全沒有可用的該材質則回傳 false
     */
    public static boolean consumeOne(ItemStack[] inventory, Material material, IntPredicate isSlotLocked) {
        if (inventory == null || material == null || material.isAir()) {
            return false;
        }
        Material target = toInventoryMaterial(material);
        for (int i = 0; i < inventory.length; i++) {
            if (isSlotLocked != null && isSlotLocked.test(i)) {
                continue;
            }
            ItemStack item = inventory[i];
            if (item == null || item.getType() != target || item.getAmount() <= 0) {
                continue;
            }
            if (item.getAmount() <= 1) {
                inventory[i] = null;
            } else {
                item.setAmount(item.getAmount() - 1);
            }
            return true;
        }
        return false;
    }

    /**
     * 計算背包中指定材質的總數量（跨所有格位加總）。
     */
    public static int countMaterial(ItemStack[] inventory, Material material) {
        if (inventory == null || material == null || material.isAir()) {
            return 0;
        }
        Material target = toInventoryMaterial(material);
        int total = 0;
        for (ItemStack item : inventory) {
            if (item != null && item.getType() == target && item.getAmount() > 0) {
                total += item.getAmount();
            }
        }
        return total;
    }

    /**
     * 判斷背包是否還有任何空位或未滿格位。
     */
    public static boolean hasSpaceFor(ItemStack[] inventory, ItemStack sample) {
        if (inventory == null || sample == null || sample.getType().isAir()) {
            return false;
        }
        for (ItemStack item : inventory) {
            if (item == null || item.getType().isAir()) {
                return true;
            }
            if (item.isSimilar(sample) && item.getAmount() < item.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 將背包陣列同步寫入指定的開啟中 Bukkit Inventory（避免玩家開著背包時發生不同步）。
     */
    public static void syncToOpenInventory(Inventory openInventory, ItemStack[] contents) {
        if (openInventory == null || contents == null) {
            return;
        }
        syncToOpenInventory(openInventory, contents, openInventory.getSize());
    }

    /**
     * 將背包陣列同步寫入指定的開啟中 Bukkit Inventory，最多寫入前 {@code maxSlots} 格（保留底部導覽列）。
     */
    public static void syncToOpenInventory(Inventory openInventory, ItemStack[] contents, int maxSlots) {
        if (openInventory == null || contents == null || maxSlots <= 0) {
            return;
        }
        int limit = Math.min(Math.min(openInventory.getSize(), contents.length), maxSlots);
        for (int i = 0; i < limit; i++) {
            ItemStack item = contents[i];
            openInventory.setItem(i, (item == null || item.getAmount() <= 0) ? null : item.clone());
        }
    }

    /**
     * 從 GUI Inventory 擷取前 {@code storageSize} 格的實際物品內容（排除底部導覽列）。
     */
    public static ItemStack[] extractStorageContents(Inventory inventory, int storageSize) {
        ItemStack[] result = new ItemStack[Math.max(0, storageSize)];
        if (inventory == null || storageSize <= 0) {
            return result;
        }
        int limit = Math.min(inventory.getSize(), storageSize);
        for (int i = 0; i < limit; i++) {
            ItemStack item = inventory.getItem(i);
            result[i] = (item == null || item.getType().isAir() || item.getAmount() <= 0) ? null : item.clone();
        }
        return result;
    }

    /**
     * 取得可依玩家用戶端遊戲語言自動翻譯的物品名稱元件（非內部英文 ID）。
     */
    public static Component itemName(Material material) {
        if (material == null) {
            return Component.text("未知物品");
        }
        return Component.translatable(material);
    }

    /**
     * 組成多項缺料清單元件，每項皆以玩家遊戲語言顯示。
     */
    public static Component formatMissingMaterials(Map<Material, Integer> missing) {
        Component result = Component.empty();
        Iterator<Map.Entry<Material, Integer>> it = missing.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Material, Integer> entry = it.next();
            result = result
                    .append(itemName(entry.getKey()).color(NamedTextColor.WHITE))
                    .append(Component.text(" ×" + entry.getValue(), NamedTextColor.RED));
            if (it.hasNext()) {
                result = result.append(Component.text("、", NamedTextColor.GRAY));
            }
        }
        return result;
    }
}
