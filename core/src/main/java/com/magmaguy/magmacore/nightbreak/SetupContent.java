package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Only missing packages that the running plugin can import belong in setup. */
final class SetupContent {
    private SetupContent() {}

    static boolean linked() {
        return NightbreakAccount.hasToken() && NightbreakAccount.getLastAuthFailureStatus() != 401;
    }

    record Entry(String owner, String title, String description, String fileName) {}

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
            String title = plain(field(pack, "title"), 80);
            if (title.isBlank()) title = slug.replace('-', ' ');
            String file = field(pack, "fileName");
            if (!file.isBlank() && !validName(file, owner)) continue;
            var entry = new Entry(owner, title, plain(field(pack, "excerpt"), 210), file);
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

    private static String plain(String text, int limit) {
        String clean = text.replaceAll("<[^>]*>", " ").replace("&amp;", "&").replace("&#8217;", "'")
                .replace("&#039;", "'").replace("&quot;", "\"").replace("&nbsp;", " ")
                .replaceAll("§.|&[0-9a-fk-orA-FK-OR]", "").replaceAll("\\s+", " ").trim();
        return clean.length() <= limit ? clean : clean.substring(0, limit - 1).stripTrailing() + "…";
    }

    static Map<String, NightbreakManagedContent> missing(JavaPlugin plugin, List<? extends NightbreakManagedContent> packages) {
        var result = new LinkedHashMap<String, NightbreakManagedContent>();
        var excluded = new HashSet<String>();
        File imports = new File(plugin.getDataFolder(), "imports");
        for (var content : packages) {
            if (content == null) continue;
            String slug = content.getNightbreakSlug();
            if (slug == null || !slug.matches("[a-zA-Z0-9_-]+")) continue;
            String file = NightbreakContentManager.downloadName(slug);
            if (content.isInstalled() || content.isDownloaded() || content.isOutOfDate()
                    || new File(imports, file).exists() || new File(imports, slug + ".zip").exists()
                    || NightbreakContentManager.isUnreleased(content)
                    || result.putIfAbsent(slug, content) != null) excluded.add(slug);
        }
        excluded.forEach(result::remove);
        return result;
    }

    static CompletableFuture<String> download(JavaPlugin plugin, NightbreakPluginSpec spec, Player player,
            Supplier<? extends List<? extends NightbreakManagedContent>> packages, String slug, String catalogFile) {
        String file = catalogFile.isBlank() ? NightbreakContentManager.downloadName(slug) : catalogFile;
        var imports = new File(plugin.getDataFolder(), "imports");
        if (!validName(file, plugin.getName().toLowerCase(Locale.ROOT)) || new File(imports, file).exists())
            return CompletableFuture.completedFuture(null);
        var guard = NightbreakPluginStateRegistry.getBulkOperationGuard(plugin);
        var content = missing(plugin, packages.get()).get(slug);
        if (content == null || !linked() || !player.isOnline() || !player.hasPermission(spec.adminPermission())
                || !guard.compareAndSet(false, true)) return CompletableFuture.completedFuture(null);
        var result = new CompletableFuture<String>();
        var account = NightbreakAccount.getInstance();
        result.whenComplete((success, error) -> guard.set(false));
        var gate = NightbreakBulkDownloader.firstInstallGate(plugin);
        try {
            NightbreakContentManager.downloadAsync(plugin, slug, imports, null, gate, file,
                    () -> NightbreakAccount.getInstance() == account && player.isOnline() && player.hasPermission(spec.adminPermission())
                            && missing(plugin, packages.get()).containsKey(slug), success -> {
                        if (!success || !gate.isCurrent()) {
                            result.complete(null);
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
    static boolean apply(JavaPlugin plugin, List<String> files, Consumer<CommandSender> reload) {
        File[] staged = new File(plugin.getDataFolder(), "imports").listFiles(file ->
                file.getName().endsWith(".zip") || file.getName().endsWith(".bbmodel")
                        || new File(file, "pack.meta").isFile());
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
