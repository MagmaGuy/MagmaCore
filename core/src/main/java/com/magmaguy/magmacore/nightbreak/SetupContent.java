package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Keeps first installs and updates disjoint, sharing the guarded download and import path. */
final class SetupContent {
    private SetupContent() {}

    static boolean linked() {
        return NightbreakAccount.hasToken() && NightbreakAccount.getLastAuthFailureStatus() != 401;
    }

    record Entry(String owner, String fileName, int version, String title, boolean free, String published) {}

    // The website groups packs by browser session. Its public list supplies metadata only.
    // The server token's /access response is authoritative for each linked install.
    static Map<String, Entry> catalog(boolean linked) {
        try {
            return parseCatalog(NightbreakAccount.publicContent(linked), linked);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static Map<String, Entry> parseCatalog(String json, boolean linked) {
        var root = JsonParser.parseString(json).getAsJsonObject();
        if (root.has("error")) return null;
        var result = new LinkedHashMap<String, Entry>();
        var conflicts = new HashSet<String>();
        for (var element : root.getAsJsonArray(linked ? "dlc" : "accessible")) {
            var pack = element.getAsJsonObject();
            if (!pack.has("hasFile") || !pack.get("hasFile").getAsBoolean()
                    || !linked && !"free".equals(field(pack, "accessSource"))) continue;
            String slug = field(pack, "slug");
            String owner = field(pack, "pluginSlug");
            if (owner.isBlank() || !slug.matches("[a-zA-Z0-9_-]+")) continue;
            String file = field(pack, "fileName");
            if (!file.isBlank() && !validName(file, owner)) continue;
            String title = field(pack, "title").replaceAll("[§\\p{Cntrl}]", "").strip();
            var entry = new Entry(owner, file, NightbreakAccount.parseIntegerVersion(field(pack, "currentVersion")),
                    title.isEmpty() ? slug : title, "free".equals(field(pack, "accessSource")), field(pack, "publishedAt"));
            if (result.putIfAbsent(slug, entry) != null) conflicts.add(slug);
        }
        conflicts.forEach(result::remove);
        return result;
    }

    private static boolean validName(String file, String owner) {
        return !file.startsWith(".") && !file.contains("/") && !file.contains("\\")
                && !file.contains(":") && !file.contains("\0")
                && (file.endsWith(".zip") || owner.equals("freeminecraftmodels") && file.endsWith(".bbmodel"));
    }

    private static String field(com.google.gson.JsonObject object, String key) {
        var value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    static Map<String, NightbreakManagedContent> missing(JavaPlugin plugin, List<? extends NightbreakManagedContent> packages) {
        var result = new LinkedHashMap<String, NightbreakManagedContent>();
        var excluded = new HashSet<String>();
        // A setup page can cover hundreds of packs. Read the directory once per plugin.
        String[] files = new File(plugin.getDataFolder(), "imports").list();
        Set<String> staged = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (files != null) Collections.addAll(staged, files);
        for (var content : packages) {
            if (content == null) continue;
            String slug = content.getNightbreakSlug();
            if (slug == null || !slug.matches("[a-zA-Z0-9_-]+")) continue;
            String file = NightbreakContentManager.downloadName(slug);
            if (content.isInstalled() || content.isDownloaded() || content.isOutOfDate()
                    || staged.contains(file) || staged.contains(slug + ".zip")
                    || NightbreakContentManager.isUnreleased(content)
                    || result.putIfAbsent(slug, content) != null) excluded.add(slug);
        }
        excluded.forEach(result::remove);
        return result;
    }

    static Map<String, NightbreakManagedContent> updates(List<? extends NightbreakManagedContent> packages) {
        var result = new LinkedHashMap<String, NightbreakManagedContent>();
        for (var pack : packages) {
            if (pack == null || !pack.isOutOfDate() || !pack.isInstalled() || NightbreakContentManager.isUnreleased(pack)) continue;
            String slug = pack.getNightbreakSlug();
            if (slug != null && slug.matches("[a-zA-Z0-9_-]+")) result.putIfAbsent(slug, pack);
        }
        return result;
    }

    static CompletableFuture<String> download(JavaPlugin plugin, NightbreakPluginSpec spec, Player player,
            Supplier<? extends List<? extends NightbreakManagedContent>> packages, String slug, String catalogFile) {
        return download(plugin, spec, player, packages, slug, catalogFile, null);
    }

    static CompletableFuture<String> download(JavaPlugin plugin, NightbreakPluginSpec spec, Player player,
            Supplier<? extends List<? extends NightbreakManagedContent>> packages, String slug, String catalogFile,
            Integer installedVersion) {
        boolean update = installedVersion != null;
        String file = catalogFile.isBlank() ? NightbreakContentManager.downloadName(slug) : catalogFile;
        var imports = new File(plugin.getDataFolder(), "imports");
        if (!validName(file, plugin.getName().toLowerCase(Locale.ROOT)) || new File(imports, file).exists()
                || update && new File(imports, slug + ".zip").exists())
            return CompletableFuture.completedFuture(null);
        var guard = NightbreakPluginStateRegistry.getBulkOperationGuard(plugin);
        Supplier<NightbreakManagedContent> candidate = () -> (update ? updates(packages.get())
                : missing(plugin, packages.get())).get(slug);
        var content = candidate.get();
        if (update && (content == null || content.getLocalVersion() != installedVersion))
            return CompletableFuture.completedFuture(null);
        if (content == null || !linked() || !player.isOnline() || !player.hasPermission(spec.adminPermission())
                || !guard.compareAndSet(false, true)) return CompletableFuture.completedFuture(null);
        var result = new CompletableFuture<String>();
        var account = NightbreakAccount.getInstance();
        result.whenComplete((success, error) -> guard.set(false));
        var gate = NightbreakBulkDownloader.firstInstallGate(plugin);
        try {
            NightbreakContentManager.downloadAsync(plugin, slug, imports, null, gate, file,
                    () -> {
                        if (result.isDone() || NightbreakAccount.getInstance() != account || !linked() || !player.isOnline()
                                || !player.hasPermission(spec.adminPermission())) return false;
                        var current = candidate.get();
                        return current != null && (!update || current.getLocalVersion() == installedVersion);
                    }, success -> {
                        if (!success || !gate.isCurrent() || result.isDone() || !linked()
                                || NightbreakAccount.getInstance() != account || !player.isOnline()
                                || !player.hasPermission(spec.adminPermission())) {
                            var access = update ? NightbreakContentManager.getAccessCache().get(slug) : null;
                            result.complete(access != null && !access.isError() && !access.hasAccess ? "NO_ACCESS" : null);
                            return;
                        }
                        try {
                            content.enableAfterDownload().whenComplete((ignored, failure) ->
                                    Bukkit.getScheduler().runTask(plugin, () -> result.complete(failure == null ? file : null)));
                        } catch (RuntimeException failure) {
                            result.complete(null);
                        }
                    });
        } catch (RuntimeException failure) {
            result.complete(null);
        }
        return result;
    }

    // All plugin importers scan the entire folder. Never apply a different pending update
    // or an administrator's manual import as a side effect of this selection.
    private static File[] stagedImports(Plugin plugin) {
        return new File(plugin.getDataFolder(), "imports").listFiles(file ->
                file.getName().endsWith(".zip") || file.getName().endsWith(".bbmodel")
                        || new File(file, "pack.meta").isFile());
    }

    static boolean hasPendingImports(Plugin plugin) {
        File[] files = stagedImports(plugin);
        return files != null && files.length > 0;
    }

    static boolean apply(JavaPlugin plugin, List<String> files, Consumer<CommandSender> reload) {
        File[] staged = stagedImports(plugin);
        if (staged == null || staged.length == 0) return false;
        for (var file : staged) if (!files.contains(file.getName())) return false;
        var guard = NightbreakPluginStateRegistry.getBulkOperationGuard(plugin);
        if (!guard.compareAndSet(false, true)) return false;
        try {
            reload.accept(Bukkit.getConsoleSender());
            return true;
        } finally {
            guard.set(false);
        }
    }
}
