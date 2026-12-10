package com.magmaguy.magmacore.seasonal;

import java.util.Locale;

/** What a server wants for a season or a seasonal package. */
public enum SeasonMode {
    /** Follow the calendar: on during the season, hidden outside it. */
    AUTO,
    /** On all year. */
    ALWAYS,
    /** Off all year, even during the season. */
    NEVER;

    /** @return the mode named by {@code value} (case-insensitive), or null when it names none */
    public static SeasonMode parse(Object value) {
        if (value == null) return null;
        String text = value.toString().trim().toUpperCase(Locale.ROOT);
        // YAML reads bare true/false as booleans; treat them as ALWAYS/NEVER rather than rejecting them.
        if (text.equals("TRUE") || text.equals("ON")) return ALWAYS;
        if (text.equals("FALSE") || text.equals("OFF")) return NEVER;
        for (SeasonMode mode : values()) {
            if (mode.name().equals(text)) return mode;
        }
        return null;
    }
}
