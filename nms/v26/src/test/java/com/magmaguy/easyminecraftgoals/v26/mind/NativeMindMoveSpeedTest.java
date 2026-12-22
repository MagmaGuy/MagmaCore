package com.magmaguy.easyminecraftgoals.v26.mind;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The speed rules live in nms/mind-shared; this adapter compiles that source, so its tests cover it. */
class NativeMindMoveSpeedTest {
    @Test
    void aSpeedOfZeroStandsStill() {
        assertTrue(NativeMindActuator.standsStill(0.0D));
        assertTrue(NativeMindActuator.standsStill(-0.0D));
        assertFalse(NativeMindActuator.standsStill(0.01D));
    }

    @Test
    void aNegativeOrEndlessSpeedIsStillAnError() {
        for (double speed : new double[]{-1.0D, Double.NaN, Double.POSITIVE_INFINITY})
            assertThrows(IllegalArgumentException.class, () -> NativeMindActuator.standsStill(speed));
    }
}
