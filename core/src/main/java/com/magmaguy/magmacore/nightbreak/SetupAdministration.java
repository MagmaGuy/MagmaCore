package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.magmaguy.magmacore.nightbreak.NightbreakSetup.Peer;
import static com.magmaguy.magmacore.nightbreak.SetupWizard.icon;
import static com.magmaguy.magmacore.nightbreak.SetupWizard.name;

/** Server choices and personal preferences have different owners and permission checks. */
final class SetupAdministration {
    final SetupWizard.Session session;
    private final JavaPlugin plugin;
    private final SetupState state;
    private final Runnable settingsBack;
    final Player player;

    SetupAdministration(SetupWizard.Session session, JavaPlugin plugin, SetupState state) {
        this(session, plugin, state, session::overview);
    }

    private SetupAdministration(SetupWizard.Session session, JavaPlugin plugin, SetupState state, Runnable settingsBack) {
        this.session = session;
        this.plugin = plugin;
        this.state = state;
        this.settingsBack = settingsBack;
        player = session.player;
    }

    void settingsFrom(Runnable previous) {
        new SetupAdministration(session, plugin, state, previous).settings();
    }

    SetupPage page(String title, String heading, String body) {
        session.actions.clear();
        return new SetupPage(title, heading, body, 1);
    }

    void add(SetupPage page, String label, Material icon, String detail, Runnable action) {
        session.button(page, "item" + page.actions.size(), label, icon, detail, action);
    }

    void show(SetupPage page, Runnable back) {
        session.button(page, "back", "Back", Material.ARROW, "Return to the previous menu", back);
        session.show(page);
    }

    private void confirm(String heading, String body, String label, Runnable apply, Runnable back) {
        var next = page("Confirm", heading, body);
        add(next, label, Material.LIME_DYE, body, apply);
        show(next, back);
    }

    void settings() {
        var view = session.snapshot();
        var next = page("Settings", "Nightbreak settings", "Server changes affect everyone. Notifications are personal.");
        if (!view.configurableLanguages.isEmpty())
            add(next, "Server language", Material.WRITABLE_BOOK, "Choose a language for compatible plugins", this::languages);
        if (player.hasPermission("nightbreak.login"))
            add(next, "Nightbreak account · " + linkStatus(), Material.EMERALD, "Check subscription or change account", this::account);
        if (!view.administrators.isEmpty())
            add(next, "Automatic updates", Material.CLOCK, "Change all plugins or just one", this::automatic);
        add(next, "My notifications", Material.BELL, "Choose which optional alerts you receive", this::notifications);
        show(next, settingsBack);
    }

    void notifications() {
        var next = page("Notifications", "My notifications",
                "Updates and configuration problems stay visible. Your choices apply across logins.");
        preference(next, "Changelogs", SetupPlan.changelogPreference(player));
        preference(next, "New content", SetupReleases.preference(player));
        if (NightbreakSetup.peers().stream().anyMatch(peer -> peer.slug().equals("betterstructures"))
                && player.hasPermission("betterstructures.warn"))
            preference(next, "Structure generation", "muteStructures." + player.getUniqueId());
        if (player.hasPermission("nightbreak.install"))
            preference(next, "Plugin suggestions", "muteSuggestions." + player.getUniqueId());
        show(next, this::settings);
    }

    private void preference(SetupPage page, String label, String key) {
        boolean muted = state.read().getBoolean(key);
        add(page, label + (muted ? " §7· Off" : " §a· On"), muted ? Material.GRAY_DYE : Material.LIME_DYE,
                "Turn " + (muted ? "on" : "off") + " for you only", () -> {
                    state.update(s -> s.set(key, muted ? null : true));
                    for (var peer : NightbreakSetup.peers()) peer.call(player, "preferencesChanged");
                    notifications();
                });
    }

    private String linkStatus() {
        return !NightbreakAccount.hasToken() ? "§7Unlinked" : SetupContent.linked() ? "§aLinked" : "§eReconnect";
    }

    private void account() {
        if (!player.hasPermission("nightbreak.login")) {
            settings();
            return;
        }
        var view = session.snapshot();
        var slug = view.apiSlugs.keySet().stream().findFirst();
        if (slug.isEmpty() || !SetupContent.linked()) accountPage(null);
        else new SetupDownloads(session, view, plugin).subscription(slug.get(), this::accountPage);
    }

    private void accountPage(Boolean subscriber) {
        if (!player.hasPermission("nightbreak.login")) {
            settings();
            return;
        }
        boolean linked = SetupContent.linked();
        String status = !linked ? "Link for free to install available packs."
                : subscriber == null ? "Couldn't verify subscription access."
                : subscriber ? "Plugin updates are free. §aYour subscription enables in-game auto-updates without a restart where supported. Thanks for helping pay for our servers!"
                : SetupCopy.PLUGIN_UPDATES + " Pack access is separate.";
        var next = page("Account", "Nightbreak · " + linkStatus(), status);
        if (linked) add(next, "Check access again", Material.CLOCK, "Refresh subscription status", this::account);
        add(next, linked ? "Switch account" : "§aLink account", Material.EMERALD, "Open the secure Nightbreak link", () -> {
            session.end("");
            NightbreakSetup.link(player, plugin, session.inventory, "settings");
        });
        if (NightbreakAccount.hasToken()) {
            var account = NightbreakAccount.getInstance();
            add(next, "§cDisconnect server", Material.RED_DYE, "Disconnect all plugins", () ->
                    confirm("Disconnect this server?", "Automatic downloads will stop for all plugins until you link again.",
                            "§cDisconnect", () -> {
                                if (account == NightbreakAccount.getInstance()) session.run("nightbreaklogout");
                                else account();
                            }, this::account));
        }
        show(next, this::settings);
    }

    private void automatic() {
        var plugins = new LinkedHashMap<Peer, Boolean>();
        for (Peer peer : session.snapshot().administrators)
            if (peer.call(player, "automatic") instanceof Boolean enabled) plugins.put(peer, enabled);
        var next = page("Auto updates", "Automatic downloads",
                "Checks at startup and daily. Only packs you can access will update.\n" + SetupCopy.PLUGIN_UPDATES);
        if (plugins.size() > 1) {
            for (boolean enable : List.of(true, false)) {
                if (!plugins.containsValue(!enable)) continue;
                String label = enable ? "Enable for all" : "Disable for all";
                add(next, label, Material.REDSTONE, "Affects the listed plugins", () ->
                        confirm(label + "?", "This replaces individual settings for the listed plugins.", label,
                                () -> changeAutomatic(plugins, enable), this::automatic));
            }
        }
        plugins.forEach((peer, enabled) -> {
            Object mode = peer.call(player, "updateMode");
            String timing = "immediately".equals(mode) ? "immediately" : "when-empty".equals(mode)
                    ? "when the server empties" : "after a restart";
            add(next, name(peer.slug()) + (enabled ? " §a· On" : " §7· Off"), icon(peer.slug()),
                    "Toggle this plugin. Plugin updates apply " + timing + ".",
                    () -> changeAutomatic(Map.of(peer, enabled), !enabled));
        });
        show(next, this::settings);
    }

    private void changeAutomatic(Map<Peer, Boolean> plugins, boolean enabled) {
        var failed = new ArrayList<String>();
        plugins.forEach((peer, before) -> {
            if (!before.equals(peer.call(player, "automatic")) || before != enabled
                    && !Boolean.TRUE.equals(peer.call(player, "setAutomatic", Boolean.toString(enabled))))
                failed.add(name(peer.slug()));
        });
        if (!failed.isEmpty()) player.sendMessage("§eCheck settings for " + String.join(", ", failed) + ".");
        automatic();
    }

    private void languages() {
        var targets = session.snapshot().configurableLanguages;
        if (targets.isEmpty()) {
            settings();
            return;
        }
        session.actions.clear();
        var current = new HashSet<>(targets.values());
        var next = new SetupPage("Language", "Choose a language", "For " + names(targets.keySet()), 3);
        SetupCopy.LANGUAGES.forEach((id, language) -> session.button(next, id,
                (current.size() == 1 && current.contains(id) ? "§a" : "§f") + language.label(),
                Material.PAPER, language.heading(), () -> confirmLanguage(targets, id, language)));
        show(next, this::settings);
    }

    private void confirmLanguage(Map<Peer, String> targets, String id, SetupCopy.Language language) {
        String body = names(targets.keySet()) + "\n\n" + language.prompt();
        var next = page("Confirm", language.heading(), body);
        add(next, "§a" + language.saveLabel(), Material.LIME_DYE, body, () -> saveLanguage(targets, id));
        session.button(next, "back", language.backLabel(), Material.ARROW, "", this::languages);
        session.show(next);
    }

    private static String names(Collection<Peer> targets) {
        return String.join(", ", targets.stream().map(p -> name(p.slug())).toList());
    }

    private void saveLanguage(Map<Peer, String> targets, String language) {
        if (!session.reserve()) return;
        var ready = new ArrayList<CompletableFuture<?>>();
        for (Peer peer : targets.keySet()) {
            Object result = peer.call(player, "prepareLanguage", language);
            ready.add(result instanceof CompletableFuture<?> f ? f : CompletableFuture.completedFuture(false));
        }
        CompletableFuture.allOf(ready.toArray(CompletableFuture[]::new)).orTimeout(2, TimeUnit.MINUTES)
                .whenComplete((ignored, failure) -> session.sync(() -> {
                    if (failure != null || ready.stream().anyMatch(f -> !Boolean.TRUE.equals(f.join()))
                            || !targets.equals(session.snapshot().configurableLanguages)) {
                        session.end("§eCould not prepare the language for all plugins. Check /nb settings.");
                        return;
                    }
                    var failed = new ArrayList<String>();
                    for (Peer peer : targets.keySet())
                        if (!Boolean.TRUE.equals(peer.call(player, "saveLanguage", language))) failed.add(name(peer.slug()));
                    if (failed.isEmpty()) state.update(s -> s.set("language", language));
                    session.end(failed.isEmpty() ? "§aLanguage saved. Restart to apply."
                            : "§eSome settings changed. Could not save " + String.join(", ", failed) + ".");
                }));
    }

    void attention() {
        var notices = session.snapshot().notices;
        var next = page("Configuration", notices.isEmpty() ? "No issues detected" : "Needs attention (" + notices.size() + ")", "");
        notices.forEach((label, peer) -> add(next, "§e" + SetupCopy.shorten(label, 34), icon(peer.slug()),
                name(peer.slug()) + " · " + label, () -> notice(peer, label)));
        add(next, "Check again", Material.CLOCK, "Refresh configuration checks", this::attention);
        show(next, session::overview);
    }

    private void notice(Peer peer, String label) {
        if ("Get WorldEdit".equals(label) && session.snapshot().notices.containsKey(label)) {
            var next = page("Configuration", "BetterStructures needs WorldEdit",
                    "Install WorldEdit or FAWE and restart the server to load BetterStructures.");
            next.link("Get WorldEdit", NightbreakPluginCatalog.find("worldedit").orElseThrow().downloadPageUrl(),
                    "Open the WorldEdit download page");
            show(next, this::attention);
            return;
        }
        var info = peer.call(player, "noticeInfo", label);
        if (!peer.equals(session.snapshot().notices.get(label))) {
            attention();
            return;
        }
        String impact = info instanceof List<?> values ? values.getFirst().toString() : name(peer.slug());
        var next = page("Configuration", label, impact);
        add(next, info instanceof List<?> values ? values.get(1).toString() : "Review configuration",
                icon(peer.slug()), impact, () -> {
                    session.end("");
                    peer.call(player, "notice", label);
                });
        if (info instanceof List<?> values && values.size() > 2 && Boolean.TRUE.equals(values.get(2)))
            add(next, "Dismiss for me", Material.GRAY_DYE, "Permanently hide this optional integration reminder", () -> {
                peer.call(player, "dismissNotice", label);
                attention();
            });
        add(next, "Check again", Material.CLOCK, "Refresh configuration checks", this::attention);
        show(next, this::attention);
    }

    void explore(Collection<String> owners, String message) {
        explore(owners, message, session::overview);
    }

    void explore(Collection<String> owners, String message, Runnable back) {
        var view = session.snapshot();
        var next = page("Explore", "Explore installed content", message);
        Runnable returnToExplore = () -> explore(owners, message, back);
        view.manage.forEach((slug, root) -> {
            if (!owners.isEmpty() && !owners.contains(slug) && !slug.equals("resourcepackmanager")) return;
            new SetupGuide(this, slug, returnToExplore).discovery(next);
        });
        show(next, back);
    }

}
