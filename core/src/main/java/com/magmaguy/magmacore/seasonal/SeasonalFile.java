package com.magmaguy.magmacore.seasonal;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads and fills in a plugin's seasonal.yml. The file lives in the plugin's own folder, which no content download
 * writes to, so an admin's choices survive every package update.
 */
public final class SeasonalFile {
    public static final String FILE_NAME = "seasonal.yml";

    private SeasonalFile() {
    }

    /** What {@link #writeMissingDefaults} did. */
    public enum WriteResult { UNCHANGED, WRITTEN, UNREADABLE }

    /**
     * Loads the file strictly. A missing file reads as empty; a file that does not parse throws, unlike
     * {@link YamlConfiguration#loadConfiguration(File)}, which would hand back an empty configuration and so turn an
     * admin's typo into "every setting is AUTO".
     */
    public static YamlConfiguration load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        if (file.exists()) yaml.load(file);
        return yaml;
    }

    /**
     * Adds missing defaults to the file and saves it. A file that does not parse is left exactly as it is, so a typo
     * never costs the admin their settings.
     */
    public static WriteResult writeMissingDefaults(File file, String pluginName, Map<String, String> registeredPackages)
            throws IOException {
        YamlConfiguration yaml;
        try {
            yaml = load(file);
        } catch (InvalidConfigurationException e) {
            return WriteResult.UNREADABLE;
        }
        if (!fillDefaults(yaml, pluginName, registeredPackages)) return WriteResult.UNCHANGED;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        yaml.save(file);
        return WriteResult.WRITTEN;
    }

    /** Reads the settings; problems are added to {@code warnings} and the default is used for that entry. */
    public static SeasonalSettings read(YamlConfiguration yaml, List<String> warnings) {
        Map<String, Season> seasons = new LinkedHashMap<>();
        Map<String, SeasonMode> seasonModes = new LinkedHashMap<>();
        if (yaml.isSet("seasons") && !yaml.isConfigurationSection("seasons"))
            warnings.add("seasons \"" + yaml.get("seasons") + "\" is not a list of seasons (write it as seasons: christmas: ALWAYS); using AUTO for every season.");
        for (Season builtIn : Seasons.BUILT_IN) {
            Season season = builtIn;
            String path = "seasons." + builtIn.id();
            ConfigurationSection section = yaml.getConfigurationSection(path);
            if (section == null && yaml.isSet(path)) {
                // Shorthand: "christmas: ALWAYS" sets the mode and keeps the built-in dates.
                SeasonMode mode = SeasonMode.parse(yaml.get(path));
                if (mode != null) seasonModes.put(builtIn.id(), mode);
                else warnings.add(path + " \"" + yaml.get(path) + "\" is not AUTO, ALWAYS or NEVER; using AUTO.");
            }
            if (section != null) {
                SeasonMode mode = SeasonMode.parse(section.get("mode"));
                if (section.contains("mode") && mode == null)
                    warnings.add("seasons." + builtIn.id() + ".mode \"" + section.get("mode") + "\" is not AUTO, ALWAYS or NEVER; using AUTO.");
                if (mode != null) seasonModes.put(builtIn.id(), mode);
                MonthDay start = parseMonthDay(section.get("start"), builtIn.start(), "seasons." + builtIn.id() + ".start", warnings);
                MonthDay end = parseMonthDay(section.get("end"), builtIn.end(), "seasons." + builtIn.id() + ".end", warnings);
                season = builtIn.withDates(start, end);
            }
            seasons.put(season.id(), season);
        }

        Map<String, SeasonMode> packageModes = new LinkedHashMap<>();
        ConfigurationSection packages = yaml.getConfigurationSection("packages");
        if (packages == null && yaml.isSet("packages"))
            warnings.add("packages \"" + yaml.get("packages") + "\" is not a list of packages (write it as packages: <package>: ALWAYS); using AUTO for every package.");
        if (packages != null) {
            for (String key : packages.getKeys(false)) {
                SeasonMode mode = SeasonMode.parse(packages.get(key));
                if (mode == null) {
                    warnings.add("packages." + key + " \"" + packages.get(key) + "\" is not AUTO, ALWAYS or NEVER; using AUTO.");
                    continue;
                }
                packageModes.put(key, mode);
            }
        }

        LocalDate testDate = parseDate(yaml.get("testDate"), "testDate", warnings);
        if (testDate == null) testDate = parseDate(System.getProperty(SeasonalContent.TEST_DATE_PROPERTY), "-D" + SeasonalContent.TEST_DATE_PROPERTY, warnings);
        return new SeasonalSettings(seasons, seasonModes, packageModes, testDate);
    }

    /**
     * Adds missing entries: the header, every built-in season and every registered package (as AUTO). Existing values
     * are never changed.
     *
     * @return true when something was added and the file should be saved
     */
    public static boolean fillDefaults(YamlConfiguration yaml, String pluginName, Map<String, String> registeredPackages) {
        boolean changed = false;
        if (yaml.options().getHeader().isEmpty()) {
            yaml.options().setHeader(List.of(
                    "Seasonal content for " + pluginName + ".",
                    "Seasonal packages are used only during their season. Outside it they stay installed but are",
                    "hidden from players, and they come back by themselves when the season starts again.",
                    "Modes: AUTO follows the calendar, ALWAYS keeps the content on all year, NEVER keeps it off.",
                    "Edits here apply within a minute, without a reload. Content downloads never touch this file."));
            changed = true;
        }
        // A scalar at "seasons" is the admin's (invalid) value: warned about in read(), never replaced here.
        boolean seasonsWritable = !yaml.isSet("seasons") || yaml.isConfigurationSection("seasons");
        for (Season season : Seasons.BUILT_IN) {
            if (!seasonsWritable) break;
            String path = "seasons." + season.id();
            // A scalar ("christmas: ALWAYS") is the admin's shorthand; leave it alone rather than replace it.
            if (yaml.isSet(path) && !yaml.isConfigurationSection(path)) continue;
            if (!yaml.contains(path + ".mode")) {
                yaml.set(path + ".mode", SeasonMode.AUTO.name());
                yaml.setComments(path + ".mode", List.of(season.displayName() + ": AUTO, ALWAYS or NEVER for every " + season.displayName() + " package."));
                changed = true;
            }
            if (!yaml.contains(path + ".start")) {
                yaml.set(path + ".start", formatMonthDay(season.start()));
                yaml.setComments(path + ".start", List.of("First and last day (month-day, both included, server local date)."));
                changed = true;
            }
            if (!yaml.contains(path + ".end")) {
                yaml.set(path + ".end", formatMonthDay(season.end()));
                changed = true;
            }
        }
        boolean packagesWritable = !yaml.isSet("packages") || yaml.isConfigurationSection("packages");
        for (Map.Entry<String, String> entry : registeredPackages.entrySet()) {
            if (!packagesWritable) break;
            String path = "packages." + entry.getKey();
            if (yaml.contains(path)) continue;
            yaml.set(path, SeasonMode.AUTO.name());
            Season season = Seasons.byId(entry.getValue());
            yaml.setComments(path, List.of((season != null ? season.displayName() : entry.getValue())
                    + " package. AUTO uses the season's mode; ALWAYS or NEVER override it for this package only."));
            changed = true;
        }
        if (!yaml.contains("testDate")) {
            yaml.set("testDate", "");
            yaml.setComments("testDate", List.of("Testing only: pretend today is this date (yyyy-mm-dd). Leave empty for the real date."));
            changed = true;
        }
        return changed;
    }

    static String formatMonthDay(MonthDay day) {
        return String.format(Locale.ROOT, "%02d-%02d", day.getMonthValue(), day.getDayOfMonth());
    }

    static MonthDay parseMonthDay(Object value, MonthDay fallback, String path, List<String> warnings) {
        if (value == null || value.toString().isBlank()) return fallback;
        String text = value.toString().trim();
        try {
            return MonthDay.parse(text.startsWith("--") ? text : "--" + text);
        } catch (DateTimeParseException e) {
            warnings.add(path + " \"" + text + "\" is not a month-day like 12-01; using " + formatMonthDay(fallback) + ".");
            return fallback;
        }
    }

    static LocalDate parseDate(Object value, String path, List<String> warnings) {
        if (value == null || value.toString().isBlank()) return null;
        // YAML reads an unquoted 2026-12-24 as a timestamp at UTC midnight.
        if (value instanceof java.util.Date date) return date.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate();
        String text = value.toString().trim();
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            warnings.add(path + " \"" + text + "\" is not a date like 2026-12-24; ignoring it.");
            return null;
        }
    }
}
