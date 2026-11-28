package com.magmaguy.easyminecraftgoals.internal;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FinitePositionTest {
    @Test
    void finiteLocationsPass() {
        assertTrue(FinitePosition.isFinite(new Location(null, 0, 0, 0)));
        assertTrue(FinitePosition.isFinite(new Location(null, -551.5, 67, -3.5, 90F, -10F)));
    }

    @Test
    void nullAndNonFiniteLocationsFail() {
        assertFalse(FinitePosition.isFinite(null));
        assertFalse(FinitePosition.isFinite(new Location(null, Double.NaN, Double.NaN, Double.NaN)));
        assertFalse(FinitePosition.isFinite(new Location(null, 0, Double.POSITIVE_INFINITY, 0)));
        assertFalse(FinitePosition.isFinite(new Location(null, 0, 0, Double.NEGATIVE_INFINITY)));
        assertFalse(FinitePosition.isFinite(new Location(null, 0, 0, 0, Float.NaN, 0F)));
        assertFalse(FinitePosition.isFinite(new Location(null, 0, 0, 0, 0F, Float.POSITIVE_INFINITY)));
    }
}
