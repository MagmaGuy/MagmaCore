package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Preview access without downloading anything. Unknown decisions stay actionable.
 * Install and update handlers revalidate the account, permissions and files on click. */
final class SetupDownloads {
    private final SetupWizard.Session session;
    private final SetupPlan plan;
    private final JavaPlugin plugin;
    private final NightbreakAccount account;
    private final Set<String> missing = new LinkedHashSet<>();
    private final Set<String> updates = new LinkedHashSet<>();
    private final Set<String> jars = new LinkedHashSet<>();
    private Map<String, SetupContent.Entry> catalog = Map.of();
    private final Map<Key, Boolean> access = new HashMap<>();
    private record Key(String id, boolean jar) {}

    SetupDownloads(SetupWizard.Session session, SetupPlan plan, JavaPlugin plugin) {
        this.session = session;
        this.plan = plan;
        this.plugin = plugin;
        account = SetupContent.linked() ? NightbreakAccount.getInstance() : null;
    }

    void installs(String owner, Set<String> filter, Runnable render) {
        if (owner != null) collectUpdates(owner, filter);
        session.downloadCatalog(filter == null ? Set.of() : filter, catalog -> {
            if (catalog == null) {
                if (owner == null) render.run();
                else session.end("§eCouldn't load the pack list. Try /nb setup again.");
                return;
            }
            this.catalog = catalog;
            plan.packs(session.player, catalog).forEach((id, peer) -> {
                if (owner == null || owner.equals(peer.slug()) && filter.contains(id)) missing.add(id);
            });
            var checks = new ArrayList<Key>();
            for (var id : missing) {
                if (catalog.get(id).free()) access.put(new Key(id, false), true);
                else checks.add(new Key(id, false));
            }
            updates.forEach(id -> checks.add(new Key(id, false)));
            check(checks, render);
        });
    }

    private void collectUpdates(String owner, Set<String> filter) {
        plan.updates.forEach((slug, update) -> {
            if (!update.permitted() || owner != null && !owner.equals(slug)) return;
            for (String id : update.installed().keySet())
                if (filter == null || filter.contains(id)) updates.add(id);
            if (owner == null && update.version() != null) jars.add(slug);
        });
    }

    void updates(Runnable render) {
        collectUpdates(null, null);
        var checks = new ArrayList<Key>();
        jars.forEach(id -> checks.add(new Key(id, true)));
        updates.forEach(id -> checks.add(new Key(id, false)));
        if (updates.isEmpty()) check(checks, render);
        else session.downloadCatalog(updates, entries -> {
            if (entries != null) catalog = entries;
            check(checks, render);
        });
    }

    void subscription(String slug, Consumer<Boolean> render) {
        Key key = new Key(slug, true);
        check(List.of(key), () -> render.accept(access.get(key)));
    }

    private void check(List<Key> keys, Runnable render) {
        if (account == null || keys.isEmpty()) {
            render.run();
            return;
        }
        var remaining = new ConcurrentLinkedQueue<>(keys);
        var answers = new ConcurrentHashMap<Key, Boolean>();
        var workers = new ArrayList<CompletableFuture<Void>>();
        for (int i = 0; i < Math.min(3, keys.size()); i++) {
            workers.add(CompletableFuture.runAsync(() -> {
                Key key;
                while ((key = remaining.poll()) != null && account == NightbreakAccount.getInstance()) {
                    String slug = key.jar ? plan.apiSlugs.getOrDefault(key.id, key.id) : key.id;
                    var info = account.checkAccess(slug, key.jar);
                    if (info != null && !info.isError() && slug.equals(info.slug)) answers.put(key, info.hasAccess);
                    else break;
                }
            }, task -> Bukkit.getScheduler().runTaskAsynchronously(plugin, task)));
        }
        CompletableFuture.allOf(workers.toArray(CompletableFuture[]::new)).orTimeout(3, TimeUnit.SECONDS)
                .whenComplete((ignored, failure) -> {
                    remaining.clear();
                    session.sync(() -> {
                        if (account != NightbreakAccount.getInstance() || !SetupContent.linked()) {
                            session.end("§eNightbreak account changed. Please reopen the menu.");
                            return;
                        }
                        access.putAll(answers);
                        render.run();
                    });
                });
    }

    private Set<String> eligible(Set<String> ids, boolean jar) {
        var result = new LinkedHashSet<>(ids);
        result.removeIf(id -> Boolean.FALSE.equals(access.get(new Key(id, jar))));
        return result;
    }

    void button(SetupPage page, boolean install, Runnable retry) {
        var packs = eligible(install ? missing : updates, false);
        var plugins = install ? Set.<String>of() : eligible(jars, true);
        int total = install ? missing.size() : updates.size() + jars.size();
        int count = packs.size() + plugins.size();
        String id = install ? "install" : "updateAll";
        String verb = install ? "Install" : "Update";
        boolean verified = packs.stream().allMatch(key -> access.containsKey(new Key(key, false)))
                && plugins.stream().allMatch(key -> access.containsKey(new Key(key, true)));
        if (count == 0) {
            session.button(page, id, total == 0 ? "§7No downloads · Check again" : "§7" + verb + " all · No access",
                    Material.BARRIER, "Click to check availability again.", retry);
            return;
        }
        String label = verified ? verb + " all" + (count < total ? " available to me" : "") + " · " + count
                : verb + " available";
        String detail = (verified ? count + " of " + total + " available to you." : "Access will be checked on click.")
                + (install ? " Only missing packs across all pages." : " Only reviewed updates across all pages.") + " Affected plugins may reload.";
        session.button(page, id, "§a" + label, Material.EMERALD, detail, () -> {
            if (install) new SetupInstallAll(plugin, session, account, packs, false).start();
            else new SetupUpdateAll(plugin, session, plan, account, packs, plugins).start();
        });
    }

    boolean hasPackUpdates() {
        return !updates.isEmpty();
    }

    boolean manualDownload(String slug) {
        return account == null || Boolean.FALSE.equals(access.get(new Key(slug, true)));
    }

    private static final int PAGE_SIZE = 4;

    private String title(String id) {
        var entry = catalog.get(id);
        return entry == null ? id : entry.title().replaceFirst("(?i)\\s*\\((free|premium)\\)$", "");
    }

    int clampPage(int page) {
        return Math.clamp(page, 0, Math.max(0, (missing.size() + updates.size() - 1) / PAGE_SIZE));
    }

    // Keep unavailable packs in the review. Only the download selection is filtered by access.
    void packRows(SetupPage page, int index, IntConsumer turn) {
        var ids = new ArrayList<String>();
        var byTitle = Comparator.comparing(this::title, String.CASE_INSENSITIVE_ORDER).thenComparing(id -> id);
        ids.addAll(updates.stream().sorted(byTitle).toList());
        ids.addAll(missing.stream().sorted(byTitle).toList());
        int first = index * PAGE_SIZE;
        int end = Math.min(first + PAGE_SIZE, ids.size());
        for (String id : ids.subList(first, end)) {
            boolean install = missing.contains(id);
            Boolean allowed = access.get(new Key(id, false));
            var entry = catalog.get(id);
            String detail = (entry == null ? "" : SetupWizard.name(entry.owner()) + "\n") + title(id) + "\n";
            if (account == null || Boolean.FALSE.equals(allowed)) {
                String label = account == null ? "Preview" : install ? "Locked" : "Locked update";
                page.link("§6" + label + " §7· §f" + SetupCopy.shorten(title(id), 32 - label.length()),
                        "https://nightbreak.io/content/" + id + "/",
                        detail + (account == null ? "Preview on Nightbreak." : "View access options on Nightbreak."));
                continue;
            }
            String action = install ? "Install" : "Update";
            session.button(page, "pack-" + id, "§a" + action + " §7· §f" + SetupCopy.shorten(title(id), 24),
                    install ? Material.CHEST : Material.CLOCK,
                    detail + (allowed == null ? "Access will be checked on click. " : "")
                            + action + " only this pack. Its plugin may reload.",
                    () -> {
                        if (install) new SetupInstallAll(plugin, session, account, Set.of(id), false).start();
                        else new SetupUpdateAll(plugin, session, plan, account, Set.of(id), Set.of()).start();
                    });
        }
        if (index > 0) session.button(page, "previous", "Previous page", Material.ARROW, "", () -> turn.accept(index - 1));
        if (end < ids.size()) session.button(page, "next", "Next page", Material.ARROW, "", () -> turn.accept(index + 1));
    }

    void review(String owner, String filter, Set<String> packs) {
        var root = plan.manage.get(owner);
        if (root == null || plan.content.stream().noneMatch(peer -> peer.slug().equals(owner))) {
            session.end("§eYou can no longer manage these packs.");
            return;
        }
        Runnable retry = () -> new SetupDownloads(session, session.snapshot(), plugin).review(owner, filter, packs);
        if (account == null) {
            // Linking and Back must work even when the public catalog can't be reached.
            catalog = session.cachedDownloads();
            collectUpdates(owner, packs);
            for (var peer : plan.content) {
                if (peer.slug().equals(owner) && peer.call(session.player, "missing") instanceof Set<?> local)
                    for (String id : packs) if (local.contains(id)) missing.add(id);
            }
            reviewPage(owner, filter, root, retry, 0);
        } else installs(owner, packs, () -> reviewPage(owner, filter, root, retry, 0));
    }

    private void reviewPage(String owner, String filter, String root, Runnable retry, int index) {
        session.actions.clear();
        var summary = new ArrayList<String>();
        if (!missing.isEmpty()) summary.add(missing.size() + (missing.size() == 1 ? " missing pack" : " missing packs"));
        if (!updates.isEmpty()) summary.add(updates.size() + (updates.size() == 1 ? " pack update" : " pack updates"));
        int pages = (missing.size() + updates.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        String heading = SetupWizard.name(owner) + (pages > 1 ? " §7· Page " + (index + 1) + "/" + pages : "");
        var page = new SetupPage("Review packs", heading, filter + "\n" + String.join(" · ", summary), 1);
        if (account == null && session.player.hasPermission("nightbreak.login")) {
            session.button(page, "link", "§aLink account for downloads", Material.EMERALD,
                    "Return to this plugin after linking.", () -> {
                        if (session.parent != null) session.parent.beforeLink().run();
                        session.end("");
                        NightbreakSetup.link(session.player, plugin, session.inventory, "plugin-" + owner);
                    });
        } else if (account != null) {
            if (!missing.isEmpty() || updates.isEmpty()) button(page, true, retry);
            if (!updates.isEmpty()) button(page, false, retry);
        }
        packRows(page, index, next -> reviewPage(owner, filter, root, retry, next));
        session.button(page, "back", "Back", Material.ARROW, "Return to your selection",
                () -> session.backToParent(() -> session.run(root + " setup")));
        session.show(page);
    }
}
