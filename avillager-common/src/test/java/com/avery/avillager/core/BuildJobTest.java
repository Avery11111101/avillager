package com.avery.avillager.core;

import com.avery.avillager.actions.HouseBlueprint;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BuildJobTest {

    private BuildJob createSampleJob() {
        return new BuildJob(
                UUID.randomUUID(),
                List.of(
                        new HouseBlueprint.PlannedBlock(10, 64, 20, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(11, 64, 20, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(12, 64, 20, Material.OAK_PLANKS)
                ),
                "測試建築"
        );
    }

    @Test
    void collaborativeClaimPreventsConflictsAndReleasesProperly() {
        BuildJob job = createSampleJob();
        UUID bot1 = UUID.randomUUID();
        UUID bot2 = UUID.randomUUID();

        job.addWorker(bot1);
        job.addWorker(bot2);
        assertEquals(2, job.getActiveWorkerCount());

        assertTrue(job.claimIndex(0, bot1));
        assertTrue(job.isClaimedByOther(0, bot2));
        assertFalse(job.claimIndex(0, bot2));
        assertTrue(job.claimIndex(1, bot2));

        // 釋放 bot1 後，bot2 可接手第 0 格
        job.removeWorker(bot1);
        assertEquals(1, job.getActiveWorkerCount());
        assertFalse(job.isClaimedByOther(0, bot2));
        assertTrue(job.claimIndex(0, bot2));
    }

    @Test
    void markIndexResolvedAdvancesCursorOutOfOrder() {
        BuildJob job = createSampleJob();

        job.markIndexResolved(1);
        assertEquals(0, job.getIndex());
        assertTrue(job.isIndexResolved(1));

        job.markIndexResolved(0);
        // 第 0 與第 1 格都已完成，游標應跳到第 2 格
        assertEquals(2, job.getIndex());
        assertFalse(job.isCompleted());

        job.markIndexResolved(2);
        assertEquals(3, job.getIndex());
        assertTrue(job.isCompleted());
    }

    @Test
    void relocateOriginMovesUnstartedPlanOnly() {
        BuildJob job = createSampleJob();
        assertArrayEquals(new int[]{10, 64, 20}, job.getMinOrigin());

        assertTrue(job.relocateOrigin(100, 70, 200));
        assertArrayEquals(new int[]{100, 70, 200}, job.getMinOrigin());
        assertEquals(102, job.getPlan().get(2).x());

        // 已開始放置後不允許再平移起點
        job.incrementPlacedCount();
        assertFalse(job.relocateOrigin(0, 64, 0));
        assertArrayEquals(new int[]{100, 70, 200}, job.getMinOrigin());
    }

    @Test
    void pickSpreadCandidateKeepsWorkersApart() {
        BuildJob job = new BuildJob(
                UUID.randomUUID(),
                List.of(
                        new HouseBlueprint.PlannedBlock(0, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(1, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(2, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(5, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(8, 64, 0, Material.OAK_PLANKS)
                ),
                "分散施工測試"
        );
        UUID bot1 = UUID.randomUUID();
        UUID bot2 = UUID.randomUUID();
        job.addWorker(bot1);
        job.addWorker(bot2);

        // bot1 先認領 (0, 64, 0)
        assertTrue(job.claimIndex(0, bot1));

        // bot2 站在 (1, 64, 0) 附近，但要求至少分散 4.5 格，應跳過 1、2 選到距離 5 的索引 3
        int pickedForBot2 = job.pickSpreadCandidate(List.of(1, 2, 3, 4), bot2, 1.5, 0.5, 4.5);
        assertEquals(3, pickedForBot2);
    }

    @Test
    void pickSpreadCandidateFallsBackToFarthestBlockWhenSpaceIsSmall() {
        BuildJob job = createSampleJob(); // x = 10, 11, 12
        UUID bot1 = UUID.randomUUID();
        UUID bot2 = UUID.randomUUID();
        job.addWorker(bot1);
        job.addWorker(bot2);

        assertTrue(job.claimIndex(0, bot1)); // x = 10
        // 候選只有 x=11, 12，都不足 4.5 格，應挑選最遠的 x=12（索引 2）
        int picked = job.pickSpreadCandidate(List.of(1, 2), bot2, 10.5, 20.5, 4.5);
        assertEquals(2, picked);
    }

    @Test
    void persistsAndRestoresNonContiguousResolvedIndices() {
        BuildJob original = new BuildJob(
                UUID.randomUUID(),
                List.of(
                        new HouseBlueprint.PlannedBlock(0, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(1, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(2, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(3, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(4, 64, 0, Material.OAK_PLANKS)
                ),
                "非連續進度測試"
        );
        original.markIndexResolved(0);
        original.markIndexResolved(2);
        original.markIndexResolved(4);

        List<Integer> snapshot = original.getResolvedIndicesAfterCursor();
        assertEquals(List.of(2, 4), snapshot);

        BuildJob restored = new BuildJob(original.getWorldUuid(), original.getPlan(), original.getLabel());
        restored.setIndex(original.getIndex());
        restored.restoreResolvedIndices(snapshot);

        assertEquals(1, restored.getIndex());
        assertTrue(restored.isIndexResolved(0));
        assertFalse(restored.isIndexResolved(1));
        assertTrue(restored.isIndexResolved(2));
        assertFalse(restored.isIndexResolved(3));
        assertTrue(restored.isIndexResolved(4));
    }
}
