package com.avery.avillager.core;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 選區座標範圍模型，支援計算體積與產生由上往下的挖掘順序。
 */
public class BlockRegion {

    public record BlockCoord(int x, int y, int z) {
    }

    private final UUID worldUuid;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;

    public BlockRegion(UUID worldUuid, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.worldUuid = worldUuid;
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
    }

    public static BlockRegion fromLocations(Location pos1, Location pos2) {
        if (pos1 == null || pos2 == null) {
            return null;
        }
        World w1 = pos1.getWorld();
        World w2 = pos2.getWorld();
        if (w1 == null || w2 == null || !w1.getUID().equals(w2.getUID())) {
            return null;
        }
        return new BlockRegion(
                w1.getUID(),
                pos1.getBlockX(), pos1.getBlockY(), pos1.getBlockZ(),
                pos2.getBlockX(), pos2.getBlockY(), pos2.getBlockZ()
        );
    }

    public UUID getWorldUuid() { return worldUuid; }
    public int getMinX() { return minX; }
    public int getMinY() { return minY; }
    public int getMinZ() { return minZ; }
    public int getMaxX() { return maxX; }
    public int getMaxY() { return maxY; }
    public int getMaxZ() { return maxZ; }

    public int getSizeX() { return maxX - minX + 1; }
    public int getSizeY() { return maxY - minY + 1; }
    public int getSizeZ() { return maxZ - minZ + 1; }

    public long getVolume() {
        return (long) getSizeX() * getSizeY() * getSizeZ();
    }

    /**
     * 判斷指定世界與方塊座標是否落在此選區內（含邊界）。
     */
    public boolean contains(UUID worldUuid, int x, int y, int z) {
        if (worldUuid == null || !this.worldUuid.equals(worldUuid)) {
            return false;
        }
        return x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && z >= minZ && z <= maxZ;
    }

    /**
     * 判斷兩個選區的世界與範圍邊界是否完全相同。
     */
    public boolean sameBounds(BlockRegion other) {
        if (other == null) {
            return false;
        }
        return this.worldUuid.equals(other.worldUuid)
                && this.minX == other.minX
                && this.minY == other.minY
                && this.minZ == other.minZ
                && this.maxX == other.maxX
                && this.maxY == other.maxY
                && this.maxZ == other.maxZ;
    }

    /**
     * 產生由上往下的座標清單，避免隨從先挖掉腳下方塊而摔落或卡住。
     */
    public List<BlockCoord> toTopDownCoords() {
        int volume = (int) Math.min(getVolume(), Integer.MAX_VALUE);
        List<BlockCoord> coords = new ArrayList<>(volume);
        for (int y = maxY; y >= minY; y--) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    coords.add(new BlockCoord(x, y, z));
                }
            }
        }
        return coords;
    }

    public String formatSummary() {
        return "(" + minX + "," + minY + "," + minZ + ") ~ ("
                + maxX + "," + maxY + "," + maxZ + ") [" + getVolume() + " 格]";
    }
}
