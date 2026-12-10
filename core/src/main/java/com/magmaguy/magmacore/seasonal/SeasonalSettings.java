package com.magmaguy.magmacore.seasonal;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One plugin's seasonal settings as read from its seasonal.yml: the seasons (built-in, possibly with moved dates),
 * a mode per season, a mode per package, and an optional test date. Immutable; no Bukkit types, so the rules are
 * unit-testable.
 * <p>
 * A package is active when:
 * <ol>
 *     <li>its own mode is ALWAYS (on) or NEVER (off), else</li>
 *     <li>its season's mode is ALWAYS (on) or NEVER (off), else (both AUTO)</li>
 *     <li>today (or the test date) is inside the season.</li>
 * </ol>
 * A package whose season is unknown is always active: an unknown season never hides content.
 */
public final class SeasonalSettings {
    private final Map<String, Season> seasons;
    private final Map<String, SeasonMode> seasonModes;
    private final Map<String, SeasonMode> packageModes;
    private final LocalDate testDate;

    public SeasonalSettings(Map<String, Season> seasons,
                            Map<String, SeasonMode> seasonModes,
                            Map<String, SeasonMode> packageModes,
                            LocalDate testDate) {
        this.seasons = Collections.unmodifiableMap(new LinkedHashMap<>(seasons));
        this.seasonModes = Collections.unmodifiableMap(lowerKeys(seasonModes));
        this.packageModes = Collections.unmodifiableMap(lowerKeys(packageModes));
        this.testDate = testDate;
    }

    /** Built-in seasons, everything AUTO, no test date. */
    public static SeasonalSettings defaults() {
        Map<String, Season> seasons = new LinkedHashMap<>();
        for (Season season : Seasons.BUILT_IN) seasons.put(season.id(), season);
        return new SeasonalSettings(seasons, Map.of(), Map.of(), null);
    }

    private static Map<String, SeasonMode> lowerKeys(Map<String, SeasonMode> source) {
        Map<String, SeasonMode> result = new LinkedHashMap<>();
        if (source == null) return result;
        source.forEach((key, mode) -> {
            if (key != null && mode != null) result.put(key.toLowerCase(Locale.ROOT), mode);
        });
        return result;
    }

    public Season season(String seasonId) {
        return seasonId == null ? null : seasons.get(seasonId.toLowerCase(Locale.ROOT));
    }

    public Map<String, Season> seasons() {
        return seasons;
    }

    public SeasonMode seasonMode(String seasonId) {
        return seasonId == null ? SeasonMode.AUTO : seasonModes.getOrDefault(seasonId.toLowerCase(Locale.ROOT), SeasonMode.AUTO);
    }

    public SeasonMode packageMode(String packageKey) {
        return packageKey == null ? SeasonMode.AUTO : packageModes.getOrDefault(packageKey.toLowerCase(Locale.ROOT), SeasonMode.AUTO);
    }

    public LocalDate testDate() {
        return testDate;
    }

    /** The date the calendar rules use: the test date when one is set, otherwise {@code today}. */
    public LocalDate effectiveDate(LocalDate today) {
        return testDate != null ? testDate : today;
    }

    /** Whether the season is on, ignoring package overrides. Unknown seasons are on. */
    public boolean isSeasonActive(String seasonId, LocalDate today) {
        Season season = season(seasonId);
        if (season == null) return true;
        return switch (seasonMode(seasonId)) {
            case ALWAYS -> true;
            case NEVER -> false;
            case AUTO -> season.contains(effectiveDate(today));
        };
    }

    /** Whether a package that belongs to {@code seasonId} is on. A null season means not seasonal: always on. */
    public boolean isPackageActive(String packageKey, String seasonId, LocalDate today) {
        if (seasonId == null || seasonId.isBlank()) return true;
        return switch (packageMode(packageKey)) {
            case ALWAYS -> true;
            case NEVER -> false;
            case AUTO -> isSeasonActive(seasonId, today);
        };
    }
}
