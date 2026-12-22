package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.util.SpigotMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;
import java.util.jar.JarFile;

import static com.magmaguy.magmacore.nightbreak.NightbreakPluginInstaller.*;

/** Accountless acquisition of a missing public jar. Never stages or replaces an update. */
final class FirstInstall {
    private FirstInstall() {}

    static boolean needsWorldEdit(String slug) {
        return slug.equals("betterstructures") && !Bukkit.getPluginManager().isPluginEnabled("WorldEdit")
                && !Bukkit.getPluginManager().isPluginEnabled("FastAsyncWorldEdit");
    }

    static void worldEditLink(Player player) {
        player.spigot().sendMessage(SpigotMessage.simpleMessage("&eBetterStructures needs WorldEdit before you restart. "),
                SpigotMessage.hoverLinkMessage("&b[Get WorldEdit]", "&7Open Modrinth",
                        NightbreakPluginCatalog.find("worldedit").orElseThrow().downloadPageUrl()));
    }

    record Folders(File plugins, File updates) {
        Folders(JavaPlugin owner) {
            this(owner.getDataFolder().getParentFile(), resolveUpdateFolder(owner));
        }

        // Worker thread only. An unreadable descriptor could be a renamed copy of any candidate.
        Set<String> missing(Collection<String> candidates) {
            var missing = new HashSet<>(candidates);
            for (File folder : List.of(plugins, updates)) {
                if (folder.equals(updates) && Files.notExists(folder.toPath())) continue;
                File[] files = jars(folder);
                if (files == null) return Set.of();
                for (File file : files) {
                    if (missing.isEmpty()) return Set.of();
                    String name = descriptor(file);
                    if (name == null) return Set.of();
                    missing.removeIf(slug -> {
                        var entry = NightbreakPluginCatalog.find(slug).orElseThrow();
                        return file.getName().equalsIgnoreCase(entry.jarFileName())
                                || entry.allPluginNames().stream().anyMatch(name::equalsIgnoreCase);
                    });
                }
            }
            return missing;
        }

        /** Worker thread only. The file name of the first jar {@link #missing} could not read, or null. */
        String unreadable() {
            for (File folder : List.of(plugins, updates)) {
                File[] files = jars(folder);
                if (files == null) continue;
                for (File file : files) if (descriptor(file) == null) return file.getName();
            }
            return null;
        }

        private static File[] jars(File folder) {
            return folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).matches(".*\\.jar(?:\\.disabled)?"));
        }
    }

    private static String descriptor(File file) {
        try (JarFile jar = new JarFile(file)) {
            var descriptor = jar.getJarEntry("plugin.yml");
            if (descriptor == null) descriptor = jar.getJarEntry("paper-plugin.yml");
            if (descriptor == null || descriptor.getSize() < 0 || descriptor.getSize() > 1024 * 1024) return null;
            try (var stream = jar.getInputStream(descriptor)) {
                var yaml = new YamlConfiguration();
                yaml.loadFromString(new String(stream.readNBytes(1024 * 1024), StandardCharsets.UTF_8));
                return yaml.getString("name");
            }
        } catch (Exception unreadable) {
            return null;
        }
    }

    // Display only our own explanations. Remote response bodies and local file paths stay out of chat.
    static String transferFailure(NightbreakAccount.PluginDownloadResult result) {
        if ("DOWNLOAD_TOO_LARGE".equals(result.error)) return "The file exceeds the download limit.";
        if (result.responseCode == 429) return "Too many downloads. Try again later.";
        if (result.responseCode == 404) return "This release isn't available for download.";
        if (result.responseCode >= 500) return "The download service is unavailable.";
        if (result.responseCode > 0) return "The download failed (HTTP " + result.responseCode + ").";
        return "The file transfer failed. Check the connection and disk space.";
    }

    private static class InstallFailure extends IOException {
        InstallFailure(String reason) {
            super(reason);
        }
    }

    static void start(JavaPlugin owner, Player player, String slug, Consumer<InstallResult> complete) {
        var entry = NightbreakPluginCatalog.find(slug).orElseThrow();
        if (!released(slug) || !player.isOnline() || !player.hasPermission("nightbreak.install")) {
            complete.accept(new InstallResult(InstallStatus.DOWNLOAD_FAILED, entry, null, null,
                    "This install is no longer available to you."));
            return;
        }
        if (NightbreakPluginCatalog.isInstalled(entry)) {
            complete.accept(new InstallResult(InstallStatus.ALREADY_INSTALLED, entry, null, null, null));
            return;
        }
        var folders = new Folders(owner);
        long generation = NightbreakPluginUpdater.lifecycleGeneration(owner);
        var work = NightbreakPluginUpdater.registerAsyncWork(owner, generation);
        if (work == null) {
            complete.accept(new InstallResult(InstallStatus.DOWNLOAD_FAILED, entry, null, null,
                    "The plugin is reloading. Try again shortly."));
            return;
        }
        try {
            work.attach(Bukkit.getScheduler().runTaskAsynchronously(owner, () -> {
                if (!work.start()) return;
                File temp = new File(folders.plugins, "." + UUID.randomUUID() + ".download");
                try {
                    var version = NightbreakAccount.getPublicPluginVersion(slug, false);
                    if (!folders.missing(Set.of(slug)).contains(slug)) {
                        String unreadable = folders.unreadable();
                        throw new InstallFailure(unreadable == null
                                ? "Check the plugin folder for an existing copy."
                                : unreadable + " in the plugin folder can't be read. Replace or remove it, then try again.");
                    }
                    if (version == null) throw new InstallFailure("Couldn't retrieve the public release information.");
                    if (version.version == null || version.version.isBlank()
                            || version.checksum == null || !version.checksum.matches("(?i)[0-9a-f]{64}"))
                        throw new InstallFailure("No verified public release is available.");
                    var download = NightbreakAccount.downloadFirstInstall(slug, temp,
                            () -> NightbreakPluginUpdater.isLifecycleCurrent(owner, generation));
                    if (!download.success) throw new InstallFailure(transferFailure(download));
                    if (!version.checksum.equalsIgnoreCase(sha256(temp))
                            || !DownloadedPluginJarValidator.validate(temp, entry.allPluginNames(), version.version).valid())
                        throw new InstallFailure("The file failed verification and was discarded.");
                    if (!folders.missing(Set.of(slug)).contains(slug))
                        throw new InstallFailure("The plugin folder changed. Check for an existing copy.");
                    if (!NightbreakPluginUpdater.isLifecycleCurrent(owner, generation)) return;
                    // Permission, registration and publication share a single main-thread turn.
                    // The worker owns cleanup until handing the verified file to the lifecycle.
                    Bukkit.getScheduler().callSyncMethod(owner, () -> {
                        if (!player.isOnline() || !player.hasPermission("nightbreak.install")
                                || NightbreakPluginCatalog.isInstalled(entry))
                            throw new InstallFailure("This install is no longer available to you.");
                        var target = new File(folders.plugins, entry.jarFileName());
                        if (NightbreakPluginUpdater.publishIfLifecycleCurrent(owner, generation,
                                () -> moveWithoutReplacing(temp, target)))
                            complete.accept(new InstallResult(InstallStatus.DOWNLOADED, entry, version.version, target, null));
                        return true;
                    }).get(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception failure) {
                    Throwable cause = failure instanceof java.util.concurrent.ExecutionException ? failure.getCause() : failure;
                    String reason = cause instanceof InstallFailure ? cause.getMessage()
                            : cause instanceof java.util.concurrent.TimeoutException ? "The server was too busy. Try again."
                            : "Couldn't save the plugin. Check the server log and folder permissions.";
                    if (!(cause instanceof InstallFailure))
                        owner.getLogger().log(java.util.logging.Level.WARNING, "Could not install " + entry.displayName(), failure);
                    if (NightbreakPluginUpdater.isLifecycleCurrent(owner, generation))
                        Bukkit.getScheduler().runTask(owner, () -> {
                            if (NightbreakPluginUpdater.isLifecycleCurrent(owner, generation))
                                complete.accept(new InstallResult(InstallStatus.DOWNLOAD_FAILED, entry, null, null, reason));
                        });
                } finally {
                    if (temp.exists() && !temp.delete()) temp.deleteOnExit();
                    work.close();
                }
            }));
        } catch (RuntimeException failure) {
            work.dispatchFailed();
            throw failure;
        }
    }
}
