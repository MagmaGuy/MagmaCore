package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.util.*;

import static com.magmaguy.magmacore.nightbreak.NightbreakSetup.Peer;

/** A permission-filtered snapshot. Source plugins suggest targets, never other suggestions recursively. */
final class SetupPlan {
    final List<Peer> pending = new ArrayList<>();
    final List<Peer> languages = new ArrayList<>();
    final List<Peer> content = new ArrayList<>();
    final Map<String, String> manage = new LinkedHashMap<>();
    final Map<String, Peer> notices = new LinkedHashMap<>();
    final Map<String, String> changelogs = new LinkedHashMap<>();
    final boolean changelogsMuted;
    final Map<String, String> updates = new LinkedHashMap<>();
    final Map<String, Set<String>> suggestions = new TreeMap<>(Comparator.comparingInt(SetupPlan::priority)
            .thenComparing(Comparator.naturalOrder()));
    final String revision;
    final String language;
    final boolean pendingPlugins;
    final boolean account;
    final boolean style;

    SetupPlan(Player player, YamlConfiguration state) {
        changelogsMuted = state.getBoolean(changelogPreference(player));
        var stamp = new StringBuilder();
        boolean requestStyle = false;
        String saved = state.getString("language", "");
        language = SetupCopy.LANGUAGES.containsKey(saved) ? saved : "";
        for (Peer peer : NightbreakSetup.peers()) {
            var view = peer.view(player);
            String slug = peer.slug();
            stamp.append(slug).append(view.get("generation"));
            if (view.containsKey("pending")) {
                pending.add(peer);
                requestStyle |= slug.equals("elitemobs");
                if (view.containsKey("language")) languages.add(peer);
                stamp.append("+").append(view.get("language"));
            }
            if (view.containsKey("manage")) manage.put(slug, view.get("manage"));
            if (view.containsKey("content")) content.add(peer);
            view.forEach((key, label) -> {
                if (key.startsWith("notice.")) notices.put(label, peer);
            });
            if (view.containsKey("notes")) changelogs.put(slug, view.get("notes"));
            if (view.containsKey("version") || view.containsKey("updates")) {
                String description = view.containsKey("version") ? "Plugin " + view.get("version") : "";
                if (view.containsKey("updates")) description += "  " + view.get("updates") + " pack update(s)";
                updates.put(slug, description.trim());
            }
            if (player.hasPermission("nightbreak.install")) view.forEach((key, source) -> {
                if (!key.startsWith("suggest.")) return;
                String target = key.substring(8);
                if (NightbreakPluginCatalog.find(target).filter(NightbreakPluginCatalog::isInstalled).isPresent()
                        || state.getBoolean("declined." + target)) return;
                if (target.equals("resourcepackmanager") && existingPackRoute()) return;
                suggestions.computeIfAbsent(target, ignored -> new LinkedHashSet<>()).add(source);
            });
        }
        style = requestStyle;
        var installed = state.getConfigurationSection("installed");
        pendingPlugins = installed != null && !installed.getKeys(false).isEmpty();
        account = !content.isEmpty() && player.hasPermission("nightbreak.login")
                && !SetupContent.linked() && !state.getBoolean("accountOffered");
        revision = stamp.append(language).append(suggestions).append(account).toString();
    }

    private static boolean existingPackRoute() {
        String pack = Bukkit.getServer().getResourcePack();
        return pack != null && !pack.isBlank() || List.of("ItemsAdder", "Oraxen", "Nexo", "ForceResourcepacks")
                .stream().anyMatch(Bukkit.getPluginManager()::isPluginEnabled);
    }

    private static int priority(String slug) {
        return switch (slug) {
            case "freeminecraftmodels" -> 0;
            case "resourcepackmanager" -> 1;
            case "betterstructures" -> 2;
            default -> 3;
        };
    }

    String benefit(String slug) {
        return switch (slug) {
            case "freeminecraftmodels" -> suggestions.get(slug).contains("EliteMobs")
                    ? "Free 3D models & mage class" : "Free 3D models";
            case "resourcepackmanager" -> "Automatic resource packs";
            case "betterstructures" -> "Elite boss shrines (free pack)";
            case "elitemobs" -> "Elite bosses, dungeons and loot";
            default -> String.join(", ", suggestions.get(slug));
        };
    }

    // Count the plugins' released packs without consulting the account or making a web request.
    // Only the install path intersects these with the catalog and checks entitlements.
    Map<String, Integer> missingCounts(Player player) {
        var counts = new LinkedHashMap<String, Integer>();
        for (Peer peer : content) {
            if (peer.call(player, "missing") instanceof Set<?> slugs)
                counts.put(peer.slug(), slugs.size());
        }
        return counts;
    }

    Map<String, Peer> packs(Player player, Map<String, SetupContent.Entry> catalog) {
        var result = new LinkedHashMap<String, Peer>();
        if (catalog == null) return result;
        for (Peer peer : content) {
            if (!(peer.call(player, "missing") instanceof Set<?> slugs)) continue;
            Object staged = peer.call(player, "staged");
            for (Object value : slugs) {
                if (value instanceof String slug && catalog.containsKey(slug)
                        && peer.slug().equals(catalog.get(slug).owner())
                        && !(staged instanceof Set<?> files && files.contains(catalog.get(slug).fileName())))
                    result.put(slug, peer);
            }
        }
        return result;
    }

    String contentUrl() {
        return NightbreakPluginCatalog.contentUrl(content.stream().map(Peer::slug).toList());
    }

    static String changelogPreference(Player player) {
        return "muteChangelogs." + player.getUniqueId();
    }
}
