package com.magmaguy.magmacore.seasonal;

import java.time.LocalDate;
import java.time.MonthDay;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Objects;

/**
 * A yearly window, both ends inclusive, in the server's local date. A window whose end comes before its start
 * wraps over New Year (Christmas: December 1 through January 1).
 */
public record Season(String id, String displayName, MonthDay start, MonthDay end) {
    public Season {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
    }

    public boolean contains(LocalDate date) {
        MonthDay day = MonthDay.from(date);
        if (!start.isAfter(end)) return !day.isBefore(start) && !day.isAfter(end);
        return !day.isBefore(start) || !day.isAfter(end);
    }

    public Season withDates(MonthDay newStart, MonthDay newEnd) {
        return new Season(id, displayName, newStart, newEnd);
    }

    /** For example "Dec 1 - Jan 1". */
    public String describeDates() {
        return describe(start) + " - " + describe(end);
    }

    private static String describe(MonthDay day) {
        return day.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + day.getDayOfMonth();
    }
}
