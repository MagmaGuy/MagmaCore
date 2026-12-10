package com.magmaguy.magmacore.seasonal;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SeasonalSettingsTest {
    private static final LocalDate IN = LocalDate.of(2026, 12, 15);
    private static final LocalDate OUT = LocalDate.of(2027, 3, 1);

    private static SeasonalSettings settings(Map<String, SeasonMode> seasonModes, Map<String, SeasonMode> packageModes, LocalDate testDate) {
        return new SeasonalSettings(SeasonalSettings.defaults().seasons(), seasonModes, packageModes, testDate);
    }

    @Test
    void autoFollowsTheCalendar() {
        SeasonalSettings s = SeasonalSettings.defaults();
        assertTrue(s.isPackageActive("wooden_chest_christmas", "christmas", IN));
        assertFalse(s.isPackageActive("wooden_chest_christmas", "christmas", OUT));
    }

    @Test
    void notSeasonalOrUnknownSeasonIsAlwaysOn() {
        SeasonalSettings s = SeasonalSettings.defaults();
        assertTrue(s.isPackageActive("wooden_chest", null, OUT));
        assertTrue(s.isPackageActive("x", "easter", OUT));
    }

    @Test
    void seasonOverride() {
        assertTrue(settings(Map.of("christmas", SeasonMode.ALWAYS), Map.of(), null).isPackageActive("p", "christmas", OUT));
        assertFalse(settings(Map.of("christmas", SeasonMode.NEVER), Map.of(), null).isPackageActive("p", "christmas", IN));
    }

    @Test
    void packageOverrideWinsOverTheSeason() {
        SeasonalSettings s = settings(Map.of("christmas", SeasonMode.NEVER), Map.of("Wooden_Chest_Christmas", SeasonMode.ALWAYS), null);
        assertTrue(s.isPackageActive("wooden_chest_christmas", "christmas", IN));
        assertFalse(s.isPackageActive("angelic_chest_christmas", "christmas", IN));
        SeasonalSettings never = settings(Map.of(), Map.of("p", SeasonMode.NEVER), null);
        assertFalse(never.isPackageActive("p", "christmas", IN));
    }

    @Test
    void testDateReplacesToday() {
        assertTrue(settings(Map.of(), Map.of(), IN).isPackageActive("p", "christmas", OUT));
        assertFalse(settings(Map.of(), Map.of(), OUT).isPackageActive("p", "christmas", IN));
    }

    @Test
    void modeParsing() {
        assertEquals(SeasonMode.ALWAYS, SeasonMode.parse(" always "));
        assertEquals(SeasonMode.ALWAYS, SeasonMode.parse(true));
        assertEquals(SeasonMode.NEVER, SeasonMode.parse(false));
        assertEquals(SeasonMode.AUTO, SeasonMode.parse("auto"));
        assertNull(SeasonMode.parse("sometimes"));
        assertNull(SeasonMode.parse(null));
    }
}
