package com.magmaguy.magmacore.nightbreak;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.magmaguy.magmacore.nightbreak.NightbreakSetup.Peer;
import static com.magmaguy.magmacore.nightbreak.SetupWizard.name;

/** Stage only the reviewed updates. No participant may reload until every download is finished. */
final class SetupUpdateAll {
    private final JavaPlugin plugin;
    private final SetupWizard.Session session;
    private final SetupPlan view;
    private final Set<String> selectedPacks;
    private final Set<String> selectedPlugins;
    private final NightbreakAccount account;
    private final Player player;
    private final SetupImports imports;
    private final SetupUpdateActivation result;
    private final Deque<Request> queue = new ArrayDeque<>();
    private final Map<String, List<Pack>> downloaded = new LinkedHashMap<>();
    private final Map<String, String> jars = new LinkedHashMap<>();

    private interface Request {
        Peer peer();
        Object submit(Player player);
    }

    private record Pack(Peer peer, String slug, String file, int installed, int target) implements Request {
        public Object submit(Player player) {
            return peer.call(player, "updatePack", slug, file, Integer.toString(installed));
        }
    }

    private record Jar(Peer peer, String version) implements Request {
        public Object submit(Player player) {
            return peer.call(player, "stageUpdate", version);
        }
    }

    SetupUpdateAll(JavaPlugin plugin, SetupWizard.Session session, SetupPlan view, NightbreakAccount account,
                   Set<String> selectedPacks, Set<String> selectedPlugins) {
        this.selectedPacks = Set.copyOf(selectedPacks);
        this.selectedPlugins = Set.copyOf(selectedPlugins);
        this.plugin = plugin;
        this.session = session;
        this.view = view;
        this.account = account;
        this.player = session.player;
        this.imports = new SetupImports(player, 0);
        this.result = new SetupUpdateActivation(player);
    }

    private boolean valid() {
        if (account != null && account == NightbreakAccount.getInstance() && SetupContent.linked()) return true;
        session.end("§eYour Nightbreak connection changed. Updates stopped."
                + (jars.isEmpty() && downloaded.isEmpty() ? "" : " Check staged files before restarting.")
                + " Review /nb updates.");
        return false;
    }

    void start() {
        if (!session.current() || !valid() || !session.reserve()) return;
        if (!view.updates.equals(session.snapshot().updates)) {
            session.end("§eThe updates changed. Review /nb updates.");
            return;
        }
        player.sendMessage("§6Nightbreak §8· §7Checking access and downloading updates…");
        if (selectedPacks.isEmpty()) {
            prepare(Map.of());
            return;
        }
        // The versions feed has no filenames. The full catalog pairs each file with its owner and version.
        session.catalog(true, catalog -> prepare(catalog == null ? Map.of() : catalog));
    }

    private void prepare(Map<String, SetupContent.Entry> catalog) {
        if (!valid()) return;
        for (var update : view.updates.values()) {
            if (!update.permitted()) continue;
            update.installed().forEach((slug, installed) -> {
                if (!selectedPacks.contains(slug)) return;
                var info = catalog.get(slug);
                if (info == null || !update.owner().slug().equals(info.owner())
                        || info.version() < 0 || info.version() <= installed || info.fileName().isBlank()) {
                    result.failed++;
                    return;
                }
                queue.add(new Pack(update.owner(), slug, info.fileName(), installed, info.version()));
            });
        }
        for (var update : view.updates.values()) {
            if (update.permitted() && update.version() != null && selectedPlugins.contains(update.owner().slug()))
                queue.add(new Jar(update.owner(), update.version()));
        }
        advance();
    }

    private void advance() {
        if (!valid()) return;
        while (!queue.isEmpty()) {
            var request = queue.removeFirst();
            try {
                if (request.submit(player) instanceof CompletableFuture<?> future) {
                    future.orTimeout(2, TimeUnit.MINUTES).whenComplete((value, error) -> session.sync(() -> {
                        record(request, value);
                        advance();
                    }));
                    return;
                }
            } catch (RuntimeException failure) {
                plugin.getLogger().warning("Could not stage an update for " + request.peer().slug() + ": " + failure);
            }
            result.failed++;
        }
        session.end("");
        if (downloaded.isEmpty()) activate();
        else imports.start(this::activate);
    }

    private void record(Request request, Object value) {
        String owner = request.peer().slug();
        if ("NO_ACCESS".equals(value)) {
            if (request instanceof Pack) result.locked++;
            else result.supporter++;
        } else if (request instanceof Pack pack && pack.file.equals(value)) {
            downloaded.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(pack);
            imports.add(owner, pack.slug, pack.file);
        } else if (request instanceof Jar jar && "DOWNLOADED".equals(value)) {
            jars.put(owner, jar.version);
        } else if (request instanceof Jar && "ALREADY_DOWNLOADED".equals(value)) {
            result.restart.add(name(owner));
        } else result.failed++;
    }

    private void activate() {
        // Old packs were installed before this click. Check their new versions after the import.
        var peers = new HashMap<String, Peer>();
        for (var peer : NightbreakSetup.peers()) peers.put(peer.slug(), peer);
        downloaded.forEach((slug, packs) -> {
            var peer = peers.get(slug);
            var active = peer != null && peer.call(player, "packVersions") instanceof Map<?, ?> map ? map : Map.of();
            var staged = peer != null && peer.call(player, "staged") instanceof Set<?> set ? set : Set.of();
            for (var pack : packs) {
                if (active.get(pack.slug) instanceof Integer version && version >= pack.target) result.updated++;
                else if (staged.contains(pack.file)) result.restart.add(name(slug));
                else result.failed++;
            }
        });
        // Immediate swaps can reload dependents and cancel their tasks. Register when-empty tasks last.
        var deferred = new LinkedHashMap<String, String>();
        jars.forEach((slug, version) -> {
            var peer = peers.get(slug);
            if (result.restart.contains(name(slug))) return;
            if (peer == null) result.restart.add(name(slug));
            else if (NightbreakPluginHotSwap.MODE_WHEN_EMPTY.equals(peer.call(player, "updateMode")))
                deferred.put(name(slug), version);
            else result.pending.put(name(slug), version);
        });
        result.pending.putAll(deferred);
        result.run();
    }
}
