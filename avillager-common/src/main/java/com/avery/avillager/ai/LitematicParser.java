package com.avery.avillager.ai;

import com.avery.avillager.actions.HouseBlueprint;
import org.bukkit.Location;
import org.bukkit.Material;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 解析 Litematica 的 {@code .litematic} 藍圖檔（GZIP 壓縮 NBT 格式）。
 * - 支援多 Region 與負尺寸（Size x/y/z 可為負值）。
 * - 使用緊密位元封裝（tightly-packed，可跨 64-bit long 邊界）讀取 BlockStates。
 * - 自動將藍圖整體最小座標對齊至指定起點 {@code (originX, originY, originZ)}。
 */
public final class LitematicParser {

    public static final int DEFAULT_MAX_BLOCKS = 50_000;
    public static final long MAX_TOTAL_VOLUME = 500_000L;

    private record RelativeBlock(int x, int y, int z, Material material) {
    }

    private LitematicParser() {
    }

    public static boolean isLitematicFileName(String nameOrUrl) {
        if (nameOrUrl == null || nameOrUrl.isBlank()) {
            return false;
        }
        String path = nameOrUrl.trim().toLowerCase();
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        int hash = path.indexOf('#');
        if (hash >= 0) {
            path = path.substring(0, hash);
        }
        return path.endsWith(".litematic");
    }

    public static BlueprintTextParser.ParseResult parse(Location origin, byte[] data, String fallbackLabel) {
        if (origin == null) {
            return new BlueprintTextParser.ParseResult(false, fallbackLabel, List.of(), "起點座標不可為 null。");
        }
        return parse(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(), data, fallbackLabel, DEFAULT_MAX_BLOCKS);
    }

    public static BlueprintTextParser.ParseResult parse(int originX, int originY, int originZ,
                                                        byte[] data, String fallbackLabel) {
        return parse(originX, originY, originZ, data, fallbackLabel, DEFAULT_MAX_BLOCKS);
    }

    @SuppressWarnings("unchecked")
    public static BlueprintTextParser.ParseResult parse(int originX, int originY, int originZ,
                                                        byte[] data, String fallbackLabel, int maxBlocks) {
        String label = (fallbackLabel == null || fallbackLabel.isBlank()) ? "Litematic 藍圖" : fallbackLabel;
        if (data == null || data.length == 0) {
            return new BlueprintTextParser.ParseResult(false, label, List.of(), "Litematic 檔案內容為空。");
        }

        Map<String, Object> root;
        try {
            root = NbtReader.readRootCompound(data);
        } catch (IOException ex) {
            return new BlueprintTextParser.ParseResult(false, label, List.of(),
                    "讀取 .litematic NBT 失敗：" + ex.getMessage());
        }

        // 若 Metadata.Name 存在則優先作為藍圖名稱
        Map<String, Object> metadata = asCompound(root.get("Metadata"));
        if (metadata != null) {
            String metaName = asString(metadata.get("Name"));
            if (metaName != null && !metaName.isBlank()) {
                label = metaName.trim();
            }
        }

        Map<String, Object> regions = asCompound(root.get("Regions"));
        if (regions == null || regions.isEmpty()) {
            return new BlueprintTextParser.ParseResult(false, label, List.of(),
                    ".litematic 檔案中找不到任何 Regions 資料。");
        }

        List<RelativeBlock> relativeBlocks = new ArrayList<>();
        long cumulativeVolume = 0L;
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;

        for (Map.Entry<String, Object> entry : regions.entrySet()) {
            Map<String, Object> region = asCompound(entry.getValue());
            if (region == null) {
                continue;
            }
            Map<String, Object> pos = asCompound(region.get("Position"));
            Map<String, Object> size = asCompound(region.get("Size"));
            List<Object> paletteList = asList(region.get("BlockStatePalette"));
            long[] blockStates = (region.get("BlockStates") instanceof long[] arr) ? arr : null;

            if (pos == null || size == null || paletteList == null || paletteList.isEmpty() || blockStates == null) {
                continue;
            }

            int posX = asInt(pos.get("x"));
            int posY = asInt(pos.get("y"));
            int posZ = asInt(pos.get("z"));

            int rawSizeX = asInt(size.get("x"));
            int rawSizeY = asInt(size.get("y"));
            int rawSizeZ = asInt(size.get("z"));
            if (rawSizeX == 0 || rawSizeY == 0 || rawSizeZ == 0) {
                continue;
            }
            // 先檢查 Integer.MIN_VALUE，避免 Math.abs 發生有號整數溢位
            if (rawSizeX == Integer.MIN_VALUE || rawSizeY == Integer.MIN_VALUE || rawSizeZ == Integer.MIN_VALUE) {
                return new BlueprintTextParser.ParseResult(false, label, List.of(),
                        ".litematic 藍圖 Region 尺寸異常（數值溢位）。");
            }

            int sizeX = Math.abs(rawSizeX);
            int sizeY = Math.abs(rawSizeY);
            int sizeZ = Math.abs(rawSizeZ);
            if (sizeX > MAX_TOTAL_VOLUME || sizeY > MAX_TOTAL_VOLUME || sizeZ > MAX_TOTAL_VOLUME) {
                return new BlueprintTextParser.ParseResult(false, label, List.of(),
                        ".litematic 藍圖 Region 尺寸超過體積上限（" + MAX_TOTAL_VOLUME + " 格）。");
            }

            long totalVolume;
            try {
                totalVolume = Math.multiplyExact(Math.multiplyExact((long) sizeX, (long) sizeY), (long) sizeZ);
                cumulativeVolume = Math.addExact(cumulativeVolume, totalVolume);
            } catch (ArithmeticException ex) {
                return new BlueprintTextParser.ParseResult(false, label, List.of(),
                        ".litematic 藍圖體積計算溢位，超過上限（" + MAX_TOTAL_VOLUME + " 格）。");
            }
            if (totalVolume > MAX_TOTAL_VOLUME || cumulativeVolume > MAX_TOTAL_VOLUME) {
                return new BlueprintTextParser.ParseResult(false, label, List.of(),
                        ".litematic 藍圖總體積超過上限（" + MAX_TOTAL_VOLUME + " 格），請縮小藍圖範圍。");
            }

            // Litematica 的 Size 可為負數，需換算該 Region 的最小角落座標
            int baseX = (rawSizeX < 0) ? posX + rawSizeX + 1 : posX;
            int baseY = (rawSizeY < 0) ? posY + rawSizeY + 1 : posY;
            int baseZ = (rawSizeZ < 0) ? posZ + rawSizeZ + 1 : posZ;

            Material[] palette = resolvePalette(paletteList);
            int bitsPerEntry = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.length - 1));
            long mask = (1L << bitsPerEntry) - 1L;

            for (long index = 0; index < totalVolume; index++) {
                int paletteIndex = readPackedIndex(blockStates, index, bitsPerEntry, mask);
                if (paletteIndex < 0 || paletteIndex >= palette.length) {
                    continue;
                }
                Material mat = palette[paletteIndex];
                if (mat == null) {
                    continue;
                }

                int localY = (int) (index / ((long) sizeX * sizeZ));
                long rem = index % ((long) sizeX * sizeZ);
                int localZ = (int) (rem / sizeX);
                int localX = (int) (rem % sizeX);

                int rx = baseX + localX;
                int ry = baseY + localY;
                int rz = baseZ + localZ;

                if (rx < minX) minX = rx;
                if (ry < minY) minY = ry;
                if (rz < minZ) minZ = rz;

                relativeBlocks.add(new RelativeBlock(rx, ry, rz, mat));
                if (relativeBlocks.size() > maxBlocks) {
                    return new BlueprintTextParser.ParseResult(false, label, List.of(),
                            ".litematic 藍圖方塊數超過上限（" + maxBlocks + " 格），請縮小藍圖範圍。");
                }
            }
        }

        if (relativeBlocks.isEmpty()) {
            return new BlueprintTextParser.ParseResult(false, label, List.of(),
                    ".litematic 藍圖中沒有任何非空氣的有效方塊。");
        }

        List<HouseBlueprint.PlannedBlock> result = new ArrayList<>(relativeBlocks.size());
        for (RelativeBlock b : relativeBlocks) {
            result.add(new HouseBlueprint.PlannedBlock(
                    originX + (b.x() - minX),
                    originY + (b.y() - minY),
                    originZ + (b.z() - minZ),
                    b.material()
            ));
        }

        // 由下往上排序，確保地基優先建造
        result.sort(Comparator.comparingInt(HouseBlueprint.PlannedBlock::y)
                .thenComparingInt(HouseBlueprint.PlannedBlock::x)
                .thenComparingInt(HouseBlueprint.PlannedBlock::z));

        return new BlueprintTextParser.ParseResult(true, label, result, null);
    }

    /**
     * 讀取 Litematica 緊密位元封裝（可跨 64-bit long 邊界）的 palette index。
     */
    static int readPackedIndex(long[] data, long blockIndex, int bitsPerEntry, long mask) {
        long bitOffset = blockIndex * bitsPerEntry;
        int startLong = (int) (bitOffset >>> 6);
        int startBit = (int) (bitOffset & 63L);
        int endLong = (int) ((bitOffset + bitsPerEntry - 1L) >>> 6);
        if (startLong < 0 || startLong >= data.length) {
            return -1;
        }
        long value;
        if (startLong == endLong) {
            value = (data[startLong] >>> startBit) & mask;
        } else {
            if (endLong >= data.length) {
                return -1;
            }
            value = ((data[startLong] >>> startBit) | (data[endLong] << (64 - startBit))) & mask;
        }
        return (int) value;
    }

    private static Material[] resolvePalette(List<Object> paletteList) {
        Material[] palette = new Material[paletteList.size()];
        for (int i = 0; i < paletteList.size(); i++) {
            Map<String, Object> entry = asCompound(paletteList.get(i));
            if (entry == null) {
                continue;
            }
            String name = asString(entry.get("Name"));
            palette[i] = resolveNonAirMaterial(name);
        }
        return palette;
    }

    private static Material resolveNonAirMaterial(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return null;
        }
        String cleaned = rawName.trim();
        if (cleaned.startsWith("minecraft:")) {
            cleaned = cleaned.substring("minecraft:".length());
        }
        if (cleaned.equalsIgnoreCase("air")
                || cleaned.equalsIgnoreCase("cave_air")
                || cleaned.equalsIgnoreCase("void_air")) {
            return null;
        }
        Material mat = Material.matchMaterial(cleaned);
        if (mat == null) {
            return null;
        }
        try {
            return mat.isBlock() ? mat : null;
        } catch (IllegalStateException | LinkageError ignored) {
            return mat;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asCompound(Object obj) {
        return (obj instanceof Map<?, ?> map) ? (Map<String, Object>) map : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object obj) {
        return (obj instanceof List<?> list) ? (List<Object>) list : null;
    }

    private static String asString(Object obj) {
        return (obj instanceof String s) ? s : null;
    }

    private static int asInt(Object obj) {
        if (obj instanceof Number n) {
            return n.intValue();
        }
        return 0;
    }
}
