package com.avery.avillager.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockRegionTest {

    @Test
    void computesBoundsVolumeAndTopDownOrder() {
        UUID worldId = UUID.randomUUID();
        BlockRegion region = new BlockRegion(worldId, 5, 70, 3, 3, 68, 4);

        assertEquals(3, region.getMinX());
        assertEquals(5, region.getMaxX());
        assertEquals(68, region.getMinY());
        assertEquals(70, region.getMaxY());
        assertEquals(3, region.getMinZ());
        assertEquals(4, region.getMaxZ());
        assertEquals(18L, region.getVolume());

        List<BlockRegion.BlockCoord> coords = region.toTopDownCoords();
        assertEquals(18, coords.size());
        assertEquals(70, coords.get(0).y());
        assertEquals(68, coords.get(coords.size() - 1).y());
    }

    @Test
    void containsAndSameBoundsMatchExpectedCoordinates() {
        UUID worldId = UUID.randomUUID();
        UUID otherWorld = UUID.randomUUID();
        BlockRegion a = new BlockRegion(worldId, 1, 60, 2, 3, 62, 4);
        BlockRegion b = new BlockRegion(worldId, 3, 62, 4, 1, 60, 2);
        BlockRegion c = new BlockRegion(worldId, 1, 60, 2, 3, 62, 5);

        assertTrue(a.contains(worldId, 1, 60, 2));
        assertTrue(a.contains(worldId, 3, 62, 4));
        assertFalse(a.contains(otherWorld, 2, 61, 3));
        assertFalse(a.contains(worldId, 4, 61, 3));

        assertTrue(a.sameBounds(b));
        assertFalse(a.sameBounds(c));
        assertFalse(a.sameBounds(null));
    }
}
