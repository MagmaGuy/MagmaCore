package com.magmaguy.magmacore.seasonal;

import java.time.Month;
import java.time.MonthDay;
import java.util.List;
import java.util.Locale;

/**
 * The seasons Nightbreak content can declare. A new season is one line in {@link #BUILT_IN}; servers can move its
 * dates in each plugin's seasonal.yml.
 */
public final class Seasons {
    public static final Season CHRISTMAS = new Season("christmas", "Christmas",
            MonthDay.of(Month.DECEMBER, 1), MonthDay.of(Month.JANUARY, 1));

    public static final List<Season> BUILT_IN = List.of(
            CHRISTMAS);

    private Seasons() {
    }

    /** @return the built-in season with this id (case-insensitive), or null */
    public static Season byId(String id) {
        if (id == null) return null;
        String key = id.trim().toLowerCase(Locale.ROOT);
        for (Season season : BUILT_IN) {
            if (season.id().equals(key)) return season;
        }
        return null;
    }
}
