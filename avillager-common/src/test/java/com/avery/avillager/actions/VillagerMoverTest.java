package com.avery.avillager.actions;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VillagerMoverTest {

    @Test
    void shouldTriggerScaffoldWhenStationaryOrNoProgress() {
        assertFalse(VillagerMover.shouldTriggerScaffold(0, 0, 0));
        assertFalse(VillagerMover.shouldTriggerScaffold(9, 17, 0));
        assertTrue(VillagerMover.shouldTriggerScaffold(10, 0, 0));
        assertTrue(VillagerMover.shouldTriggerScaffold(0, 18, 0));
        // 冷卻期間不重複觸發
        assertFalse(VillagerMover.shouldTriggerScaffold(20, 30, 1));
    }

    @Test
    void candidateStepOffsetsNeverEmptyEvenWhenDirectlyBelowTarget() {
        List<VillagerMover.StepOffset> offsets = VillagerMover.candidateStepOffsets(0.0, 0.0);
        assertEquals(4, offsets.size());
        assertFalse(offsets.contains(new VillagerMover.StepOffset(0, 0)));
    }

    @Test
    void candidateStepOffsetsPrioritizeDominantDirection() {
        List<VillagerMover.StepOffset> eastFirst = VillagerMover.candidateStepOffsets(3.0, -1.0);
        assertEquals(new VillagerMover.StepOffset(1, 0), eastFirst.get(0));
        assertEquals(new VillagerMover.StepOffset(0, -1), eastFirst.get(1));
        assertEquals(4, eastFirst.size());

        List<VillagerMover.StepOffset> southFirst = VillagerMover.candidateStepOffsets(-0.5, 4.0);
        assertEquals(new VillagerMover.StepOffset(0, 1), southFirst.get(0));
        assertEquals(new VillagerMover.StepOffset(-1, 0), southFirst.get(1));
        assertEquals(4, southFirst.size());
    }

    @Test
    void shouldProactivelyPillarWhenTargetIsAboveAndNear() {
        assertTrue(VillagerMover.shouldProactivelyPillar(2.0, 2.0, 4.5, 0));
        assertFalse(VillagerMover.shouldProactivelyPillar(0.5, 2.0, 4.5, 0));
        assertFalse(VillagerMover.shouldProactivelyPillar(2.0, 8.0, 4.5, 0));
        assertFalse(VillagerMover.shouldProactivelyPillar(2.0, 2.0, 4.5, 1));
    }

    @Test
    void isDropRequiringBridgeDetectsTwoBlockDrop() {
        assertTrue(VillagerMover.isDropRequiringBridge(true, true));
        assertFalse(VillagerMover.isDropRequiringBridge(true, false));
        assertFalse(VillagerMover.isDropRequiringBridge(false, true));
        assertFalse(VillagerMover.isDropRequiringBridge(false, false));
    }

    @Test
    void shouldEscalateToFallbackWhenBaritoneStallsOrRepeatsFailure() {
        assertFalse(VillagerMover.shouldEscalateToFallback(0, 0, 0, 0));
        assertFalse(VillagerMover.shouldEscalateToFallback(1, 5, 10, 0));
        assertTrue(VillagerMover.shouldEscalateToFallback(2, 0, 0, 0));
        assertTrue(VillagerMover.shouldEscalateToFallback(0, 10, 0, 0));
        assertTrue(VillagerMover.shouldEscalateToFallback(0, 0, 18, 0));
        // 冷卻期間不重複觸發
        assertFalse(VillagerMover.shouldEscalateToFallback(3, 20, 30, 1));
    }
}
