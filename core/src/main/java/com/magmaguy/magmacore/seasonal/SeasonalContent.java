package com.magmaguy.magmacore.seasonal;

import com.magmaguy.magmacore.nightbreak.AbstractNightbreakContentPackage;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Seasonal content for one plugin: which of its packages belong to a season, whether each is on today, and a
 * callback when that changes.
 * <p>
 * Usage: after the plugin creates its content packages, call {@link #registerPackage} for each seasonal one; in
 * the plugin's sync start-up call {@link #addChangeListener} and {@link #start}; ask {@link #isPackageActive} wherever
 * the content would be shown or used. The settings live in {@code plugins/<Plugin>/seasonal.yml}. While running, the
 * file and the date are checked every {@link #CHECK_INTERVAL_TICKS} ticks, so midnight on a season boundary and
 * admin edits take effect without a restart. {@link com.magmaguy.magmacore.MagmaCore#shutdown} stops it.
 */
public final class SeasonalContent {
    /** JVM-wide test date (yyyy-mm-dd), used when a plugin's seasonal.yml sets none. */
    public static final String TEST_DATE_PROPERTY = "nightbreak.seasonal.date";
    public static final long CHECK_INTERVAL_TICKS = 20L * 20L;

    private static final Map<String, SeasonalContent> INSTANCES = new ConcurrentHashMap<>();

    private final JavaPlugin plugin;
    private final File file;
    private final Map<String, String> registeredPackages = new LinkedHashMap<>();
    private final List<Runnable> changeListeners = new CopyOnWriteArrayList<>();
    private volatile SeasonalSettings settings = SeasonalSettings.defaults();
    private volatile Clock clock = Clock.systemDefaultZone();
    private long loadedLastModified = Long.MIN_VALUE;
    private Map<String, Boolean> lastStates = Map.of();
    private BukkitTask task;

    private SeasonalContent(JavaPlugin plugin, File file) {
        this.plugin = plugin;
        this.file = file;
        reload();
    }

    /** The plugin's seasonal content, created and read from its seasonal.yml on first use. */
    public static SeasonalContent of(JavaPlugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        return INSTANCES.computeIfAbsent(plugin.getName(),
                ignored -> new SeasonalContent(plugin, new File(plugin.getDataFolder(), SeasonalFile.FILE_NAME)));
    }

    /** Stops the checks and forgets the plugin's registrations; the next {@link #of} reads the file again. */
    public static void shutdown(JavaPlugin plugin) {
        if (plugin == null) return;
        SeasonalContent content = INSTANCES.remove(plugin.getName());
        if (content != null) content.stop();
    }

    /**
     * Declares a seasonal package. {@code packageKey} is the name admins use in seasonal.yml (the package's
     * content_packages file name without .yml). A null or blank season does nothing.
     */
    public synchronized void registerPackage(String packageKey, String seasonId) {
        if (packageKey == null || packageKey.isBlank() || seasonId == null || seasonId.isBlank()) return;
        String key = packageKey.toLowerCase(Locale.ROOT);
        String season = seasonId.toLowerCase(Locale.ROOT);
        if (season.equals(registeredPackages.put(key, season))) return;
        if (Seasons.byId(season) == null)
            Logger.warn(plugin.getName() + " package " + packageKey + " names unknown season \"" + seasonId + "\"; it stays on all year.");
        writeMissingDefaults();
    }

    /** Registers every package whose {@link AbstractNightbreakContentPackage#getSeasonId()} is set. */
    public void registerPackages(Collection<? extends AbstractNightbreakContentPackage> packages) {
        if (packages == null) return;
        for (AbstractNightbreakContentPackage contentPackage : packages) {
            if (contentPackage.getSeasonId() != null)
                registerPackage(contentPackage.getSeasonalKey(), contentPackage.getSeasonId());
        }
    }

    /**
     * True unless the package declares a season and is off today. Uses the package's own season even if it was
     * never registered.
     */
    public boolean isPackageActive(AbstractNightbreakContentPackage contentPackage) {
        if (contentPackage == null || contentPackage.getSeasonId() == null) return true;
        return settings.isPackageActive(contentPackage.getSeasonalKey(), contentPackage.getSeasonId(), today());
    }

    public synchronized String seasonOf(String packageKey) {
        return packageKey == null ? null : registeredPackages.get(packageKey.toLowerCase(Locale.ROOT));
    }

    public synchronized boolean isSeasonal(String packageKey) {
        return seasonOf(packageKey) != null;
    }

    /** True unless the package is seasonal and off today. Packages never registered are always on. */
    public boolean isPackageActive(String packageKey) {
        String seasonId = seasonOf(packageKey);
        return settings.isPackageActive(packageKey, seasonId, today());
    }

    public boolean isSeasonActive(String seasonId) {
        return settings.isSeasonActive(seasonId, today());
    }

    public SeasonalSettings getSettings() {
        return settings;
    }

    /** Runs on the main thread each time a registered package turns on or off. */
    public void addChangeListener(Runnable listener) {
        if (listener != null) changeListeners.add(listener);
    }

    /** Starts the periodic check. Call from the main thread once the plugin is enabled. Repeated calls do nothing. */
    public synchronized void start() {
        if (task != null) return;
        lastStates = currentStates();
        logStates("Seasonal content: ");
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::check, CHECK_INTERVAL_TICKS, CHECK_INTERVAL_TICKS);
    }

    private synchronized void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        changeListeners.clear();
    }

    /** Re-reads seasonal.yml when it changed, then fires the listeners if any package turned on or off. */
    public void check() {
        Map<String, Boolean> before;
        Map<String, Boolean> after;
        synchronized (this) {
            if (file.lastModified() != loadedLastModified) reload();
            before = lastStates;
            after = currentStates();
            if (after.equals(before)) return;
            lastStates = after;
        }
        for (Map.Entry<String, Boolean> entry : after.entrySet()) {
            if (!entry.getValue().equals(before.get(entry.getKey())))
                Logger.info(plugin.getName() + " seasonal package " + entry.getKey() + " is now "
                        + (entry.getValue() ? "ON" : "OFF (hidden until its season)") + ".");
        }
        for (Runnable listener : changeListeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                Logger.warn("A seasonal content listener for " + plugin.getName() + " failed: " + e.getMessage(), true);
            }
        }
    }

    private Map<String, Boolean> currentStates() {
        Map<String, Boolean> states = new LinkedHashMap<>();
        LocalDate today = today();
        SeasonalSettings current = settings;
        for (Map.Entry<String, String> entry : registeredPackages.entrySet())
            states.put(entry.getKey(), current.isPackageActive(entry.getKey(), entry.getValue(), today));
        return states;
    }

    private void logStates(String prefix) {
        if (lastStates.isEmpty()) return;
        List<String> parts = new ArrayList<>();
        lastStates.forEach((key, on) -> parts.add(key + "=" + (on ? "on" : "off")));
        LocalDate testDate = settings.testDate();
        Logger.info(prefix + String.join(", ", parts) + (testDate != null ? " (test date " + testDate + ")" : ""));
    }

    /**
     * Reads seasonal.yml. The modification time is taken first, so a file saved again while it is read is read once
     * more on the next check. A file that does not parse keeps the last good settings (the defaults at start-up) and
     * is warned about once per edit.
     */
    private synchronized void reload() {
        long modified = file.lastModified();
        YamlConfiguration yaml;
        try {
            yaml = SeasonalFile.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            loadedLastModified = modified;
            Logger.warn(plugin.getName() + " could not read " + file.getPath() + "; seasonal content keeps the settings last"
                    + " read (AUTO for everything if none were), and the file is left as it is. Fix the file (YAML uses"
                    + " spaces, not tabs). " + firstLine(e));
            return;
        }
        List<String> warnings = new ArrayList<>();
        settings = SeasonalFile.read(yaml, warnings);
        for (String warning : warnings) Logger.warn(plugin.getName() + " " + SeasonalFile.FILE_NAME + ": " + warning);
        loadedLastModified = modified;
    }

    private void writeMissingDefaults() {
        try {
            SeasonalFile.WriteResult result = SeasonalFile.writeMissingDefaults(file, plugin.getName(), registeredPackages);
            // Read back what is on disk now, including any admin edit the save carried over.
            if (result == SeasonalFile.WriteResult.WRITTEN) reload();
        } catch (IOException e) {
            Logger.warn("Could not write " + file + ": " + e.getMessage());
        }
    }

    private static String firstLine(Exception e) {
        String message = e.getMessage();
        if (message == null) return e.getClass().getSimpleName();
        int newline = message.indexOf('\n');
        return (newline < 0 ? message : message.substring(0, newline)).trim();
    }

    /** The real date in the server's zone (the test date, if any, is applied by the settings). */
    public LocalDate today() {
        return LocalDate.now(clock);
    }

    /** Tests only. */
    void setClock(Clock clock) {
        this.clock = clock;
    }
}
