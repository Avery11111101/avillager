package com.avery.avillager.actions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 借鏡 Baritone 設計的輕量級 3D A* 尋路器（無外部相依）：
 * - 支援平走、對角走（含轉角防卡檢查）、上下階梯（ascend / descend）、
 *   搭橋跨縫（bridge）與垂直墊柱（pillar）。
 * - 透過 {@link WorldQuery} 介面解耦 Bukkit，方便撰寫快速且確定的單元測試。
 */
public final class BaritonePathfinder {

    // 動作代價常數（參考 Baritone ActionCosts 比例）
    public static final double COST_WALK = 4.63;
    public static final double COST_DIAGONAL = 6.55;
    public static final double COST_ASCEND = 8.0;
    public static final double COST_DESCEND = 6.5;
    public static final double COST_DESCEND_PER_EXTRA_BLOCK = 2.5;
    public static final double COST_BRIDGE = 11.5;
    public static final double COST_PILLAR = 13.0;
    public static final double COST_BREAK_THROUGH = 22.0;
    public static final double COST_BREAK_PER_BLOCK = 12.0;
    public static final double PENALTY_LIQUID = 8.0;

    private static final int[][] CARDINAL_DIRS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };
    private static final int[][] DIAGONAL_DIRS = {
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private BaritonePathfinder() {
    }

    public enum StepType {
        WALK,
        DIAGONAL,
        ASCEND,
        DESCEND,
        BRIDGE,
        PILLAR,
        BREAK_THROUGH
    }

    public record BlockPos(int x, int y, int z) {
    }

    public record PathStep(
            StepType type,
            int x,
            int y,
            int z,
            boolean needsScaffold,
            int scaffoldX,
            int scaffoldY,
            int scaffoldZ
    ) {
        public static PathStep move(StepType type, int x, int y, int z) {
            return new PathStep(type, x, y, z, false, 0, 0, 0);
        }

        public static PathStep withScaffold(StepType type, int x, int y, int z, int sx, int sy, int sz) {
            return new PathStep(type, x, y, z, true, sx, sy, sz);
        }
    }

    public record PathOptions(
            boolean allowScaffold,
            boolean allowBreakThrough,
            int maxExpandedNodes,
            int maxDropHeight,
            double heuristicWeight
    ) {
        public static PathOptions defaultBuild(boolean allowScaffold) {
            return defaultBuild(allowScaffold, false);
        }

        public static PathOptions defaultBuild(boolean allowScaffold, boolean allowBreakThrough) {
            return new PathOptions(allowScaffold, allowBreakThrough, 320, 3, 1.15);
        }
    }

    /**
     * 世界查詢抽象（可由 Bukkit World 或測試用假世界實作）。
     */
    public interface WorldQuery {
        boolean isPassable(int x, int y, int z);

        boolean isSolidSupport(int x, int y, int z);

        boolean isLiquid(int x, int y, int z);

        boolean isReplaceableForScaffold(int x, int y, int z);

        boolean isInBounds(int x, int y, int z);

        /**
         * 判斷該方塊是否可暫時破壞以開路進出（例如非基岩、非流體、非容器且具備領地權限）。
         */
        default boolean isBreakableForTemp(int x, int y, int z) {
            return false;
        }
    }

    /**
     * 判斷規劃出的路徑終點是否已進入目標 {@code reach} 範圍內。
     */
    public static boolean pathReachesGoal(
            List<PathStep> path,
            double goalX,
            double goalY,
            double goalZ,
            double reach
    ) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        PathStep last = path.get(path.size() - 1);
        double effectiveReach = Math.max(1.0, reach);
        return distSqToGoal(last.x() + 0.5, last.y() + 1.0, last.z() + 0.5, goalX, goalY, goalZ)
                <= effectiveReach * effectiveReach;
    }

    private static final class Node {
        final BlockPos pos;
        double g;
        double f;
        Node parent;
        PathStep stepFromParent;

        Node(BlockPos pos, double g, double f, Node parent, PathStep stepFromParent) {
            this.pos = pos;
            this.g = g;
            this.f = f;
            this.parent = parent;
            this.stepFromParent = stepFromParent;
        }
    }

    /**
     * 規劃從起點腳部座標前往目標方塊中心（允許停在 {@code reach} 距離內）的 3D A* 路徑。
     * 若在節點上限內無法抵達目標，會回傳「最接近目標」的部分路徑以便逐步推進（類似 Baritone bestSoFar）。
     */
    public static List<PathStep> findPath(
            BlockPos start,
            double goalX,
            double goalY,
            double goalZ,
            double reach,
            WorldQuery world,
            PathOptions options
    ) {
        if (start == null || world == null || options == null) {
            return List.of();
        }
        double reachSq = Math.max(1.0, reach) * Math.max(1.0, reach);
        if (distSqToGoal(start.x() + 0.5, start.y() + 1.0, start.z() + 0.5, goalX, goalY, goalZ) <= reachSq) {
            return List.of();
        }

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
        Map<BlockPos, Node> allNodes = new HashMap<>();
        Set<BlockPos> closed = new HashSet<>();

        double startH = heuristic(start, goalX, goalY, goalZ);
        Node startNode = new Node(start, 0.0, startH * options.heuristicWeight(), null, null);
        open.add(startNode);
        allNodes.put(start, startNode);

        Node bestSoFar = startNode;
        double bestSoFarDistSq = distSqToGoal(start.x() + 0.5, start.y() + 1.0, start.z() + 0.5, goalX, goalY, goalZ);

        int expanded = 0;
        while (!open.isEmpty() && expanded < options.maxExpandedNodes()) {
            Node current = open.poll();
            if (!closed.add(current.pos)) {
                continue;
            }
            expanded++;

            double curDistSq = distSqToGoal(
                    current.pos.x() + 0.5, current.pos.y() + 1.0, current.pos.z() + 0.5,
                    goalX, goalY, goalZ
            );
            if (curDistSq <= reachSq) {
                return reconstruct(current);
            }
            if (curDistSq < bestSoFarDistSq) {
                bestSoFarDistSq = curDistSq;
                bestSoFar = current;
            }

            List<PathStep> neighbors = expandNeighbors(current.pos, world, options);
            for (PathStep step : neighbors) {
                BlockPos nextPos = new BlockPos(step.x(), step.y(), step.z());
                if (closed.contains(nextPos)) {
                    continue;
                }
                double stepCost = computeStepCost(step, current.pos, world);
                double tentativeG = current.g + stepCost;

                Node existing = allNodes.get(nextPos);
                if (existing == null || tentativeG < existing.g) {
                    double h = heuristic(nextPos, goalX, goalY, goalZ) * options.heuristicWeight();
                    Node nextNode = new Node(nextPos, tentativeG, tentativeG + h, current, step);
                    allNodes.put(nextPos, nextNode);
                    open.add(nextNode);
                }
            }
        }

        // 若未在預算內完全到達，回傳最接近目標的部分路徑
        if (bestSoFar != startNode) {
            return reconstruct(bestSoFar);
        }
        return List.of();
    }

    private static List<PathStep> expandNeighbors(BlockPos pos, WorldQuery world, PathOptions options) {
        List<PathStep> result = new ArrayList<>(12);
        int x = pos.x();
        int y = pos.y();
        int z = pos.z();

        // 1. 四向平走 / 上一格 / 下一格~maxDropHeight / 搭橋跨縫
        for (int[] d : CARDINAL_DIRS) {
            int nx = x + d[0];
            int nz = z + d[1];
            if (!world.isInBounds(nx, y, nz)) {
                continue;
            }

            // 平走（腳下有實心支撐且前方兩格淨空）
            if (hasHeadroom(world, nx, y, nz) && world.isSolidSupport(nx, y - 1, nz)) {
                result.add(PathStep.move(StepType.WALK, nx, y, nz));
                continue;
            }

            // 向上跨 1 格（需要頭頂與前方兩格淨空）
            if (world.isInBounds(nx, y + 1, nz)
                    && world.isPassable(x, y + 2, z)
                    && hasHeadroom(world, nx, y + 1, nz)
                    && world.isSolidSupport(nx, y, nz)) {
                result.add(PathStep.move(StepType.ASCEND, nx, y + 1, nz));
                continue;
            }

            // 向下落 1~maxDropHeight 格（前方腳下無支撐但水平空間淨空）
            boolean dropped = false;
            if (hasHeadroom(world, nx, y, nz)) {
                for (int drop = 1; drop <= options.maxDropHeight(); drop++) {
                    int ny = y - drop;
                    if (!world.isInBounds(nx, ny, nz)) {
                        break;
                    }
                    if (!world.isPassable(nx, ny, nz)) {
                        break;
                    }
                    if (world.isSolidSupport(nx, ny - 1, nz)) {
                        result.add(PathStep.move(StepType.DESCEND, nx, ny, nz));
                        dropped = true;
                        break;
                    }
                }
            }

            // 搭橋跨縫（允許墊腳時，前方兩格淨空且下方可放暫時方塊）
            if (!dropped && options.allowScaffold()
                    && hasHeadroom(world, nx, y, nz)
                    && !world.isSolidSupport(nx, y - 1, nz)
                    && world.isReplaceableForScaffold(nx, y - 1, nz)) {
                result.add(PathStep.withScaffold(StepType.BRIDGE, nx, y, nz, nx, y - 1, nz));
            }

            // 暫時破牆進出（允許破牆且前方有實心站腳地面，但身體或頭部被可破壞方塊阻擋）
            if (options.allowBreakThrough()
                    && world.isInBounds(nx, y + 1, nz)
                    && !hasHeadroom(world, nx, y, nz)
                    && world.isSolidSupport(nx, y - 1, nz)) {
                boolean feetOk = world.isPassable(nx, y, nz) || world.isBreakableForTemp(nx, y, nz);
                boolean headOk = world.isPassable(nx, y + 1, nz) || world.isBreakableForTemp(nx, y + 1, nz);
                if (feetOk && headOk) {
                    result.add(PathStep.move(StepType.BREAK_THROUGH, nx, y, nz));
                }
            }
        }

        // 2. 對角平走（檢查兩個轉角不穿牆、不卡縫）
        for (int[] d : DIAGONAL_DIRS) {
            int nx = x + d[0];
            int nz = z + d[1];
            if (!world.isInBounds(nx, y, nz)) {
                continue;
            }
            if (hasHeadroom(world, nx, y, nz)
                    && world.isSolidSupport(nx, y - 1, nz)
                    && hasHeadroom(world, x + d[0], y, z)
                    && hasHeadroom(world, x, y, z + d[1])) {
                result.add(PathStep.move(StepType.DIAGONAL, nx, y, nz));
            }
        }

        // 3. 垂直墊柱（允許墊腳且上方淨空）
        if (options.allowScaffold()
                && world.isInBounds(x, y + 2, z)
                && hasHeadroom(world, x, y + 1, z)
                && world.isReplaceableForScaffold(x, y, z)) {
            result.add(PathStep.withScaffold(StepType.PILLAR, x, y + 1, z, x, y, z));
        }

        return result;
    }

    private static boolean hasHeadroom(WorldQuery world, int x, int y, int z) {
        return world.isInBounds(x, y, z)
                && world.isInBounds(x, y + 1, z)
                && world.isPassable(x, y, z)
                && world.isPassable(x, y + 1, z);
    }

    private static double computeStepCost(PathStep step, BlockPos from, WorldQuery world) {
        double cost = switch (step.type()) {
            case WALK -> COST_WALK;
            case DIAGONAL -> COST_DIAGONAL;
            case ASCEND -> COST_ASCEND;
            case DESCEND -> {
                int drop = Math.max(1, from.y() - step.y());
                yield COST_DESCEND + (drop - 1) * COST_DESCEND_PER_EXTRA_BLOCK;
            }
            case BRIDGE -> COST_BRIDGE;
            case PILLAR -> COST_PILLAR;
            case BREAK_THROUGH -> {
                int breakCount = 0;
                if (!world.isPassable(step.x(), step.y(), step.z())) {
                    breakCount++;
                }
                if (!world.isPassable(step.x(), step.y() + 1, step.z())) {
                    breakCount++;
                }
                yield COST_BREAK_THROUGH + breakCount * COST_BREAK_PER_BLOCK;
            }
        };
        if (world.isLiquid(step.x(), step.y(), step.z()) || world.isLiquid(step.x(), step.y() - 1, step.z())) {
            cost += PENALTY_LIQUID;
        }
        return cost;
    }

    private static double heuristic(BlockPos pos, double goalX, double goalY, double goalZ) {
        double dx = Math.abs((pos.x() + 0.5) - goalX);
        double dy = Math.abs((pos.y() + 1.0) - goalY);
        double dz = Math.abs((pos.z() + 0.5) - goalZ);
        double diag = Math.min(dx, dz);
        double straight = Math.abs(dx - dz);
        return (diag * COST_DIAGONAL) + (straight * COST_WALK) + (dy * (COST_ASCEND * 0.9));
    }

    private static double distSqToGoal(double x, double y, double z, double gx, double gy, double gz) {
        double dx = x - gx;
        double dy = y - gy;
        double dz = z - gz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static List<PathStep> reconstruct(Node endNode) {
        List<PathStep> path = new ArrayList<>();
        Node cur = endNode;
        while (cur != null && cur.stepFromParent != null) {
            path.add(cur.stepFromParent);
            cur = cur.parent;
        }
        Collections.reverse(path);
        return path;
    }
}
