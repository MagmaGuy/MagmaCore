package com.magmaguy.magmacore.menus;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class MenuNumberInputTest {
    @Test void firstDigitReplacesAndPrecisionIsExplicit() {
        var pad = new MenuNumberInput(BigDecimal.valueOf(75), BigDecimal.valueOf(1000), 2);
        for (String key : new String[]{"1","2",".","5","0"}) assertTrue(pad.press(key));
        assertEquals("12.50", pad.display());
        assertFalse(pad.press("1"));
        assertFalse(pad.press("."));
        assertEquals(new BigDecimal("12.50"), pad.amount());
        assertTrue(pad.press("del"));
        assertEquals("12.5", pad.display());
        pad.press("clear");
        pad.press(".");
        pad.press("7");
        assertEquals("0.7", pad.display());
    }

    @Test void adjustmentsNeverExceedTheAllowedQuantity() {
        var pad = new MenuNumberInput(BigDecimal.valueOf(4), BigDecimal.TEN, 0);
        assertFalse(pad.press("."));
        assertFalse(pad.press("+10"));
        assertTrue(pad.press("+1"));
        assertEquals("5", pad.display());
        assertTrue(pad.press("-10"));
        assertEquals("0", pad.display());
        pad.press("1");
        assertFalse(pad.press("1"));
        assertEquals("1", pad.display());
    }
}
