package com.avery.avillager.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MineJobTest {

    @Test
    void indexOfMatchesTopDownCoordsOrder() {
        BlockRegion region = new BlockRegion(UUID.randomUUID(), 10, 60, 20, 12, 62, 21);
        MineJob job = new MineJob(region, null);

        for (int i = 0; i < job.getQueue().size(); i++) {
            BlockRegion.BlockCoord c = job.getQueue().get(i);
            assertEquals(i, job.indexOf(c.x(), c.y(), c.z()));
        }
        assertEquals(-1, job.indexOf(9, 60, 20));
        assertEquals(-1, job.indexOf(10, 63, 20));
    }

    @Test
    void deferBlockDoesNotCompleteJobAndCanBeRetried() {
        BlockRegion region = new BlockRegion(UUID.randomUUID(), 0, 64, 0, 1, 64, 0);
        MineJob job = new MineJob(region, null);
        UUID botId = UUID.randomUUID();

        assertTrue(job.claimIndex(0, botId));
        job.deferBlock(0, botId, 5000L);
        assertFalse(job.isIndexResolved(0));
        assertTrue(job.isDeferred(0));
        assertFalse(job.isCompleted());

        job.markIndexResolved(1);
        assertFalse(job.isCompleted());

        job.markIndexResolved(0);
        assertTrue(job.isCompleted());
    }

    @Test
    void unresolveIndexReopensCompletedJob() {
        BlockRegion region = new BlockRegion(UUID.randomUUID(), 0, 64, 0, 1, 64, 1);
        MineJob job = new MineJob(region, null);

        for (int i = 0; i < job.getTotalCount(); i++) {
            job.markIndexResolved(i);
        }
        assertTrue(job.isCompleted());
        assertTrue(job.tryMarkCompletedOnce());

        job.unresolveIndex(2);
        assertFalse(job.isCompleted());
        assertFalse(job.isIndexResolved(2));
        assertEquals(2, job.getIndex());
    }

    @Test
    void deferBlockRespectsMaxRetriesAndMarksSkipped() {
        BlockRegion region = new BlockRegion(UUID.randomUUID(), 0, 64, 0, 0, 64, 0);
        MineJob job = new MineJob(region, null);
        UUID botId = UUID.randomUUID();

        // 前 2 次延後應維持未完成與未略過
        assertTrue(job.deferBlock(0, botId, 5000L, 2));
        assertFalse(job.isIndexResolved(0));
        assertFalse(job.isSkipped(0));
        assertEquals(0, job.getSkippedProtectedCount());

        assertTrue(job.deferBlock(0, botId, 5000L, 2));
        assertFalse(job.isIndexResolved(0));

        // 第 3 次超過重試上限，應標記略過並計入 skippedProtectedCount，使任務可完成
        assertFalse(job.deferBlock(0, botId, 5000L, 2));
        assertTrue(job.isSkipped(0));
        assertTrue(job.isIndexResolved(0));
        assertEquals(1, job.getSkippedCount());
        assertEquals(1, job.getSkippedProtectedCount());
        assertTrue(job.isCompleted());
    }

    @Test
    void threeArgDeferBlockUsesDefaultMaxRetries() {
        BlockRegion region = new BlockRegion(UUID.randomUUID(), 0, 64, 0, 0, 64, 0);
        MineJob job = new MineJob(region, null);
        UUID botId = UUID.randomUUID();

        for (int i = 0; i < MineJob.DEFAULT_MAX_DEFER_RETRIES; i++) {
            job.deferBlock(0, botId, 5000L);
            assertFalse(job.isSkipped(0));
            assertFalse(job.isCompleted());
        }

        // 超過預設上限後應自動略過
        job.deferBlock(0, botId, 5000L);
        assertTrue(job.isSkipped(0));
        assertEquals(1, job.getSkippedProtectedCount());
        assertTrue(job.isCompleted());
    }
}
