package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import static com.magmaguy.magmacore.nightbreak.NightbreakSetup.Peer;

/** One explicit install across the running plugins. The visible counts are never proof of access. */
final class SetupInstallAll {
    private final JavaPlugin plugin;
    private final SetupWizard.Session session;
    private final NightbreakAccount account;
    private final Player player;
    private final Set<String> selected;
    private final boolean releasesOnly;

    private record Pack(String slug, Peer peer, SetupContent.Entry entry) {}

    SetupInstallAll(JavaPlugin plugin, SetupWizard.Session session, NightbreakAccount account) {
        this(plugin, session, account, null);
    }

    SetupInstallAll(JavaPlugin plugin, SetupWizard.Session session, NightbreakAccount account, Set<String> selected) {
        this(plugin, session, account, selected, true);
    }

    SetupInstallAll(JavaPlugin plugin, SetupWizard.Session session, NightbreakAccount account,
                    Set<String> selected, boolean releasesOnly) {
        this.releasesOnly = releasesOnly;
        this.plugin = plugin;
        this.session = session;
        this.account = account;
        this.selected = selected == null ? null : Set.copyOf(selected);
        player = session.player;
    }

    private Map<String, Peer> candidates(Map<String, SetupContent.Entry> catalog) {
        var plan = session.snapshot();
        var candidates = plan.packs(player, catalog);
        if (selected != null) {
            candidates.keySet().retainAll(selected);
            if (releasesOnly) candidates.keySet().retainAll(plan.installableReleases);
        }
        return candidates;
    }

    private boolean valid() {
        if (account != null && account == NightbreakAccount.getInstance() && SetupContent.linked()) return true;
        session.end("§eYour Nightbreak connection changed. Reopen /nightbreak setup.");
        return false;
    }

    // Both the menu and the download use the linked server's permissions. Always check again on click.
    static CompletableFuture<Set<String>> accessible(JavaPlugin plugin, NightbreakAccount account, Set<String> slugs) {
        var queue = new ConcurrentLinkedQueue<>(slugs);
        var allowed = new ConcurrentLinkedQueue<String>();
        var workers = new ArrayList<CompletableFuture<Void>>();
        for (int i = 0; i < Math.min(3, slugs.size()); i++) {
            workers.add(CompletableFuture.runAsync(() -> {
                String slug;
                while ((slug = queue.poll()) != null) {
                    if (account != NightbreakAccount.getInstance()) throw new IllegalStateException("Account changed");
                    var info = account.checkAccess(slug);
                    if (info == null || info.isError() || !slug.equals(info.slug))
                        throw new IllegalStateException("Could not check access for " + slug);
                    if (info.hasAccess) allowed.add(slug);
                }
            }, task -> Bukkit.getScheduler().runTaskAsynchronously(plugin, task)));
        }
        var result = CompletableFuture.allOf(workers.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> Set.copyOf(allowed));
        result.whenComplete((ignored, failure) -> queue.clear());
        return result;
    }

    void start() {
        if (!valid() || !session.reserve()) return;
        player.sendMessage(selected == null || !releasesOnly ? "§6Nightbreak §8· §7Checking which missing packs you can install…"
                : "§6Nightbreak §8· §7Checking which new packs you can install…");
        session.catalog(true, catalog -> {
            if (!valid()) return;
            if (catalog == null) {
                session.end("§eCould not check the Nightbreak catalog. Please try again later.");
                return;
            }
            var candidates = candidates(catalog);
            if (selected != null && !selected.equals(candidates.keySet())) {
                session.end("§eThe selection changed. Reopen the menu to review it.");
                return;
            }
            accessible(plugin, account, candidates.keySet()).whenComplete((allowed, failure) ->
                    session.sync(() -> {
                        if (!valid()) return;
                        if (failure != null) {
                            session.end("§eCould not verify access to every pack. Nothing was installed.");
                            return;
                        }
                        if (!candidates.equals(candidates(catalog))) {
                            session.end("§eThe selection changed. Review " + (selected == null || !releasesOnly ? "/nb setup." : "/nb new."));
                            return;
                        }
                        if (allowed.isEmpty()) {
                            session.end("§7No new packs are available to this account.");
                            return;
                        }
                        var selection = new ArrayDeque<Pack>();
                        allowed.stream().sorted().forEach(slug ->
                                selection.add(new Pack(slug, candidates.get(slug), catalog.get(slug))));
                        download(selection, new SetupImports(player, selection.size()));
                    }));
        });
    }

    private void download(Deque<Pack> pending, SetupImports imports) {
        if (!valid()) return;
        if (pending.isEmpty()) {
            // A soft reload can replace the elected presenter and its sessions.
            session.end("");
            imports.start();
            return;
        }
        Pack pack = pending.removeFirst();
        Object request = pack.peer.call(player, "download", pack.slug, pack.entry.fileName());
        if (request instanceof CompletableFuture<?> future) {
            future.orTimeout(2, TimeUnit.MINUTES).whenComplete((file, failure) -> session.sync(() -> {
                if (file instanceof String filename) imports.add(pack.peer.slug(), pack.slug, filename);
                download(pending, imports);
            }));
        } else download(pending, imports);
    }
}
