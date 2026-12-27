package com.avery.avillager.actions;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BaritonePathfinderTest {

    private static final class FakeWorld implements BaritonePathfinder.WorldQuery {
        final Set<BaritonePathfinder.BlockPos> solids = new HashSet<>();
        final Set<BaritonePathfinder.BlockPos> liquids = new HashSet<>();
        final Set<BaritonePathfinder.BlockPos> unbreakable = new HashSet<>();

        void fillFloor(int minX, int maxX, int y, int minZ, int maxZ) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    solids.add(new BaritonePathfinder.BlockPos(x, y, z));
                }
            }
        }

        void addSolid(int x, int y, int z) {
            solids.add(new BaritonePathfinder.BlockPos(x, y, z));
        }

        void removeSolid(int x, int y, int z) {
            solids.remove(new BaritonePathfinder.BlockPos(x, y, z));
        }

        void addLiquid(int x, int y, int z) {
            liquids.add(new BaritonePathfinder.BlockPos(x, y, z));
        }

        @Override
        public boolean isPassable(int x, int y, int z) {
            return !solids.contains(new BaritonePathfinder.BlockPos(x, y, z));
        }

        @Override
        public boolean isSolidSupport(int x, int y, int z) {
            return solids.contains(new BaritonePathfinder.BlockPos(x, y, z));
        }

        @Override
        public boolean isLiquid(int x, int y, int z) {
            return liquids.contains(new BaritonePathfinder.BlockPos(x, y, z));
        }

        @Override
        public boolean isReplaceableForScaffold(int x, int y, int z) {
            return !solids.contains(new BaritonePathfinder.BlockPos(x, y, z));
        }

        @Override
        public boolean isInBounds(int x, int y, int z) {
            return y >= -64 && y < 320;
        }

        @Override
        public boolean isBreakableForTemp(int x, int y, int z) {
            BaritonePathfinder.BlockPos pos = new BaritonePathfinder.BlockPos(x, y, z);
            return solids.contains(pos) && !unbreakable.contains(pos) && !liquids.contains(pos);
        }
    }

    @Test
    void detoursAroundWall() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(-5, 10, 0, -5, 5);
        // 在 x=3 築一道 z=-2..2 的牆
        for (int z = -2; z <= 2; z++) {
            world.addSolid(3, 1, z);
            world.addSolid(3, 2, z);
        }

        List<BaritonePathfinder.PathStep> path = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                6.5, 2.0, 0.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(false)
        );

        assertFalse(path.isEmpty(), "應能繞過牆壁抵達目標");
        BaritonePathfinder.PathStep last = path.get(path.size() - 1);
        assertTrue(last.x() >= 5, "最後一步應位於牆壁另一側，實際為 x=" + last.x());
        assertTrue(path.stream().noneMatch(s -> s.x() == 3 && s.z() >= -2 && s.z() <= 2),
                "路徑不應穿過牆壁");
    }

    @Test
    void bridgesAcrossGapWhenScaffoldAllowed() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(0, 2, 0, -1, 1);
        world.fillFloor(5, 8, 0, -1, 1); // 中間 x=3..4 是 2 格深溝

        List<BaritonePathfinder.PathStep> path = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(1, 1, 0),
                6.5, 2.0, 0.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(true)
        );

        assertFalse(path.isEmpty(), "允許墊腳時應規劃出搭橋路徑");
        assertTrue(path.stream().anyMatch(s -> s.type() == BaritonePathfinder.StepType.BRIDGE && s.needsScaffold()),
                "路徑應包含 BRIDGE 墊腳步驟");
    }

    @Test
    void pillarsUpToHighTarget() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(-2, 2, 0, -2, 2);
        // 高處平台位於 y=4
        world.addSolid(0, 4, 2);

        List<BaritonePathfinder.PathStep> path = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                0.5, 5.5, 2.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(true)
        );

        assertFalse(path.isEmpty(), "允許墊腳時應規劃垂直墊柱路徑");
        assertTrue(path.stream().anyMatch(s -> s.type() == BaritonePathfinder.StepType.PILLAR && s.needsScaffold()),
                "路徑應包含 PILLAR 墊柱步驟");
    }

    @Test
    void prefersDryDetourOverLiquid() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(0, 6, 0, -2, 2);
        // 在直線 z=0 放水
        for (int x = 2; x <= 4; x++) {
            world.addLiquid(x, 1, 0);
        }

        List<BaritonePathfinder.PathStep> path = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                6.5, 2.0, 0.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(false)
        );

        assertFalse(path.isEmpty());
        assertTrue(path.stream().noneMatch(s -> world.isLiquid(s.x(), s.y(), s.z())),
                "若有乾燥繞道，應優先避開水流");
    }

    @Test
    void doesNotCutDiagonalCornerThroughWall() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(0, 3, 0, 0, 3);
        // 堵住 (1,1,0) 與 (0,1,1)，使 (0,1,0) 無法對角切到 (1,1,1)
        world.addSolid(1, 1, 0);
        world.addSolid(1, 2, 0);
        world.addSolid(0, 1, 1);
        world.addSolid(0, 2, 1);

        List<BaritonePathfinder.PathStep> path = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                1.5, 2.0, 1.5,
                1.0,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(false)
        );

        assertTrue(path.stream().noneMatch(s -> s.type() == BaritonePathfinder.StepType.DIAGONAL && s.x() == 1 && s.z() == 1),
                "兩側轉角被擋住時，不應穿角對角移動");
    }

    @Test
    void breaksThroughSealedWallWhenEnabled() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(-2, 8, 0, -4, 4);
        // 在 x=3..7, z=-2..2 圍成完全封閉的小房間（高 2 格）
        for (int x = 3; x <= 7; x++) {
            world.addSolid(x, 1, -2);
            world.addSolid(x, 2, -2);
            world.addSolid(x, 1, 2);
            world.addSolid(x, 2, 2);
        }
        for (int z = -2; z <= 2; z++) {
            world.addSolid(3, 1, z);
            world.addSolid(3, 2, z);
            world.addSolid(7, 1, z);
            world.addSolid(7, 2, z);
        }

        List<BaritonePathfinder.PathStep> normal = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                5.5, 2.0, 0.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(false, false)
        );
        assertFalse(BaritonePathfinder.pathReachesGoal(normal, 5.5, 2.0, 0.5, 1.2),
                "未啟用破牆時，不應進入完全封閉的房間");

        List<BaritonePathfinder.PathStep> breach = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                5.5, 2.0, 0.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(false, true)
        );
        assertTrue(BaritonePathfinder.pathReachesGoal(breach, 5.5, 2.0, 0.5, 1.2),
                "啟用破牆時，應規劃出破牆進入房間的路線");
        assertTrue(breach.stream().anyMatch(s -> s.type() == BaritonePathfinder.StepType.BREAK_THROUGH),
                "路線應包含 BREAK_THROUGH 步驟");
    }

    @Test
    void respectsUnbreakableBlocksWhenBreaching() {
        FakeWorld world = new FakeWorld();
        world.fillFloor(-2, 8, 0, -4, 4);
        for (int x = 3; x <= 7; x++) {
            for (int y = 1; y <= 2; y++) {
                world.addSolid(x, y, -2);
                world.addSolid(x, y, 2);
                world.unbreakable.add(new BaritonePathfinder.BlockPos(x, y, -2));
                world.unbreakable.add(new BaritonePathfinder.BlockPos(x, y, 2));
            }
        }
        for (int z = -2; z <= 2; z++) {
            for (int y = 1; y <= 2; y++) {
                world.addSolid(3, y, z);
                world.addSolid(7, y, z);
                world.unbreakable.add(new BaritonePathfinder.BlockPos(3, y, z));
                world.unbreakable.add(new BaritonePathfinder.BlockPos(7, y, z));
            }
        }

        List<BaritonePathfinder.PathStep> path = BaritonePathfinder.findPath(
                new BaritonePathfinder.BlockPos(0, 1, 0),
                5.5, 2.0, 0.5,
                1.2,
                world,
                BaritonePathfinder.PathOptions.defaultBuild(false, true)
        );
        assertFalse(BaritonePathfinder.pathReachesGoal(path, 5.5, 2.0, 0.5, 1.2),
                "不可破壞牆壁不應被規劃為破牆路徑");
    }
}
