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
                File[] files = folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).matches(".*\\.jar(?:\\.disabled)?"));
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

    static void start(JavaPlugin owner, Player player, String slug, Consumer<InstallResult> complete) {
        var entry = NightbreakPluginCatalog.find(slug).orElseThrow();
        if (!released(slug) || !player.isOnline() || !player.hasPermission("nightbreak.install")
                || NightbreakPluginCatalog.isInstalled(entry)) {
            complete.accept(new InstallResult(InstallStatus.ALREADY_INSTALLED, entry, null, null, null));
            return;
        }
        var folders = new Folders(owner);
        long generation = NightbreakPluginUpdater.lifecycleGeneration(owner);
        var work = NightbreakPluginUpdater.registerAsyncWork(owner, generation);
        if (work == null) return;
        try {
            work.attach(Bukkit.getScheduler().runTaskAsynchronously(owner, () -> {
                if (!work.start()) return;
                File temp = new File(folders.plugins, "." + UUID.randomUUID() + ".download");
                try {
                    var version = NightbreakAccount.getPublicPluginVersion(slug, false);
                    if (!folders.missing(Set.of(slug)).contains(slug)) throw new IOException("Check existing or staged jars.");
                    if (version == null || version.version == null || version.version.isBlank()
                            || version.checksum == null || !version.checksum.matches("(?i)[0-9a-f]{64}"))
                        throw new IOException("No verified public release available.");
                    if (!NightbreakAccount.downloadFirstInstall(slug, temp,
                            () -> NightbreakPluginUpdater.isLifecycleCurrent(owner, generation)))
                        throw new IOException("Download failed.");
                    if (!version.checksum.equalsIgnoreCase(sha256(temp))
                            || !DownloadedPluginJarValidator.validate(temp, entry.allPluginNames(), version.version).valid())
                        throw new IOException("Download verification failed.");
                    if (!folders.missing(Set.of(slug)).contains(slug)) throw new IOException("Jar already present.");
                    if (!NightbreakPluginUpdater.isLifecycleCurrent(owner, generation)) return;
                    // Permission, registration and publication share a single main-thread turn.
                    // The worker owns cleanup until handing the verified file to the lifecycle.
                    Bukkit.getScheduler().callSyncMethod(owner, () -> {
                        if (!player.isOnline() || !player.hasPermission("nightbreak.install")
                                || NightbreakPluginCatalog.isInstalled(entry)) throw new IOException("Install no longer available.");
                        var target = new File(folders.plugins, entry.jarFileName());
                        if (NightbreakPluginUpdater.publishIfLifecycleCurrent(owner, generation,
                                () -> moveWithoutReplacing(temp, target)))
                            complete.accept(new InstallResult(InstallStatus.DOWNLOADED, entry, version.version, target, null));
                        return true;
                    }).get(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception failure) {
                    if (NightbreakPluginUpdater.isLifecycleCurrent(owner, generation))
                        Bukkit.getScheduler().runTask(owner, () -> {
                            if (NightbreakPluginUpdater.isLifecycleCurrent(owner, generation))
                                complete.accept(new InstallResult(InstallStatus.DOWNLOAD_FAILED, entry, null, null, failure.getMessage()));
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
