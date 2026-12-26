package com.avery.avillager.actions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LineOfSightCheckerTest {

    @Test
    void computesCardinalYawAndPitch() {
        float[] south = LineOfSightChecker.computeYawPitch(0, 64, 0, 0, 64, 5);
        assertEquals(0.0f, south[0], 0.01f);
        assertEquals(0.0f, south[1], 0.01f);

        float[] east = LineOfSightChecker.computeYawPitch(0, 64, 0, 5, 64, 0);
        assertEquals(-90.0f, east[0], 0.01f);
        assertEquals(0.0f, east[1], 0.01f);

        float[] up = LineOfSightChecker.computeYawPitch(0, 64, 0, 0, 69, 5);
        assertEquals(-45.0f, up[1], 0.01f);

        float[] down = LineOfSightChecker.computeYawPitch(0, 64, 0, 0, 59, 5);
        assertEquals(45.0f, down[1], 0.01f);
    }

    @Test
    void checksLookConeTolerance() {
        assertTrue(LineOfSightChecker.isWithinLookCone(0f, 0f, 0, 64, 0, 0.5, 64, 5, 20.0));
        assertFalse(LineOfSightChecker.isWithinLookCone(180f, 0f, 0, 64, 0, 0, 64, 5, 25.0));
    }

    @Test
    void computesNormalizedHorizontalVelocity() {
        double[] vel = BotNavigator.computeHorizontalVelocity(3.0, 4.0, 1.0);
        assertEquals(0.144, vel[0], 0.001);
        assertEquals(0.192, vel[1], 0.001);

        double[] zero = BotNavigator.computeHorizontalVelocity(0.0, 0.0, 1.0);
        assertEquals(0.0, zero[0], 1e-6);
        assertEquals(0.0, zero[1], 1e-6);
    }
}
