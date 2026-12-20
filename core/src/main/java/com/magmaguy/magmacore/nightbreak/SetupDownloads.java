package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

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
        session.downloadCatalog(catalog -> {
            if (catalog == null) {
                if (owner == null) render.run();
                else session.end("§eCouldn't load the pack list. Try /nb setup again.");
                return;
            }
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
        check(checks, render);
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
        String label = verified ? verb + " all" + (count < total ? " (available to me)" : "") + " · " + count
                : verb + " available";
        String detail = (verified ? count + " of " + total + " available to you." : "Access will be checked on click.")
                + (install ? " Only missing packs." : " Only reviewed updates.") + " Affected plugins may reload.";
        session.button(page, id, "§a" + label, Material.EMERALD, detail, () -> {
            if (install) new SetupInstallAll(plugin, session, account, packs, false).start();
            else new SetupUpdateAll(plugin, session, plan, account, packs, plugins).start();
        });
    }

    void review(String owner, String filter, Set<String> packs) {
        var player = session.player;
        var root = plan.manage.get(owner);
        if (root == null || plan.content.stream().noneMatch(peer -> peer.slug().equals(owner))) {
            session.end("§eYou can no longer manage these packs.");
            return;
        }
        Runnable back = () -> session.run(root + " setup");
        Runnable render = () -> {
            session.actions.clear();
            var page = new SetupPage("Downloads", SetupWizard.name(owner), filter + "\nAll matching pages · Content only", 1);
            if (account == null && player.hasPermission("nightbreak.login")) {
                session.button(page, "link", "§aLink account for downloads", Material.EMERALD,
                        "Return to this plugin after linking.", () -> {
                            session.end("");
                            NightbreakSetup.link(player, plugin, session.inventory, "plugin-" + owner);
                        });
            } else if (account != null) {
                Runnable retry = () -> new SetupDownloads(session, session.snapshot(), plugin).review(owner, filter, packs);
                if (!missing.isEmpty() || updates.isEmpty()) button(page, true, retry);
                if (!updates.isEmpty()) button(page, false, retry);
            }
            session.button(page, "back", "Back", Material.ARROW, "Return to your selection", back);
            session.show(page);
        };
        if (account == null) render.run();
        else installs(owner, packs, render);
    }
}
