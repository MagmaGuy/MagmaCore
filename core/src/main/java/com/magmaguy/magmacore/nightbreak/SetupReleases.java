package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.*;

/** One catalog across shaded plugins. Discovery belongs to the server, reading and alerts to each admin. */
final class SetupReleases {
    private final JavaPlugin plugin;
    private final SetupWizard wizard;
    private final SetupState state;
    private BukkitTask timer;
    private boolean checking;
    private long nextCheck;
    private Set<String> lastOwners = Set.of();
    private Map<String, SetupContent.Entry> catalog = Map.of();
    private Map<String, SetupContent.Entry> downloads = Map.of();
    private Map<String, Boolean> tiers = Map.of();

    Map<String, Boolean> tiers() {
        return tiers;
    }

    Map<String, SetupContent.Entry> downloads() {
        return downloads;
    }

    SetupReleases(JavaPlugin plugin, SetupWizard wizard, SetupState state) {
        this.plugin = plugin;
        this.wizard = wizard;
        this.state = state;
    }

    void start() {
        if (timer != null) return;
        // Re-evaluate the presenter and late participants cheaply between hourly requests.
        timer = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 20L * 60);
    }

    void stop() {
        if (timer != null) timer.cancel();
        timer = null;
    }

    Map<String, SetupContent.Entry> catalog() {
        return catalog;
    }

    private void tick() {
        if (checking || !NightbreakSetup.presenting(wizard)) return;
        var owners = new TreeSet<String>();
        for (var peer : NightbreakSetup.peers())
            if (Boolean.TRUE.equals(peer.call(null, "publishes"))) owners.add(peer.slug());
        if (owners.isEmpty()) return;
        if (owners.equals(lastOwners) && System.currentTimeMillis() < nextCheck) return;
        lastOwners = owners;
        nextCheck = System.currentTimeMillis() + Duration.ofMinutes(5).toMillis();
        checking = true;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            var entries = SetupContent.catalog(true);
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                checking = false;
                if (timer == null || !NightbreakSetup.presenting(wizard) || entries == null || entries.isEmpty()) return;
                publish(owners, entries);
                nextCheck = System.currentTimeMillis() + Duration.ofHours(1).toMillis();
            });
        });
    }

    // Only released IDs participate. Access changes, pack updates, reinstalls and catalog ordering
    // must not introduce a release. Keep withdrawn IDs in the history to avoid announcing them twice.
    private void publish(Set<String> owners, Map<String, SetupContent.Entry> entries) {
        var settings = state.read();
        var changes = new LinkedHashMap<String, List<String>>();
        var active = new LinkedHashMap<String, SetupContent.Entry>();
        for (var peer : NightbreakSetup.peers()) {
            String owner = peer.slug();
            if (!owners.contains(owner)) continue;
            var available = new TreeSet<String>();
            entries.forEach((slug, item) -> {
                if (owner.equals(item.owner()) && item.version() >= 0 && !item.fileName().isBlank())
                    available.add(slug);
            });
            // A partial response must not baseline an absent plugin or discard its unread packs.
            if (available.isEmpty()) {
                catalog.forEach((slug, item) -> {
                    if (owner.equals(item.owner())) active.put(slug, item);
                });
                continue;
            }
            String history = "newContent.known." + owner;
            String fresh = "newContent.fresh." + owner;
            var known = new TreeSet<>(settings.getStringList(history));
            var recent = new TreeSet<>(settings.getStringList(fresh));
            recent.retainAll(available);
            if (settings.isList(history)) {
                for (String slug : available) if (!known.contains(slug)) recent.add(slug);
            }
            if (!recent.isEmpty() && peer.call(null, "localPacks") instanceof Set<?> local)
                recent.removeAll(local);
            boolean changed = known.addAll(available);
            if (changed || !settings.isList(history)) changes.put(history, List.copyOf(known));
            if (!settings.getStringList(fresh).equals(List.copyOf(recent))) changes.put(fresh, List.copyOf(recent));
            for (String slug : recent) active.put(slug, entries.get(slug));
        }
        if (!changes.isEmpty()) state.update(s -> changes.forEach(s::set));
        boolean arrived = !catalog.keySet().containsAll(active.keySet());
        downloads = Map.copyOf(entries);
        catalog = active;
        // Share public prices with every shaded copy. Only a separate account check can grant access.
        var prices = new HashMap<String, Boolean>();
        entries.forEach((slug, item) -> prices.put(slug, item.free()));
        if (!prices.equals(tiers)) {
            tiers = Map.copyOf(prices);
            for (var peer : NightbreakSetup.peers()) peer.call(null, "catalogChanged");
        }
        if (arrived) NightbreakSetup.refreshNotices();
    }

    static String preference(Player player) {
        return "newContent.muted." + player.getUniqueId();
    }

    static String announced(Player player) {
        return "newContent.announced." + player.getUniqueId();
    }

    static String seen(Player player) {
        return "newContent.seen." + player.getUniqueId();
    }

    static void remember(YamlConfiguration state, String key, Collection<String> slugs) {
        var known = new TreeSet<>(state.getStringList(key));
        if (known.addAll(slugs)) state.set(key, List.copyOf(known));
    }

    static Set<String> unseen(YamlConfiguration state, String owner, Player player) {
        var ids = new HashSet<>(state.getStringList("newContent.fresh." + owner));
        ids.removeAll(state.getStringList(seen(player)));
        return ids;
    }

    static void collect(SetupPlan view, Player player, YamlConfiguration state, Map<String, SetupContent.Entry> catalog) {
        var visible = new HashSet<String>();
        for (var peer : view.content) {
            var ids = unseen(state, peer.slug(), player);
            if (ids.isEmpty() || !(peer.call(player, "localPacks") instanceof Set<?> local)
                    || !(peer.call(player, "missing") instanceof Set<?> missing)
                    || !(peer.call(player, "staged") instanceof Set<?> staged)) continue;
            for (String slug : ids) {
                var item = catalog.get(slug);
                if (item == null || !peer.slug().equals(item.owner()) || local.contains(slug)
                        || staged.contains(item.fileName()) || staged.contains(slug + ".zip")) continue;
                // A release can precede the version cache refresh or the plugin's importer.
                visible.add(slug);
                if (missing.contains(slug)) view.installableReleases.add(slug);
            }
        }
        visible.stream().sorted(Comparator.<String, String>comparing(id -> catalog.get(id).published()).reversed()
                .thenComparing(id -> id)).forEach(id -> view.releases.put(id, catalog.get(id)));
    }
}
