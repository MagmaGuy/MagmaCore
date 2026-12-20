package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

import static com.magmaguy.magmacore.nightbreak.NightbreakSetup.Peer;
import static com.magmaguy.magmacore.nightbreak.SetupWizard.name;

/** A fresh, account-bound selection. Neither the website's anonymous groups nor cached
 * plugin access flags determine which packs the player can install. */
final class SetupLibrary {
    private static final int PAGE_SIZE = 6;
    private static final int[] PACK_SLOTS = {11, 13, 15, 29, 31, 33};
    private final JavaPlugin plugin;
    private final SetupWizard.Session session;
    private final NightbreakAccount account;
    private final Player player;
    private final List<Pack> available = new ArrayList<>();
    private boolean incomplete;

    record Pack(String slug, Peer peer, SetupContent.Entry entry, String access) {
        String title() { return entry.title(); }
        String owner() { return name(peer.slug()); }
        String description() {
            return "§b" + owner() + " §8· §a" + access
                    + (entry.description().isBlank() ? "" : "\n\n§f" + entry.description());
        }
    }

    SetupLibrary(JavaPlugin plugin, SetupWizard.Session session, NightbreakAccount account) {
        this.plugin = plugin;
        this.session = session;
        this.account = account;
        player = session.player;
    }

    private boolean valid() {
        if (account != null && account == NightbreakAccount.getInstance() && SetupContent.linked()) return true;
        session.end("§eYour Nightbreak connection changed. Try /nightbreak content again.");
        return false;
    }

    void open() {
        var waiting = new SetupPage("Content", "Checking your Nightbreak account", "Finding new packs for your plugins…", 1);
        session.button(waiting, "exit", "Close", Material.OAK_DOOR, "Return with /nightbreak content", () -> session.end(""));
        session.show(waiting);
        session.catalog(true, catalog -> {
            if (!valid()) return;
            if (catalog == null) {
                incomplete = true;
                home();
                return;
            }
            var candidates = session.snapshot().packs(player, catalog);
            var queue = new ConcurrentLinkedQueue<>(candidates.keySet());
            var results = new ConcurrentLinkedQueue<Pack>();
            var workers = new ArrayList<CompletableFuture<Void>>();
            for (int i = 0; i < Math.min(3, candidates.size()); i++) {
                workers.add(CompletableFuture.runAsync(() -> {
                    String slug;
                    while ((slug = queue.poll()) != null && account == NightbreakAccount.getInstance()) {
                        var info = account.checkAccess(slug);
                        if (info == null || !slug.equals(info.slug)) {
                            throw new IllegalStateException("Could not check access for " + slug);
                        }
                        if (info.hasAccess) results.add(new Pack(slug, candidates.get(slug), catalog.get(slug),
                                accessLabel(info.accessSource)));
                    }
                }, task -> Bukkit.getScheduler().runTaskAsynchronously(plugin, task)));
            }
            CompletableFuture.allOf(workers.toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) ->
                    session.sync(() -> {
                        if (!valid()) return;
                        var current = session.snapshot().packs(player, catalog);
                        incomplete = failure != null || !candidates.equals(current);
                        results.stream().filter(pack -> pack.peer.equals(current.get(pack.slug)))
                                .sorted(Comparator.comparing(Pack::owner).thenComparing(Pack::title, String.CASE_INSENSITIVE_ORDER)
                                        .thenComparing(Pack::slug)).forEach(available::add);
                        home();
                    }));
        });
    }

    private static String accessLabel(String source) {
        return switch (source == null ? "" : source) {
            case "free" -> "Free";
            case "patreon" -> "Patreon";
            case "itch" -> "Purchased";
            default -> "Included";
        };
    }

    private void home() {
        if (!valid()) return;
        session.actions.clear();
        Map<String, List<Pack>> groups = new LinkedHashMap<>();
        for (Pack pack : available) groups.computeIfAbsent(pack.peer.slug(), key -> new ArrayList<>()).add(pack);
        String body = incomplete ? "§eI couldn't check every pack. Refresh to try again."
                : available.isEmpty() ? "There are no new packs for your running plugins."
                : "Choose a plugin to browse its packs or install everything below.";
        if (session.snapshot().pendingPlugins)
            body += "\n§eRestart to load new plugins, then reopen /nightbreak content for their packs.";
        var page = new SetupPage("Content setup", "Your Nightbreak content", body, 1);
        if (!available.isEmpty() && !incomplete) installButton(page, available, 13);
        String browse = page.link("§bBrowse on Nightbreak", session.snapshot().contentUrl(), "View pictures and previews for your plugins");
        page.position(browse, 22);
        int i = 0;
        for (var group : groups.entrySet()) {
            String id = "group" + i;
            var packs = group.getValue();
            session.button(page, id, "§b" + name(group.getKey()) + " §7(" + packs.size() + ")", icon(group.getKey()),
                    "Browse individual packs for " + name(group.getKey()), () -> browse(packs, 0));
            int spacing = groups.size() <= 4 ? 2 : 1;
            page.position(id, 31 - (groups.size() - 1) * spacing / 2 + i++ * spacing);
        }
        if (incomplete || available.isEmpty()) {
            session.button(page, "refresh", "§bRefresh", Material.CLOCK, "Check access again", session::content);
            page.position("refresh", 13);
        }
        session.button(page, "exit", "Done", Material.OAK_DOOR, "Return with /nightbreak content", () -> session.end(""));
        page.position("exit", 49);
        session.show(page);
    }

    private static Material icon(String slug) {
        return switch (slug) {
            case "elitemobs" -> Material.DIAMOND_SWORD;
            case "betterstructures" -> Material.BRICKS;
            case "freeminecraftmodels" -> Material.ARMOR_STAND;
            case "eternaltd" -> Material.BOW;
            case "cannonrtp" -> Material.ENDER_PEARL;
            default -> Material.CHEST;
        };
    }

    private void browse(List<Pack> packs, int index) {
        if (!valid()) return;
        session.actions.clear();
        int pages = (packs.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        String counter = pages > 1 ? "  §b" + (index + 1) + "/" + pages : "";
        var page = new SetupPage("Packs" + counter, packs.getFirst().owner(), "Choose a pack to see what it adds.", 1);
        int start = index * PAGE_SIZE;
        for (int i = start; i < Math.min(start + PAGE_SIZE, packs.size()); i++) {
            var pack = packs.get(i);
            String id = "pack" + i;
            String label = pack.title();
            if (!session.inventory && label.length() > 33) label = label.substring(0, 32).stripTrailing() + "…";
            session.button(page, id, "§f" + label, Material.BOOK,
                    "§e" + pack.title() + "\n" + pack.description(), () -> detail(packs, index, pack));
            page.position(id, PACK_SLOTS[i - start]);
        }
        if (index > 0) {
            session.button(page, "previous", "Previous", Material.ARROW, "Previous page", () -> browse(packs, index - 1));
            page.position("previous", 47);
        }
        if (index + 1 < pages) {
            session.button(page, "next", "Next", Material.ARROW, "Next page", () -> browse(packs, index + 1));
            page.position("next", 51);
        }
        if (!incomplete && packs.size() > 1) installButton(page, packs, 49);
        session.button(page, "back", "Back", Material.ARROW, "All plugins", this::home);
        session.show(page);
    }

    private void detail(List<Pack> packs, int index, Pack pack) {
        if (!valid()) return;
        session.actions.clear();
        var page = new SetupPage("Pack details", pack.title(), pack.description(), 1);
        installButton(page, List.of(pack), 31);
        session.button(page, "back", "Back", Material.ARROW, pack.owner(), () -> browse(packs, index));
        session.show(page);
    }

    private void installButton(SetupPage page, List<Pack> selection, int slot) {
        boolean single = selection.size() == 1;
        String label = single ? "Install pack" : "Install all " + selection.size() + " packs";
        String detail = single ? selection.getFirst().title() : "Install all new packs in this list, across every page.";
        session.button(page, "install", "§a" + label, Material.EMERALD, detail + "\nAffected plugins will reload.",
                () -> install(selection));
        page.position("install", slot);
    }

    private void install(List<Pack> selection) {
        if (!valid() || !session.reserve()) return;
        player.sendMessage("§6Nightbreak §8· §7Installing " + (selection.size() == 1
                ? selection.getFirst().title() : selection.size() + " packs") + "…");
        session.catalog(true, catalog -> {
            if (!valid()) return;
            var current = session.snapshot().packs(player, catalog);
            for (Pack pack : selection) {
                if (!pack.peer.equals(current.get(pack.slug)) || !pack.entry.equals(catalog.get(pack.slug))) {
                    session.end("§eThe selection changed. Review /nightbreak content.");
                    return;
                }
            }
            download(new ArrayDeque<>(selection), new SetupImports(player, selection.size()));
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
            future.whenComplete((file, failure) -> session.sync(() -> {
                if (file instanceof String filename) imports.add(pack.peer.slug(), pack.slug, filename);
                download(pending, imports);
            }));
        } else download(pending, imports);
    }
}
