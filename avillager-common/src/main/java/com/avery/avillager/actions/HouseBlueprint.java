package com.avery.avillager.actions;

import org.bukkit.Location;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 參數化簡易房屋藍圖生成器：
 * - 純資料計算，不依賴即時 Bukkit 伺服器，方便單元測試。
 * - 支援斜頂小屋（cottage / gable）與平頂（flat）兩種屋頂風格。
 * - 產出結果依 y 由下往上排序，確保隨從先完成地基與牆面再蓋屋頂。
 */
public final class HouseBlueprint {

    public static final int MIN_WIDTH = 5;
    public static final int MAX_WIDTH = 21;
    public static final int MIN_DEPTH = 5;
    public static final int MAX_DEPTH = 21;
    public static final int MIN_WALL_HEIGHT = 3;
    public static final int MAX_WALL_HEIGHT = 10;

    public static final Material DEFAULT_WALL_MATERIAL = Material.OAK_PLANKS;
    public static final Material DEFAULT_FLOOR_MATERIAL = Material.COBBLESTONE;
    public static final Material DEFAULT_ROOF_MATERIAL = Material.SPRUCE_PLANKS;
    public static final Material DEFAULT_PILLAR_MATERIAL = Material.OAK_LOG;
    public static final Material DEFAULT_WINDOW_MATERIAL = Material.GLASS_PANE;

    /** 單一規劃方塊座標與材質 */
    public record PlannedBlock(int x, int y, int z, Material material) {
    }

    private record Coord(int x, int y, int z) {
    }

    private HouseBlueprint() {
    }

    /**
     * 以 Bukkit {@link Location} 為起點產生房屋藍圖。
     */
    public static List<PlannedBlock> generate(
            Location origin,
            String style,
            int width,
            int depth,
            int wallHeight,
            String roofType,
            Material wallMaterial
    ) {
        if (origin == null) {
            throw new IllegalArgumentException("起點座標不可為 null");
        }
        return generate(
                origin.getBlockX(),
                origin.getBlockY(),
                origin.getBlockZ(),
                style,
                width,
                depth,
                wallHeight,
                roofType,
                wallMaterial
        );
    }

    /**
     * 不依賴 {@link Location} 的純函式房屋藍圖生成器。
     * 座標範圍：X 為 [originX, originX + clampedWidth - 1]，
     * Z 為 [originZ, originZ + clampedDepth - 1]，Y 從 originY 向上延伸。
     */
    public static List<PlannedBlock> generate(
            int originX,
            int originY,
            int originZ,
            String style,
            int width,
            int depth,
            int wallHeight,
            String roofType,
            Material wallMaterial
    ) {
        int w = clamp(width, MIN_WIDTH, MAX_WIDTH);
        int d = clamp(depth, MIN_DEPTH, MAX_DEPTH);
        int h = clamp(wallHeight, MIN_WALL_HEIGHT, MAX_WALL_HEIGHT);

        String resolvedRoof = normalizeRoofType(style, roofType);
        Material wall = (wallMaterial == null
                || wallMaterial == Material.AIR
                || wallMaterial == Material.CAVE_AIR
                || wallMaterial == Material.VOID_AIR)
                ? DEFAULT_WALL_MATERIAL
                : wallMaterial;
        Material floor = DEFAULT_FLOOR_MATERIAL;
        Material roof = DEFAULT_ROOF_MATERIAL;
        Material pillar = DEFAULT_PILLAR_MATERIAL;
        Material window = DEFAULT_WINDOW_MATERIAL;

        Map<Coord, Material> blocks = new HashMap<>();

        // 1. 地板（y = originY）
        for (int dx = 0; dx < w; dx++) {
            for (int dz = 0; dz < d; dz++) {
                put(blocks, originX + dx, originY, originZ + dz, floor);
            }
        }

        // 2. 四面牆與四角柱（y = originY + 1 .. originY + h）
        for (int dy = 1; dy <= h; dy++) {
            int y = originY + dy;
            for (int dx = 0; dx < w; dx++) {
                for (int dz = 0; dz < d; dz++) {
                    boolean onXEdge = (dx == 0 || dx == w - 1);
                    boolean onZEdge = (dz == 0 || dz == d - 1);
                    if (!onXEdge && !onZEdge) {
                        continue;
                    }
                    boolean isCorner = onXEdge && onZEdge;
                    put(blocks, originX + dx, y, originZ + dz, isCorner ? pillar : wall);
                }
            }
        }

        // 3. 正門開口（位於前牆 dz = 0 中央，留兩格高空氣）
        int doorX = originX + (w / 2);
        put(blocks, doorX, originY + 1, originZ, Material.AIR);
        put(blocks, doorX, originY + 2, originZ, Material.AIR);

        // 4. 簡易窗戶（位於 wallHeight >= 3 時的第二層高度）
        int windowY = originY + 2;
        if (w >= 7) {
            put(blocks, originX + 2, windowY, originZ, window);
            put(blocks, originX + w - 3, windowY, originZ, window);
            put(blocks, originX + 2, windowY, originZ + d - 1, window);
            put(blocks, originX + w - 3, windowY, originZ + d - 1, window);
        } else {
            // 較窄的房屋於後牆中央留一格窗戶
            put(blocks, originX + (w / 2), windowY, originZ + d - 1, window);
        }
        // 左右側牆各置入簡易窗戶
        int midZ = d / 2;
        put(blocks, originX, windowY, originZ + midZ, window);
        put(blocks, originX + w - 1, windowY, originZ + midZ, window);

        // 5. 屋頂（依 roofType 決定平頂或斜頂）
        int roofBaseY = originY + h + 1;
        if ("flat".equals(resolvedRoof)) {
            buildFlatRoof(blocks, originX, roofBaseY, originZ, w, d, roof);
        } else {
            buildGableRoof(blocks, originX, roofBaseY, originZ, w, d, wall, roof);
        }

        List<PlannedBlock> result = new ArrayList<>(blocks.size());
        for (Map.Entry<Coord, Material> entry : blocks.entrySet()) {
            Coord c = entry.getKey();
            result.add(new PlannedBlock(c.x(), c.y(), c.z(), entry.getValue()));
        }

        // 由下往上排序，確保地基 → 牆面 → 屋頂依序建造
        result.sort(Comparator.comparingInt(PlannedBlock::y)
                .thenComparingInt(PlannedBlock::x)
                .thenComparingInt(PlannedBlock::z));
        return result;
    }

    private static void buildFlatRoof(
            Map<Coord, Material> blocks,
            int originX,
            int roofY,
            int originZ,
            int w,
            int d,
            Material roof
    ) {
        for (int dx = 0; dx < w; dx++) {
            for (int dz = 0; dz < d; dz++) {
                put(blocks, originX + dx, roofY, originZ + dz, roof);
            }
        }
    }

    private static void buildGableRoof(
            Map<Coord, Material> blocks,
            int originX,
            int roofBaseY,
            int originZ,
            int w,
            int d,
            Material wall,
            Material roof
    ) {
        int layers = (w + 1) / 2;
        for (int layer = 0; layer < layers; layer++) {
            int y = roofBaseY + layer;
            int minDx = layer;
            int maxDx = w - 1 - layer;
            for (int dz = 0; dz < d; dz++) {
                int z = originZ + dz;
                boolean isGableEnd = (dz == 0 || dz == d - 1);
                if (minDx == maxDx) {
                    put(blocks, originX + minDx, y, z, roof);
                } else {
                    // 左右斜屋頂邊緣
                    put(blocks, originX + minDx, y, z, roof);
                    put(blocks, originX + maxDx, y, z, roof);
                    // 前後山牆填補
                    if (isGableEnd && layer > 0) {
                        for (int dx = minDx + 1; dx < maxDx; dx++) {
                            put(blocks, originX + dx, y, z, wall);
                        }
                    }
                }
            }
        }
    }

    private static void put(Map<Coord, Material> map, int x, int y, int z, Material material) {
        map.put(new Coord(x, y, z), material);
    }

    public static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static String normalizeRoofType(String style, String roofType) {
        if (roofType != null && !roofType.isBlank()) {
            String normalized = roofType.trim().toLowerCase(Locale.ROOT);
            if ("flat".equals(normalized) || "平頂".equals(normalized)) {
                return "flat";
            }
            if ("gable".equals(normalized) || "斜頂".equals(normalized)) {
                return "gable";
            }
        }
        if (style != null && !style.isBlank()) {
            String normalizedStyle = style.trim().toLowerCase(Locale.ROOT);
            if ("flat".equals(normalizedStyle) || "modern".equals(normalizedStyle)) {
                return "flat";
            }
        }
        return "gable";
    }
}
