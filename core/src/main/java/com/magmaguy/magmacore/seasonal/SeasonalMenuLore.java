package com.magmaguy.magmacore.seasonal;

import java.time.LocalDate;
import java.util.List;

/** The setup-menu lines that say whether a seasonal package is on and why. */
public final class SeasonalMenuLore {
    private SeasonalMenuLore() {
    }

    public static List<String> lines(SeasonalContent content, String packageKey) {
        if (content == null) return List.of();
        String seasonId = content.seasonOf(packageKey);
        if (seasonId == null) return List.of();
        return lines(content.getSettings(), packageKey, seasonId, content.today());
    }

    public static List<String> lines(SeasonalSettings settings, String packageKey, String seasonId, LocalDate today) {
        Season season = settings.season(seasonId);
        if (season == null) return List.of();
        String header = "&bSeasonal: " + season.displayName() + " (" + season.describeDates() + ")";
        SeasonMode packageMode = settings.packageMode(packageKey);
        SeasonMode mode = packageMode != SeasonMode.AUTO ? packageMode : settings.seasonMode(seasonId);
        return switch (mode) {
            case ALWAYS -> List.of(header, "&aSet to ALWAYS in seasonal.yml: on all year.");
            case NEVER -> List.of(header, "&cSet to NEVER in seasonal.yml: off all year.");
            case AUTO -> settings.isPackageActive(packageKey, seasonId, today)
                    ? List.of(header, "&aIn season: shown to players.")
                    : List.of(header, "&7Out of season: kept, but hidden from players.",
                    "&7Set it to ALWAYS in seasonal.yml to keep it on.");
        };
    }
}
