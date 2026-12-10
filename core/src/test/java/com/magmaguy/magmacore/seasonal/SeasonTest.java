package com.magmaguy.magmacore.seasonal;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.MonthDay;

import static org.junit.jupiter.api.Assertions.*;

class SeasonTest {
    private static final Season XMAS = Seasons.CHRISTMAS;

    @Test
    void christmasRunsFromDecemberFirstThroughJanuaryFirst() {
        assertFalse(XMAS.contains(LocalDate.of(2026, 11, 30)));
        assertTrue(XMAS.contains(LocalDate.of(2026, 12, 1)));
        assertTrue(XMAS.contains(LocalDate.of(2026, 12, 25)));
        assertTrue(XMAS.contains(LocalDate.of(2026, 12, 31)));
        assertTrue(XMAS.contains(LocalDate.of(2027, 1, 1)));
        assertFalse(XMAS.contains(LocalDate.of(2027, 1, 2)));
        assertFalse(XMAS.contains(LocalDate.of(2027, 7, 1)));
    }

    @Test
    void windowInsideOneYear() {
        Season halloween = new Season("halloween", "Halloween", MonthDay.of(10, 15), MonthDay.of(11, 1));
        assertFalse(halloween.contains(LocalDate.of(2026, 10, 14)));
        assertTrue(halloween.contains(LocalDate.of(2026, 10, 15)));
        assertTrue(halloween.contains(LocalDate.of(2026, 11, 1)));
        assertFalse(halloween.contains(LocalDate.of(2026, 11, 2)));
    }

    @Test
    void describesDates() {
        assertEquals("Dec 1 - Jan 1", XMAS.describeDates());
        assertSame(XMAS, Seasons.byId(" Christmas "));
        assertNull(Seasons.byId("easter"));
    }
}
