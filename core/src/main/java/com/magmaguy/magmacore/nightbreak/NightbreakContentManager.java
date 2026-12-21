package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.util.Logger;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Utility class for managing Nightbreak content downloads and access checks.
 * Provides async operations and caching for efficient content management.
 */
public class NightbreakContentManager {

    private static final Map<String, CachedAccess> accessCache = new ConcurrentHashMap<>();
    @Getter
    private static volatile Map<String, NightbreakAccount.VersionInfo> versionCache = Map.of();

    /** Publish one complete API response. Never expose a partially populated catalog to open menus. */
    public static void cachePublishedVersions(Map<String, NightbreakAccount.VersionInfo> versions) {
        if (!versions.isEmpty()) versionCache = Map.copyOf(versions);
    }

    static void resetVersionsForTests() {
        versionCache = Map.of();
    }

    private static final long CACHE_TTL_MS = 5 * 60 * 1000; // 5 minutes

    private record CachedAccess(NightbreakAccount account, NightbreakAccount.AccessInfo info, long fetchedAt) {
        boolean isFresh(NightbreakAccount currentAccount, long now) {
            return account == currentAccount && now - fetchedAt < CACHE_TTL_MS;
        }
    }

    public static Map<String, NightbreakAccount.AccessInfo> getAccessCache() {
        NightbreakAccount account = NightbreakAccount.getInstance();
        long now = System.currentTimeMillis();
        Map<String, NightbreakAccount.AccessInfo> result = new java.util.HashMap<>();
        accessCache.forEach((slug, cached) -> {
            if (cached.isFresh(account, now)) result.put(slug, cached.info());
        });
        return Map.copyOf(result);
    }

    static void cacheAccess(String slug, NightbreakAccount.AccessInfo info, NightbreakAccount account) {
        if (info != null && account != null && account == NightbreakAccount.getInstance()) {
            accessCache.put(slug, new CachedAccess(account, info, System.currentTimeMillis()));
        }
    }

    /**
     * True when the published Nightbreak catalog is loaded and does not list this slug: a plugin already
     * offers the package, but it has not been released yet. False whenever the catalog is unavailable.
     */
    public static boolean isKnownUnpublished(String slug) {
        var published = versionCache;
        return slug != null && !slug.isBlank() && !published.isEmpty() && !published.containsKey(slug);
    }

    public static boolean isUnreleased(NightbreakManagedContent content) {
        return isKnownUnpublished(content.getNightbreakSlug());
    }

    /**
     * True when the setup menu shows a package as coming soon: it is not released yet and this server has not
     * downloaded it. A server that already has its files, such as a tester's, manages it like any other package.
     */
    public static boolean isComingSoon(NightbreakManagedContent content) {
        return isUnreleased(content) && !content.isDownloaded();
    }

    public static void checkAccessAsync(JavaPlugin ownerPlugin, String slug, Consumer<NightbreakAccount.AccessInfo> callback) {
        OperationGate lifecycleGate =
                NightbreakBulkDownloader.captureOperationGate(ownerPlugin);
        checkAccessAsync(ownerPlugin, slug, lifecycleGate, callback);
    }

    static void checkAccessAsync(JavaPlugin ownerPlugin,
                                 String slug,
                                 OperationGate lifecycleGate,
                                 Consumer<NightbreakAccount.AccessInfo> callback) {
        checkAccessAsync(ownerPlugin, slug, lifecycleGate::isCurrent, callback);
    }

    private static void checkAccessAsync(JavaPlugin ownerPlugin,
                                         String slug,
                                         BooleanSupplier operationCurrent,
                                         Consumer<NightbreakAccount.AccessInfo> callback) {
        if (!operationCurrent.getAsBoolean()) {
            return;
        }
        if (!NightbreakAccount.hasToken()) {
            callback.accept(null);
            return;
        }
        if (NightbreakAccount.hasAuthFailure()) {
            callback.accept(null);
            return;
        }

        // Check cache first
        CachedAccess cached = accessCache.get(slug);
        if (cached != null && cached.isFresh(NightbreakAccount.getInstance(), System.currentTimeMillis())) {
            if (operationCurrent.getAsBoolean()) callback.accept(cached.info());
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(ownerPlugin, () -> {
            if (!operationCurrent.getAsBoolean()) {
                return;
            }
            NightbreakAccount account = NightbreakAccount.getInstance();
            NightbreakAccount.AccessInfo info = account == null ? null : account.checkAccess(slug);
            if (info != null && operationCurrent.getAsBoolean()) {
                cacheAccess(slug, info, account);
            }
            if (!operationCurrent.getAsBoolean()) {
                return;
            }
            // Return to main thread for callback
            Bukkit.getScheduler().runTask(ownerPlugin, () -> {
                if (operationCurrent.getAsBoolean())
                    callback.accept(account == NightbreakAccount.getInstance() ? info : null);
            });
        });
    }

    public static void downloadAsync(JavaPlugin ownerPlugin,
                                     String slug,
                                     File destinationFolder,
                                     Player player,
                                     Consumer<Boolean> onComplete) {
        downloadAsync(ownerPlugin, slug, destinationFolder, player,
                NightbreakBulkDownloader.captureOperationGate(ownerPlugin), onComplete);
    }

    static void downloadAsync(JavaPlugin ownerPlugin,
                              String slug,
                              File destinationFolder,
                              Player player,
                              OperationGate publicationGate,
                              Consumer<Boolean> onComplete) {
        downloadAsync(ownerPlugin, slug, destinationFolder, player, publicationGate, null, null, onComplete);
    }

    static void downloadAsync(JavaPlugin ownerPlugin, String slug, File destinationFolder, Player player,
                              OperationGate publicationGate, String installFile, BooleanSupplier installAllowed,
                              Consumer<Boolean> onComplete) {
        BooleanSupplier operationCurrent = publicationGate == null
                ? () -> true
                : publicationGate::isCurrent;
        if (!operationCurrent.getAsBoolean()) {
            return;
        }
        if (!NightbreakAccount.hasToken()) {
            if (player != null && player.isOnline()) {
                player.sendMessage("§c[Nightbreak] This server is not linked to a Nightbreak account. Run /nightbreaklogin first.");
            }
            onComplete.accept(false);
            return;
        }

        // Bulk access checks are a snapshot. Recheck the linked account before each download.
        var selectedAccount = NightbreakAccount.getInstance();
        if (installAllowed != null) accessCache.remove(slug);
        checkAccessAsync(ownerPlugin, slug, operationCurrent, accessInfo -> {
            if (!operationCurrent.getAsBoolean()) {
                return;
            }
            if (accessInfo == null || accessInfo.isError() || !slug.equals(accessInfo.slug) || !accessInfo.hasAccess) {
                if (player != null && player.isOnline()) {
                    if (accessInfo == null && NightbreakAccount.hasAuthFailure()) {
                        NightbreakSetupMenuHelper.sendTokenUpdatePrompt(player, ownerPlugin.getName());
                    } else {
                        player.sendMessage("§c[Nightbreak] You don't have access to this content.");
                    }
                    if (accessInfo != null && !accessInfo.hasAccess) {
                        showAccessLinks(player, accessInfo);
                    }
                }
                onComplete.accept(false);
                return;
            }

            if (selectedAccount != NightbreakAccount.getInstance() || installAllowed != null && !installAllowed.getAsBoolean()) {
                onComplete.accept(false);
                return;
            }

            // Get version info for filename
            String fileName = installFile == null ? downloadName(slug) : installFile;

            Path destinationRoot = destinationFolder.toPath().toAbsolutePath().normalize();
            Path destinationFile = destinationRoot.resolve(fileName).normalize();
            if (!destinationRoot.equals(destinationFile.getParent())) {
                Logger.warn("Refusing unsafe Nightbreak download filename for '" + slug + "': " + fileName);
                onComplete.accept(false);
                return;
            }

            if (player != null && player.isOnline()) {
                player.sendMessage("§a[Nightbreak] Starting download of " + slug + "...");
            }

            // Run download async
            Bukkit.getScheduler().runTaskAsynchronously(ownerPlugin, () -> {
                final long[] lastUpdate = {0};
                Path temporaryFile = null;
                boolean success = false;
                try {
                    if (!operationCurrent.getAsBoolean()) return;
                    Files.createDirectories(destinationRoot);
                    temporaryFile = Files.createTempFile(destinationRoot, ".nightbreak-", ".download");
                    NightbreakAccount account = NightbreakAccount.getInstance();
                    boolean downloaded = account != null && account == selectedAccount
                            && account.download(slug, temporaryFile.toFile(), null,
                            (bytesDownloaded, totalBytes) -> {
                                if (!operationCurrent.getAsBoolean()) return;
                                // Throttle progress updates to every 2 seconds
                                if (player != null && player.isOnline() && System.currentTimeMillis() - lastUpdate[0] > 2000) {
                                    lastUpdate[0] = System.currentTimeMillis();
                                    String progress = totalBytes > 0
                                            ? String.format("%.1f%%", (bytesDownloaded * 100.0 / totalBytes))
                                            : formatBytes(bytesDownloaded);
                                    Bukkit.getScheduler().runTask(ownerPlugin, () -> {
                                        if (operationCurrent.getAsBoolean() && player.isOnline()) {
                                            player.sendMessage("§7[Nightbreak] Downloading... " + progress);
                                        }
                                    });
                                }
                            });

                    if (downloaded && operationCurrent.getAsBoolean() && selectedAccount == NightbreakAccount.getInstance()) {
                        if (installAllowed != null) {
                            // The admin may have left or lost permission during the transfer. Recheck
                            // the live package and move it in the same server tick. The worker keeps
                            // ownership of the temporary file until the move succeeds.
                            Path ready = temporaryFile;
                            var move = Bukkit.getScheduler().callSyncMethod(ownerPlugin, () ->
                                    operationCurrent.getAsBoolean() && selectedAccount == NightbreakAccount.getInstance()
                                            && installAllowed.getAsBoolean() && publicationGate.publish(ready, destinationFile));
                            try {
                                success = move.get(10, TimeUnit.SECONDS);
                            } finally {
                                move.cancel(false);
                            }
                        } else {
                            success = publicationGate == null
                                    ? publishDownloadedFile(temporaryFile, destinationFile)
                                    : publicationGate.publish(temporaryFile, destinationFile);
                        }
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException | TimeoutException failure) {
                    Logger.warn("Could not finalize Nightbreak download '" + slug + "': " + failure);
                } catch (IOException | RuntimeException exception) {
                    Logger.warn("Failed to publish Nightbreak download '" + slug + "': " + exception.getMessage());
                } finally {
                    if (temporaryFile != null) {
                        try {
                            Files.deleteIfExists(temporaryFile);
                        } catch (IOException exception) {
                            Logger.warn("Failed to remove temporary Nightbreak download " + temporaryFile + ": " + exception.getMessage());
                        }
                    }
                    completeDownload(ownerPlugin, player, operationCurrent, success, onComplete);
                }
            });
        });
    }

    static String downloadName(String slug) {
        var version = versionCache.get(slug);
        return version != null && version.fileName != null ? version.fileName : slug + ".zip";
    }

    private static boolean publishDownloadedFile(Path temporaryFile, Path destinationFile) throws IOException {
        try {
            Files.move(temporaryFile, destinationFile,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temporaryFile, destinationFile, StandardCopyOption.REPLACE_EXISTING);
        }
        return true;
    }

    private static void completeDownload(JavaPlugin ownerPlugin,
                                         Player player,
                                         BooleanSupplier operationCurrent,
                                         boolean success,
                                         Consumer<Boolean> onComplete) {
        if (!operationCurrent.getAsBoolean()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(ownerPlugin, () -> {
                if (!operationCurrent.getAsBoolean()) {
                    return;
                }
                if (success) {
                    if (player != null && player.isOnline()) {
                        if (!NightbreakSetup.participating() || SetupPage.inventoryClient(player)) {
                            player.sendMessage("§aNightbreak · Downloaded to imports."
                                    + (NightbreakSetup.participating() ? " §7After import: §b/nb explore" : ""));
                        } else {
                            player.spigot().sendMessage(com.magmaguy.magmacore.util.SpigotMessage.commandHoverMessage(
                                    "&aNightbreak · Downloaded to imports. &b[Explore after import]",
                                    "&7Find out how to use your installed content", "/nightbreak explore"));
                        }
                    }
                } else if (player != null && player.isOnline()) {
                    player.sendMessage("§c[Nightbreak] Download failed. Please try again later.");
                }
                onComplete.accept(success);
            });
        } catch (RuntimeException ignored) {
            // A lifecycle shutdown can make Bukkit reject the handoff. The
            // generation gate already prevents the old operation from being
            // observed by the replacement lifecycle.
        }
    }

    interface OperationGate {
        boolean isCurrent();

        boolean publish(Path temporaryFile, Path destinationFile) throws IOException;
    }

    /**
     * Shows access purchase links to a player.
     */
    public static void showAccessLinks(Player player, NightbreakAccount.AccessInfo accessInfo) {
        player.sendMessage("§6----------------------------------------------------");
        player.sendMessage("§eYou can get access to this content through:");
        if (accessInfo.patreonLink != null && !accessInfo.patreonLink.isEmpty()) {
            player.sendMessage("§6• Patreon: §9" + accessInfo.patreonLink);
        }
        if (accessInfo.itchLink != null && !accessInfo.itchLink.isEmpty()) {
            player.sendMessage("§6• itch.io: §9" + accessInfo.itchLink);
        }
        if ((accessInfo.patreonLink == null || accessInfo.patreonLink.isEmpty()) &&
            (accessInfo.itchLink == null || accessInfo.itchLink.isEmpty())) {
            player.sendMessage("§6• Visit: §9https://nightbreak.io");
        }
        player.sendMessage("§6----------------------------------------------------");
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
