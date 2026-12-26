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
}
