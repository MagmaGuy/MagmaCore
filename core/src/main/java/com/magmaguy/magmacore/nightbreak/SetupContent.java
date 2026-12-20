package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Only public free entries that the live plugin can actually import belong in a first install. */
final class SetupContent {
    private SetupContent() {}

    static boolean linked() {
        return NightbreakAccount.hasToken() && NightbreakAccount.getLastAuthFailureStatus() != 401;
    }

    // Always use the anonymous catalog. A supporter's accessible list includes paid releases.
    static Map<String, String> free() {
        var result = new LinkedHashMap<String, String>();
        var conflicts = new HashSet<String>();
        try {
            String json = NightbreakAccount.publicContent();
            if (json == null) return null;
            for (var element : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("accessible")) {
                var pack = element.getAsJsonObject();
                if (!pack.has("accessSource") || !"free".equals(pack.get("accessSource").getAsString())
                        || !pack.has("hasFile") || !pack.get("hasFile").getAsBoolean()) continue;
                String slug = pack.get("slug").getAsString();
                String owner = pack.get("pluginSlug").getAsString();
                if (result.putIfAbsent(slug, owner) != null) conflicts.add(slug);
            }
            conflicts.forEach(result::remove);
            return result;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static Map<String, NightbreakManagedContent> missing(JavaPlugin plugin, List<? extends NightbreakManagedContent> packages) {
        var result = new LinkedHashMap<String, NightbreakManagedContent>();
        var excluded = new HashSet<String>();
        File imports = new File(plugin.getDataFolder(), "imports");
        for (var content : packages) {
            if (content == null) continue;
            String slug = content.getNightbreakSlug();
            if (slug == null || !slug.matches("[a-zA-Z0-9_-]+")) continue;
            var version = NightbreakContentManager.getVersionCache().get(slug);
            String file = version != null && version.fileName != null ? version.fileName : slug + ".zip";
            if (content.isInstalled() || content.isDownloaded() || content.isOutOfDate()
                    || new File(imports, file).exists() || new File(imports, slug + ".zip").exists()
                    || NightbreakContentManager.isUnreleased(content)
                    || result.putIfAbsent(slug, content) != null) excluded.add(slug);
        }
        excluded.forEach(result::remove);
        return result;
    }

    static CompletableFuture<Boolean> download(JavaPlugin plugin, NightbreakPluginSpec spec, Player player,
            Supplier<? extends List<? extends NightbreakManagedContent>> packages, String slug) {
        var guard = NightbreakPluginStateRegistry.getBulkOperationGuard(plugin);
        var content = missing(plugin, packages.get()).get(slug);
        if (content == null || !linked() || !player.isOnline() || !player.hasPermission(spec.adminPermission())
                || !guard.compareAndSet(false, true)) return CompletableFuture.completedFuture(false);
        var result = new CompletableFuture<Boolean>();
        result.whenComplete((success, error) -> guard.set(false));
        var gate = NightbreakBulkDownloader.firstInstallGate(plugin);
        try {
            NightbreakContentManager.downloadAsync(plugin, slug, new File(plugin.getDataFolder(), "imports"), null,
                    gate, () -> player.isOnline() && player.hasPermission(spec.adminPermission())
                            && missing(plugin, packages.get()).containsKey(slug), success -> {
                        if (!success || !gate.isCurrent()) {
                            result.complete(false);
                            return;
                        }
                        try {
                            content.enableAfterDownload().whenComplete((ignored, failure) ->
                                    Bukkit.getScheduler().runTask(plugin, () -> result.complete(failure == null)));
                        } catch (RuntimeException failure) {
                            result.complete(false);
                        }
                    });
        } catch (RuntimeException failure) {
            result.complete(false);
        }
        return result;
    }
}
