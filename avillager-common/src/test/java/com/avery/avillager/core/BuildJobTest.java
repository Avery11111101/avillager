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

    @Test
    void deferBlockRetriesBeforeSkippingAndUnresolveReopensHole() {
        BuildJob job = createSampleJob();
        UUID bot = UUID.randomUUID();
        assertTrue(job.claimIndex(0, bot));

        // 前 2 次視線遮擋僅延後重試，不應標記完成或略過
        assertTrue(job.deferBlock(0, bot, 500L, 2));
        assertFalse(job.isIndexResolved(0));
        assertFalse(job.isSkipped(0));
        assertTrue(job.isDeferredNow(0));

        assertTrue(job.deferBlock(0, bot, 500L, 2));
        assertFalse(job.isIndexResolved(0));

        // 第 3 次超過重試上限，才標記為略過
        assertFalse(job.deferBlock(0, bot, 500L, 2));
        assertTrue(job.isSkipped(0));
        assertEquals(1, job.getSkippedCount());

        // 模擬最終完整性檢查重新開啟洞口
        job.markIndexResolved(1);
        job.markIndexResolved(2);
        assertTrue(job.isCompleted());
        job.unresolveIndex(1);
        assertFalse(job.isCompleted());
        assertEquals(1, job.getIndex());
    }

    @Test
    void tryMarkCompletedOncePreventsDuplicateBroadcast() {
        BuildJob job = createSampleJob();
        job.markIndexResolved(0);
        job.markIndexResolved(1);
        job.markIndexResolved(2);

        assertTrue(job.tryMarkCompletedOnce());
        assertFalse(job.tryMarkCompletedOnce());
        assertTrue(job.isCompleted());
    }

    @Test
    void fixedOriginFollowsRelocateOrigin() {
        BuildJob job = createSampleJob();
        assertTrue(job.hasOrigin());
        assertEquals("(10, 64, 20)", job.formatOrigin());

        assertTrue(job.relocateOrigin(50, 70, 80));
        assertEquals("(50, 70, 80)", job.formatOrigin());
    }

    @Test
    void getRemainingRequiredMaterialsTracksUnresolvedBlocks() {
        BuildJob job = new BuildJob(
                UUID.randomUUID(),
                List.of(
                        new HouseBlueprint.PlannedBlock(0, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(1, 64, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(2, 64, 0, Material.DIRT)
                ),
                "需求統計測試"
        );
        var initial = job.getRemainingRequiredMaterials();
        assertEquals(2, initial.get(Material.OAK_PLANKS));
        assertEquals(1, initial.get(Material.DIRT));

        job.markIndexResolved(0);
        var afterOne = job.getRemainingRequiredMaterials();
        assertEquals(1, afterOne.get(Material.OAK_PLANKS));
        assertEquals(1, afterOne.get(Material.DIRT));

        job.markCompleted();
        assertTrue(job.getRemainingRequiredMaterials().isEmpty());
    }

    @Test
    void pruneStaleClaimsAndPendingSummaryDetectDeadlockState() {
        BuildJob job = createSampleJob();
        UUID activeBot = UUID.randomUUID();
        UUID ghostBot = UUID.randomUUID();

        job.addWorker(activeBot);
        job.addWorker(ghostBot);
        assertTrue(job.claimIndex(0, ghostBot));
        assertTrue(job.deferBlock(1, activeBot, 2000L, 4));
        // 正常移除會釋放認領，並驗證 clearDeferred 與 PendingSummary
        job.removeWorker(ghostBot);
        assertEquals(0, job.pruneStaleClaims());

        BuildJob.PendingSummary summary = job.getPendingSummary(activeBot);
        assertEquals(3, summary.unresolved());
        assertEquals(1, summary.deferred());
        assertEquals(0, summary.claimedByOther());

        job.clearDeferred();
        assertFalse(job.hasDeferredBlocks());
        assertFalse(job.isDeferredNow(1));

        assertTrue(job.tryConsumeIdleWarnCooldown(5000L));
        assertFalse(job.tryConsumeIdleWarnCooldown(5000L));
    }

    @Test
    void layerGateAndVerificationTrackLowestUnresolvedLayer() {
        BuildJob job = new BuildJob(
                UUID.randomUUID(),
                List.of(
                        new HouseBlueprint.PlannedBlock(0, -60, 0, Material.STONE),
                        new HouseBlueprint.PlannedBlock(1, -60, 0, Material.STONE),
                        new HouseBlueprint.PlannedBlock(0, -59, 0, Material.OAK_PLANKS),
                        new HouseBlueprint.PlannedBlock(0, -58, 0, Material.BRICKS)
                ),
                "逐層驗收測試"
        );
        UUID bot = UUID.randomUUID();
        job.addWorker(bot);

        // 即使第 0 格暫緩重試，最低未完成層仍必須鎖定在 -60
        assertEquals(-60, job.getLowestUnresolvedLayerY());
        assertTrue(job.deferBlock(0, bot, 2000L, 4));
        assertEquals(-60, job.getLowestUnresolvedLayerY());

        BuildJob.PendingSummary layerSummary = job.getPendingSummary(bot, -60);
        assertEquals(2, layerSummary.unresolved());
        assertEquals(1, layerSummary.deferred());

        // 完成 -60 層後，應出現 -60 為未驗收較低樓層
        job.markIndexResolved(0);
        job.markIndexResolved(1);
        assertEquals(-59, job.getLowestUnresolvedLayerY());
        assertEquals(-60, job.getUnverifiedLayerBelow(-59));

        // 多隨從同時驗收時只回傳一次 true
        assertTrue(job.tryMarkLayerVerifiedOnce(-60));
        assertFalse(job.tryMarkLayerVerifiedOnce(-60));
        assertTrue(job.isLayerVerified(-60));
        assertNull(job.getUnverifiedLayerBelow(-59));

        // 重新開啟 -60 層缺格時，必須清除該層已驗收標記並退回 -60
        job.unresolveIndex(1);
        assertFalse(job.isLayerVerified(-60));
        assertEquals(-60, job.getLowestUnresolvedLayerY());
    }

    @Test
    void reopenForVerifySkipsAfterMaxRetries() {
        BuildJob job = createSampleJob();
        job.markIndexResolved(0);

        // 前 3 次允許重開，第 4 次自動標記略過避免逐層驗收無限死鎖
        assertTrue(job.reopenForVerify(0, 3));
        assertFalse(job.isIndexResolved(0));
        assertFalse(job.isSkipped(0));

        assertTrue(job.reopenForVerify(0, 3));
        assertTrue(job.reopenForVerify(0, 3));
        assertFalse(job.isSkipped(0));

        assertFalse(job.reopenForVerify(0, 3));
        assertTrue(job.isSkipped(0));
        assertTrue(job.isIndexResolved(0));
    }
}
