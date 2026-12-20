package com.magmaguy.magmacore.util;

import com.magmaguy.magmacore.MagmaCore;
import com.magmaguy.magmacore.nightbreak.NightbreakAccount;
import com.magmaguy.magmacore.nightbreak.NightbreakPluginUpdater;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.ConcurrentHashMap;

public class VersionChecker {
    private static final long UPDATE_REFRESH_INTERVAL_TICKS = 20L * 60L * 60L;
    private static final long INITIAL_UPDATE_REFRESH_DELAY_TICKS = 20L * 60L * 5L;
    private static final long BOOT_STAGGER_MAX_TICKS = 20L * 60L * 2L;
    private static final int SPIGOT_FALLBACK_TIMEOUT_MS = 3000;
    // One hourly timer per plugin and resource. A plugin reload cancels its tasks, so a cancelled
    // entry is replaced on the next enable instead of blocking the check until a restart.
    private static final Map<String, BukkitTask> SCHEDULED_VERSION_CHECKS = new ConcurrentHashMap<>();
    // Remembers the last outcome logged per version-check task so the hourly re-check
    // doesn't re-print the same "you are running the latest version" lines every hour.
    private static final ConcurrentHashMap<String, String> LAST_LOGGED_STATE = new ConcurrentHashMap<>();
    private static boolean pluginIsUpToDate = true;
    private static volatile ServerVersion cachedServerVersion;

    private record ServerVersion(Server server, int major, int minor) {}

    private VersionChecker() {
    }

    /**
     * Compares a Minecraft version with the current version on the server. Returns true if the version on the server is older.
     * Handles both legacy format (1.21.11) and new year.drop format (26.1).
     *
     * @param majorVersion Target major version to compare (e.g. 21 for 1.21.x, or 26 for 26.x)
     * @param minorVersion Target minor version to compare (e.g. 11 for 1.21.11, or 1 for 26.1)
     * @return Whether the version is under the value to be compared
     */
    public static boolean serverVersionOlderThan(int majorVersion, int minorVersion) {
        Server server = Bukkit.getServer();
        ServerVersion version = cachedServerVersion;
        if (version == null || version.server() != server)
            version = readServerVersion(server);
        return version.major() < majorVersion
                || (version.major() == majorVersion && version.minor() < minorVersion);
    }

    // A server's version is immutable. Identity also keeps replacement test servers independent.
    private static synchronized ServerVersion readServerVersion(Server server) {
        ServerVersion cached = cachedServerVersion;
        if (cached != null && cached.server() == server) return cached;
        String[] splitVersion = server.getBukkitVersion().split("[.]");

        int actualMajorVersion;
        int actualMinorVersion = 0;

        if (splitVersion[0].equals("1")) {
            // Legacy format: 1.MAJOR.MINOR-R0.1-SNAPSHOT (e.g. 1.21.11-R0.1-SNAPSHOT)
            actualMajorVersion = Integer.parseInt(splitVersion[1].split("-")[0]);
            if (splitVersion.length > 2)
                actualMinorVersion = Integer.parseInt(splitVersion[2].split("-")[0]);
        } else {
            // New year.drop format: MAJOR.MINOR-R0.1-SNAPSHOT (e.g. 26.1-R0.1-SNAPSHOT)
            actualMajorVersion = Integer.parseInt(splitVersion[0].split("-")[0]);
            if (splitVersion.length > 1)
                actualMinorVersion = Integer.parseInt(splitVersion[1].split("-")[0]);
        }

        ServerVersion version = new ServerVersion(server, actualMajorVersion, actualMinorVersion);
        cachedServerVersion = version;
        return version;
    }

    public static void checkPluginVersion(String resourceID) {
        checkPluginVersion(resourceID, VersionCheckerEvents.getDownloadURL());
    }

    public static void checkPluginVersion(String resourceID, String downloadURL) {
        String taskKey = MagmaCore.getInstance().getRequestingPlugin().getName() + ":" + resourceID + ":" + downloadURL;
        synchronized (SCHEDULED_VERSION_CHECKS) {
            BukkitTask scheduled = SCHEDULED_VERSION_CHECKS.get(taskKey);
            if (scheduled != null && !scheduled.isCancelled()) return;
            SCHEDULED_VERSION_CHECKS.put(taskKey, scheduleVersionCheck(taskKey, resourceID, downloadURL));
        }
    }

    /** Cancels the plugin's version checks and forgets them, so its next enable schedules them again. */
    public static void shutdown(JavaPlugin plugin) {
        if (plugin == null) return;
        String keyPrefix = plugin.getName() + ":";
        synchronized (SCHEDULED_VERSION_CHECKS) {
            SCHEDULED_VERSION_CHECKS.entrySet().removeIf(entry -> {
                if (!entry.getKey().startsWith(keyPrefix)) return false;
                entry.getValue().cancel();
                return true;
            });
        }
    }

    private static BukkitTask scheduleVersionCheck(String taskKey, String resourceID, String downloadURL) {
        return Bukkit.getScheduler().runTaskTimerAsynchronously(MagmaCore.getInstance().getRequestingPlugin(), () -> {
            String rawCurrentVersion = MagmaCore.getInstance().getRequestingPlugin().getDescription().getVersion();
            boolean snapshot = rawCurrentVersion.contains("SNAPSHOT");
            String currentVersion = NightbreakPluginUpdater.cleanVersion(rawCurrentVersion);
            String publicVersion = null;
            String versionSource = null;
            String pluginSlug = pluginSlugFromNightbreakUrl(downloadURL);

            if (pluginSlug != null) {
                NightbreakAccount.VersionInfo versionInfo = NightbreakAccount.getPublicPluginVersion(pluginSlug, false);
                if (versionInfo != null && versionInfo.version != null && !versionInfo.version.isBlank()) {
                    publicVersion = versionInfo.version;
                    versionSource = "nightbreak";
                    VersionCheckerEvents.setDownloadURL(downloadPageUrl(pluginSlug));
                }
            }

            if ((publicVersion == null || publicVersion.isBlank()) && resourceID != null && !resourceID.isBlank()) {
                try {
                    publicVersion = VersionChecker.readStringFromURL("https://api.spigotmc.org/legacy/update.php?resource=" + resourceID).trim();
                    versionSource = "spigot";
                } catch (IOException e) {
                    Logger.warn("Couldn't check latest plugin version from Nightbreak or Spigot.");
                    return;
                }
            }

            if (publicVersion == null || publicVersion.isBlank()) {
                Logger.warn("Couldn't check latest plugin version.");
                return;
            }

            boolean upToDate = NightbreakPluginUpdater.compareVersions(publicVersion, currentVersion) <= 0;
            pluginIsUpToDate = upToDate;

            // The version check re-runs hourly. Only announce the outcome the first time
            // and thereafter only when it actually changes (a new release appeared, or
            // the server was updated). Previously every hourly tick re-logged the same
            // three lines for every MagmaGuy plugin, which spammed the console.
            String signature = versionSource + "|" + publicVersion + "|" + rawCurrentVersion + "|" + upToDate;
            if (signature.equals(LAST_LOGGED_STATE.put(taskKey, signature))) return;

            if ("nightbreak".equals(versionSource))
                Logger.info("Latest Nightbreak release is " + publicVersion);
            else
                Logger.info("Nightbreak unavailable; latest Spigot release is " + publicVersion);
            Logger.info("Your version is " + rawCurrentVersion);
            if (!upToDate)
                outOfDateHandler();
            else if (!snapshot)
                Logger.info("You are running the latest version!");
            else
                Logger.info("You are running a snapshot version! You can check for updates in the #releases channel on the Nightbreak Discord!");
        }, initialRefreshDelayTicks(taskKey), UPDATE_REFRESH_INTERVAL_TICKS);
    }

    private static String readStringFromURL(String url) throws IOException {
        URLConnection connection = new URL(url).openConnection();
        connection.setConnectTimeout(SPIGOT_FALLBACK_TIMEOUT_MS);
        connection.setReadTimeout(SPIGOT_FALLBACK_TIMEOUT_MS);
        try (Scanner scanner = new Scanner(connection.getInputStream(),
                StandardCharsets.UTF_8)) {
            scanner.useDelimiter("\\A");
            return scanner.hasNext() ? scanner.next() : "";
        }
    }

    private static long initialRefreshDelayTicks(String taskKey) {
        return INITIAL_UPDATE_REFRESH_DELAY_TICKS + Math.floorMod(taskKey.hashCode(), (int) BOOT_STAGGER_MAX_TICKS);
    }

    private static void outOfDateHandler() {
        Logger.warn("A newer version of this plugin is available for download!");
    }

    private static String pluginSlugFromNightbreakUrl(String downloadURL) {
        if (downloadURL == null || downloadURL.isBlank()) return null;
        try {
            URI uri = URI.create(downloadURL);
            String[] parts = uri.getPath().split("/");
            for (int i = 0; i < parts.length - 1; i++) {
                if ("plugin".equals(parts[i]) && !parts[i + 1].isBlank()) {
                    return parts[i + 1];
                }
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private static String downloadPageUrl(String pluginSlug) {
        return "https://nightbreak.io/plugin/" + pluginSlug + "/download/";
    }

    public static class VersionCheckerEvents implements Listener {
        @Getter
        @Setter
        private static String downloadURL;

        @EventHandler
        public void onPlayerJoinEvent(PlayerJoinEvent event) {
            if (com.magmaguy.magmacore.nightbreak.NightbreakSetup.participating()) return;
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!event.getPlayer().isOp()) return;
                    if (!event.getPlayer().isOnline()) return;
                    if (!pluginIsUpToDate)
                        Logger.sendMessage(event.getPlayer(), ChatColorConverter.convert("&a[" + MagmaCore.getInstance().getRequestingPlugin().getName() + "] &cYour version of " + MagmaCore.getInstance().getRequestingPlugin().getName() + " is outdated." +
                                " &aYou can download the latest version from &3&n&o" + downloadURL));
                }
            }.runTaskLater(MagmaCore.getInstance().getRequestingPlugin(), 20L * 3);
        }
    }
}
