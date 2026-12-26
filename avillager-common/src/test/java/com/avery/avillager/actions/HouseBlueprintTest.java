package com.avery.avillager.actions;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HouseBlueprintTest {

    @Test
    void generatesFloorWallsDoorWindowsAndGableRoof() {
        List<HouseBlueprint.PlannedBlock> plan = HouseBlueprint.generate(
                10, 64, 20,
                "cottage",
                7, 7, 4,
                "gable",
                Material.OAK_PLANKS
        );

        assertFalse(plan.isEmpty());

        boolean hasFloor = plan.stream().anyMatch(b -> b.y() == 64 && b.material() == HouseBlueprint.DEFAULT_FLOOR_MATERIAL);
        boolean hasWall = plan.stream().anyMatch(b -> b.y() == 65 && b.material() == Material.OAK_PLANKS);
        boolean hasWindow = plan.stream().anyMatch(b -> b.material() == Material.GLASS_PANE);
        boolean hasRoof = plan.stream().anyMatch(b -> b.y() >= 69 && b.material() == HouseBlueprint.DEFAULT_ROOF_MATERIAL);
        boolean hasDoorAir = plan.stream().anyMatch(b -> b.x() == 13 && b.z() == 20 && b.y() == 65 && b.material() == Material.AIR)
                && plan.stream().anyMatch(b -> b.x() == 13 && b.z() == 20 && b.y() == 66 && b.material() == Material.AIR);

        assertTrue(hasFloor, "應該包含地板方塊");
        assertTrue(hasWall, "應該包含牆面方塊");
        assertTrue(hasWindow, "應該包含玻璃窗戶方塊");
        assertTrue(hasRoof, "應該包含斜頂屋頂方塊");
        assertTrue(hasDoorAir, "應該在正門位置保留兩格空氣開口");
    }

    @Test
    void generatesFlatRoofStyle() {
        List<HouseBlueprint.PlannedBlock> plan = HouseBlueprint.generate(
                0, 70, 0,
                "modern",
                5, 5, 3,
                "flat",
                Material.BIRCH_PLANKS
        );

        int maxY = plan.stream().mapToInt(HouseBlueprint.PlannedBlock::y).max().orElse(-1);
        assertEquals(74, maxY, "平頂屋頂應位於 originY + wallHeight + 1");
        long roofCount = plan.stream()
                .filter(b -> b.y() == 74 && b.material() == HouseBlueprint.DEFAULT_ROOF_MATERIAL)
                .count();
        assertEquals(25L, roofCount, "5x5 平頂屋頂應有 25 格屋頂方塊");
    }

    @Test
    void sortsBottomUpByY() {
        List<HouseBlueprint.PlannedBlock> plan = HouseBlueprint.generate(
                -5, 60, 5,
                "cottage",
                9, 7, 4,
                "gable",
                Material.OAK_PLANKS
        );

        assertTrue(plan.get(0).y() <= plan.get(plan.size() - 1).y());
        for (int i = 1; i < plan.size(); i++) {
            assertTrue(plan.get(i).y() >= plan.get(i - 1).y(), "藍圖必須依 y 遞增排序");
        }
    }

    @Test
    void clampsExtremeDimensionsSafely() {
        List<HouseBlueprint.PlannedBlock> tiny = HouseBlueprint.generate(
                0, 64, 0,
                "cottage",
                1, 1, 0,
                "flat",
                null
        );
        int tinyMaxX = tiny.stream().mapToInt(HouseBlueprint.PlannedBlock::x).max().orElse(-1);
        int tinyMaxZ = tiny.stream().mapToInt(HouseBlueprint.PlannedBlock::z).max().orElse(-1);
        int tinyMaxY = tiny.stream().mapToInt(HouseBlueprint.PlannedBlock::y).max().orElse(-1);
        assertEquals(HouseBlueprint.MIN_WIDTH - 1, tinyMaxX);
        assertEquals(HouseBlueprint.MIN_DEPTH - 1, tinyMaxZ);
        assertEquals(64 + HouseBlueprint.MIN_WALL_HEIGHT + 1, tinyMaxY);

        List<HouseBlueprint.PlannedBlock> huge = HouseBlueprint.generate(
                0, 64, 0,
                "cottage",
                999, 999, 999,
                "flat",
                Material.SPRUCE_PLANKS
        );
        int hugeMaxX = huge.stream().mapToInt(HouseBlueprint.PlannedBlock::x).max().orElse(-1);
        int hugeMaxZ = huge.stream().mapToInt(HouseBlueprint.PlannedBlock::z).max().orElse(-1);
        int hugeMaxY = huge.stream().mapToInt(HouseBlueprint.PlannedBlock::y).max().orElse(-1);
        assertEquals(HouseBlueprint.MAX_WIDTH - 1, hugeMaxX);
        assertEquals(HouseBlueprint.MAX_DEPTH - 1, hugeMaxZ);
        assertEquals(64 + HouseBlueprint.MAX_WALL_HEIGHT + 1, hugeMaxY);
    }
}
