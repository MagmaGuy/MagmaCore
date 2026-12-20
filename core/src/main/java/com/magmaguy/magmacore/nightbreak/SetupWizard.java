package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.dialog.DialogManager;
import com.magmaguy.magmacore.util.SpigotMessage;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static com.magmaguy.magmacore.nightbreak.NightbreakSetup.Peer;

/** Only the elected presenter owns sessions. Every button is bound to the player and the displayed page. */
final class SetupWizard implements Listener {
    private static final long TTL = Duration.ofMinutes(10).toMillis();
    private final JavaPlugin plugin;
    private final SetupState state;
    final SetupReleases releases;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private Session writing;
    private long busyUntil;
    private volatile boolean closed;

    SetupWizard(JavaPlugin plugin) {
        this.plugin = plugin;
        state = new SetupState(plugin);
        releases = new SetupReleases(plugin, this, state);
    }

    private SetupPlan plan(Player player) {
        return new SetupPlan(player, state.read(), releases.catalog());
    }

    boolean invite(Player player) {
        var settings = state.read();
        var plan = new SetupPlan(player, settings, releases.catalog());
        // A monitor can finish minutes after the setup invite. Only deduplicate updates within this login.
        if (!plan.updates.isEmpty() && !player.hasMetadata(NightbreakSetup.UPDATES_SHOWN)) {
            prompt(player, "Updates available §7· §f" + plan.updateLabel(), "Review", "/nightbreak updates");
            player.setMetadata(NightbreakSetup.UPDATES_SHOWN, new FixedMetadataValue(plugin, true));
        }
        if (sessions.containsKey(player.getUniqueId())) return false;
        if (plan.pending.isEmpty() && !plan.newContentMuted && !plan.releases.isEmpty()) {
            String key = SetupReleases.announced(player);
            var fresh = new LinkedHashSet<>(plan.releases.keySet());
            fresh.removeAll(settings.getStringList(key));
            if (!fresh.isEmpty()) {
                prompt(player, fresh.size() + (fresh.size() == 1 ? " new content pack" : " new content packs"),
                        "Explore", "/nightbreak new");
                state.update(s -> SetupReleases.remember(s, key, fresh));
            }
        }
        if (player.hasMetadata(NightbreakSetup.INVITED)) return false;
        if (!plan.pending.isEmpty() && settings.getLong("later") <= System.currentTimeMillis()) {
            prompt(player, "Finish server setup", "Set up", "/nightbreak setup",
                    "Later", "Remind me in seven days", "/nightbreak later");
            return true;
        }
        String noticeKey = "announcedNotices." + player.getUniqueId();
        String changelogKey = "announcedChangelogs." + player.getUniqueId();
        String notices = plan.notices.isEmpty() ? null : digest(plan.notices.keySet());
        String changelogs = plan.changelogsMuted || plan.changelogs.isEmpty() ? null : digest(plan.changelogs);
        boolean needsAttention = notices != null && !notices.equals(settings.getString(noticeKey));
        boolean unread = changelogs != null && !changelogs.equals(settings.getString(changelogKey));
        if (needsAttention) prompt(player, "Server configuration needs attention", "Review", "/nightbreak attention");
        if (unread) prompt(player, "Changelogs", "Read", "/nightbreak changelogs",
                "Never show again", "Turn off your changelog reminders for all plugins permanently", "/nightbreak changelogs off");
        if (needsAttention || unread) state.update(s -> {
            if (needsAttention) s.set(noticeKey, notices);
            if (unread) s.set(changelogKey, changelogs);
        });
        return needsAttention || unread;
    }

    private static String digest(Object value) {
        return UUID.nameUUIDFromBytes(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private static void prompt(Player player, String message, String label, String action) {
        prompt(player, message, label, action, null, null, null);
    }

    private static void prompt(Player player, String message, String label, String action,
                               String option, String hover, String command) {
        if (SetupPage.inventoryClient(player)) {
            player.sendMessage("§6Nightbreak §8· §f" + message + " §a" + action
                    + (command == null ? "" : " §7· " + option + " " + command));
            return;
        }
        var line = SpigotMessage.simpleMessage("&6Nightbreak &8· &f" + message + " ");
        line.addExtra(SpigotMessage.commandHoverMessage("&b[" + label + "]", "&7" + action, action));
        if (command != null) line.addExtra(SpigotMessage.commandHoverMessage(" &7[" + option + "]", "&7" + hover, command));
        player.spigot().sendMessage(line);
    }

    boolean guide(Player player, List<String> request) {
        if (writing != null && System.currentTimeMillis() < busyUntil) return false;
        if ("explore".equals(request.getFirst()) && sessions.containsKey(player.getUniqueId())) return false;
        forget(player);
        var session = new Session(player, SetupPage.inventoryClient(player), plan(player));
        sessions.put(player.getUniqueId(), session);
        if (request.getFirst().equals("explore"))
            session.admin.explore(request.subList(2, request.size()), request.get(1));
        else if (request.get(2).equals("help")) new SetupGuide(session.admin, request.get(1)).help(0);
        else session.admin.guide(request.get(1));
        return true;
    }

    void review(Player player, String owner, String filter, Set<String> packs) {
        if (writing != null && System.currentTimeMillis() < busyUntil) {
            player.sendMessage("§eSetup is busy. Please try again shortly.");
            return;
        }
        forget(player);
        var view = plan(player);
        var session = new Session(player, SetupPage.inventoryClient(player), view);
        sessions.put(player.getUniqueId(), session);
        new SetupDownloads(session, view, plugin).review(owner, filter, packs);
    }

    void command(Player player, List<String> args) {
        String verb = args.isEmpty() ? "" : args.getFirst().toLowerCase(Locale.ROOT);
        if (verb.equals("act")) {
            Session session = sessions.get(player.getUniqueId());
            if (session != null && !session.inventory && args.size() >= 3 && args.size() <= 4)
                session.click(args.get(1), args.get(2), args.size() == 4 ? args.get(3) : "");
            return;
        }
        var plan = plan(player);
        if (plan.pending.isEmpty() && plan.manage.isEmpty() && plan.changelogs.isEmpty() && plan.notices.isEmpty() && plan.content.isEmpty()
                && !player.hasPermission("nightbreak.plugins")
                && !(verb.equals("notifications") && player.hasPermission("betterstructures.warn"))) {
            player.sendMessage("§cYou don't have permission to configure Nightbreak plugins.");
            return;
        }
        if (verb.equals("later")) {
            if (plan.pending.isEmpty()) {
                player.sendMessage("§7First-time setup is already complete.");
                return;
            }
            state.update(s -> s.set("later", System.currentTimeMillis() + Duration.ofDays(7).toMillis()));
            player.sendMessage("§7First-time setup reminders paused for a week. Resume with §f/nightbreak setup§7.");
            return;
        }
        if (verb.equals("changelogs") && args.size() > 1 && !args.get(1).equalsIgnoreCase("inventory")) {
            if (args.size() == 2 && (args.get(1).equalsIgnoreCase("off") || args.get(1).equalsIgnoreCase("on")))
                setChangelogReminders(player, args.get(1).equalsIgnoreCase("on"));
            else player.sendMessage("§7/nightbreak changelogs [on|off|inventory]");
            return;
        }
        if (verb.equals("new") && args.size() > 1 && !args.get(1).equalsIgnoreCase("inventory")) {
            if (args.size() == 2 && (args.get(1).equalsIgnoreCase("off") || args.get(1).equalsIgnoreCase("on")))
                setContentAlerts(player, args.get(1).equalsIgnoreCase("on"));
            else player.sendMessage("§7/nightbreak new [on|off|inventory]");
            return;
        }
        if (!List.of("", "setup", "content", "updates", "new", "changelogs", "settings", "attention", "notifications", "explore").contains(verb)) {
            player.sendMessage("§7/nightbreak [setup|updates|new|changelogs|plugins|settings|attention|explore]");
            return;
        }
        if (writing != null && System.currentTimeMillis() < busyUntil) {
            player.sendMessage("§eNightbreak is already applying a selection. Try again shortly.");
            return;
        }
        forget(player);
        boolean inventory = args.contains("inventory") || SetupPage.inventoryClient(player);
        var session = new Session(player, inventory, plan);
        sessions.put(player.getUniqueId(), session);
        if (verb.isEmpty()) session.overview();
        else if (verb.equals("settings")) session.admin.settings();
        else if (verb.equals("notifications")) session.admin.notifications();
        else if (verb.equals("attention")) session.admin.attention();
        else if (verb.equals("explore")) session.admin.explore(List.of(), "");
        else if (verb.equals("content")) session.setup();
        else if (verb.equals("updates")) session.updates();
        else if (verb.equals("new")) session.newContent(0);
        else if (verb.equals("changelogs")) session.changelogs();
        else session.begin();
    }

    private void setContentAlerts(Player player, boolean enabled) {
        state.update(s -> s.set(SetupReleases.preference(player), enabled ? null : true));
        player.sendMessage(enabled ? "§aNew content alerts are back on for you."
                : "§7New content alerts are off for you. Turn them back on with §f/nb new on§7.");
    }

    private void setChangelogReminders(Player player, boolean enabled) {
        state.update(s -> s.set(SetupPlan.changelogPreference(player), enabled ? null : true));
        player.sendMessage(enabled ? "§aChangelog reminders are back on for you."
                : "§7Changelog reminders are off for you across all plugins. Turn them back on with §f/nightbreak changelogs on§7.");
    }

    void forget(Player player) {
        Session previous = sessions.remove(player.getUniqueId());
        if (previous != null) {
            previous.release();
            previous.dismiss();
        }
    }

    void close() {
        closed = true;
        releases.stop();
        HandlerList.unregisterAll(this);
        for (var session : List.copyOf(sessions.values())) session.dismiss();
        sessions.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SetupPage page)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !event.isLeftClick() && !event.isRightClick()
                || event.isShiftClick()) return;
        String id = page.slots.get(event.getRawSlot());
        if (id == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            Session session = sessions.get(player.getUniqueId());
            if (session != null && session.inventory && session.page == page
                    && player.getOpenInventory().getTopInventory().getHolder() == page)
                session.click(page.token, id, "");
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof SetupPage) event.setCancelled(true);
    }

    @EventHandler
    public void close(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof SetupPage page)) return;
        var session = sessions.get(event.getPlayer().getUniqueId());
        if (session != null && session.page == page) sessions.remove(event.getPlayer().getUniqueId());
    }

    enum Step { LANGUAGE, STYLE, PLUGINS, CONFIRM, ACCOUNT }

    final class Session {
        final Player player;
        final boolean inventory;
        final SetupPlan initial;
        final SetupAdministration admin;
        final List<Step> steps = new ArrayList<>();
        final Set<String> selected = new LinkedHashSet<>();
        final List<String> installed = new ArrayList<>();
        final List<String> failed = new ArrayList<>();
        final List<String> targets = new ArrayList<>();
        final Map<String, Runnable> actions = new HashMap<>();
        long expires;
        SetupPage page;
        int position;
        String style = "";
        String language;
        String summary = "";
        boolean worldEdit;
        boolean confirming;

        Session(Player player, boolean inventory, SetupPlan initial) {
            this.player = player;
            this.inventory = inventory;
            this.initial = initial;
            this.admin = new SetupAdministration(this, plugin, state);
            language = initial.language;
            expires = System.currentTimeMillis() + TTL;
            Bukkit.getScheduler().runTaskLater(plugin, this::expire, TTL / 50);
        }

        private void expire() {
            if (sessions.get(player.getUniqueId()) != this) return;
            long remaining = expires - System.currentTimeMillis();
            if (remaining > 0) Bukkit.getScheduler().runTaskLater(plugin, this::expire, Math.max(1L, remaining / 50));
            else {
                if (writing == this) player.sendMessage("§eNightbreak timed out. Check staged files and reopen /nb.");
                forget(player);
            }
        }

        boolean current() {
            return !closed && player.isOnline() && sessions.get(player.getUniqueId()) == this
                    && System.currentTimeMillis() < expires && NightbreakSetup.presenting(SetupWizard.this);
        }

        void dismiss() {
            SetupPage previous = page;
            page = null;
            if (previous == null) return;
            if (inventory && player.getOpenInventory().getTopInventory().getHolder() == previous) player.closeInventory();
            else DialogManager.clearOwnedDialog(player, previous);
        }

        void show(SetupPage next) {
            if (!current()) return;
            page = next;
            if (inventory) page.chest(player);
            else page.dialog(player);
        }

        void click(String token, String id, String bits) {
            if (!current() || page == null || !page.token.equals(token)) return;
            if (inventory && id.startsWith("toggle")) {
                int i = Integer.parseInt(id.substring(6));
                var choice = page.choices.get(i);
                if (!selected.add(choice.slug())) selected.remove(choice.slug());
                page.choices.set(i, new SetupPage.Choice(choice.slug(), choice.name(), choice.benefit(), !choice.selected()));
                page.draw();
                return;
            }
            var button = page.actions.stream().filter(b -> b.id().equals(id)).findFirst().orElse(null);
            if (button == null) return;
            if (!inventory && !page.choices.isEmpty()) {
                if (!bits.matches("[01]{" + page.choices.size() + "}")) return;
                selected.clear();
                for (int i = 0; i < bits.length(); i++) if (bits.charAt(i) == '1') selected.add(page.choices.get(i).slug());
            }
            if (!inventory) DialogManager.forgetDialogOwner(player, page);
            dismiss();
            if (button.url() != null) {
                if (inventory) player.spigot().sendMessage(SpigotMessage.hoverLinkMessage("&b&n" + button.url(),
                        "&7" + button.detail(), button.url()));
                forget(player);
                return;
            }
            Runnable action = actions.get(id);
            if (action != null) runAction(action);
        }

        private void runAction(Runnable action) {
            try {
                action.run();
            } catch (RuntimeException | LinkageError failure) {
                // A failed participant must never leave the server-wide writer locked.
                end("§eNightbreak couldn't finish this action. Check the console and reopen /nb.");
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Nightbreak menu action failed", failure);
            }
        }

        void begin() {
            if (initial.pending.isEmpty()) {
                setup();
                return;
            }
            var folders = new FirstInstall.Folders(plugin);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                var missing = folders.missing(initial.suggestions.keySet());
                sync(() -> {
                    if (!initial.languages.isEmpty() && language.isEmpty()) steps.add(Step.LANGUAGE);
                    if (initial.style) steps.add(Step.STYLE);
                    for (String slug : initial.suggestions.keySet()) if (missing.contains(slug)) targets.add(slug);
                    selected.addAll(targets);
                    if (!targets.isEmpty()) steps.add(Step.PLUGINS);
                    if (steps.isEmpty()) steps.add(Step.CONFIRM);
                    if (initial.account) steps.add(Step.ACCOUNT);
                    render();
                });
            });
        }

        void sync(Runnable action) {
            if (!closed) Bukkit.getScheduler().runTask(plugin, () -> {
                if (current()) {
                    // A long download queue may outlast the original menu. Renew only on progress.
                    if (writing == this) expires = busyUntil = System.currentTimeMillis() + TTL;
                    runAction(action);
                }
            });
        }

        void button(SetupPage p, String id, String name, Material material, String detail, Runnable action) {
            p.button(id, name, material, detail);
            actions.put(id, action);
        }

        String title() {
            return (steps.get(position) == Step.STYLE ? "EliteMobs" : "Server setup")
                    + (steps.size() > 1 ? "  §b" + (position + 1) + "/" + steps.size() : "");
        }

        void render() {
            actions.clear();
            SetupPage next;
            if (confirming || steps.get(position) == Step.CONFIRM) {
                next = new SetupPage(title(), "Save server setup", selection(), 2);
                button(next, "save", "§aSave setup", Material.LIME_DYE, selection(), this::commit);
            } else switch (steps.get(position)) {
                case LANGUAGE -> {
                    next = new SetupPage(title(), "Choose a language for Nightbreak plugins", "", 3);
                    SetupCopy.LANGUAGES.forEach((key, option) ->
                            button(next, key, (key.equals(language.isEmpty() ? "english" : language) ? "§a" : "§f") + option.label(),
                                    Material.BOOK, option.heading(), () -> {
                                        language = key;
                                        advance();
                                    }));
                }
                case STYLE -> {
                    next = new SetupPage(title(), "Choose a play style", SetupCopy.styles(), 1);
                    SetupCopy.STYLES.forEach((key, preset) ->
                            button(next, key, preset.label(), preset.icon(), preset.detail(), () -> {
                                style = key;
                                advance();
                            }));
                }
                case PLUGINS -> {
                    boolean one = targets.size() == 1;
                    String slug = targets.getFirst();
                    next = new SetupPage(title(), "Highly recommended free plugin" + (one ? "" : "s")
                            + " §fby §6MagmaGuy", one ? "§b" + name(slug) + "  §8•  §f" + initial.benefit(slug) : "", 2);
                    if (!one) for (String target : targets)
                        next.choices.add(new SetupPage.Choice(target, name(target), initial.benefit(target), selected.contains(target)));
                    button(next, "install", one ? "§aInstall for free" : "§aInstall selected", Material.EMERALD,
                            (one ? name(slug) + " · " + initial.benefit(slug) + "\n" : "") + "Save setup and download. Restart when ready.", this::commit);
                    button(next, "skip", one ? "Skip" : "Skip plugins", Material.GRAY_DYE, "Save setup without installing plugins", () -> {
                        selected.clear();
                        commit();
                    });
                }
                case ACCOUNT -> {
                    account();
                    return;
                }
                default -> throw new IllegalStateException();
            }
            if (confirming || position > 0) button(next, "back", "Back", Material.ARROW, "Keep my choices", () -> {
                if (confirming) confirming = false;
                else position--;
                render();
            });
            show(next);
        }

        void advance() {
            if (position + 1 >= steps.size() || steps.get(position + 1) == Step.ACCOUNT) confirming = true;
            else position++;
            render();
        }

        String selection() {
            var names = initial.pending.stream().map(p -> name(p.slug())).toList();
            return String.join(", ", names)
                    + (language.isEmpty() ? "" : "\n" + SetupCopy.LANGUAGES.get(language).heading())
                    + (style.isEmpty() ? "" : "\n" + SetupCopy.STYLES.get(style).label());
        }

        boolean reserve() {
            if (writing != null && System.currentTimeMillis() < busyUntil) {
                end("§eSomeone is already applying setup. Try /nightbreak again shortly.");
                return false;
            }
            writing = this;
            expires = busyUntil = System.currentTimeMillis() + TTL;
            return true;
        }

        void release() {
            if (writing == this) writing = null;
        }

        void end(String message) {
            release();
            if (!message.isBlank()) player.sendMessage(message);
            if (sessions.get(player.getUniqueId()) == this) forget(player);
        }

        boolean unchanged() {
            if (current() && plan(player).revision.equals(initial.revision)) return true;
            end("§eThe server setup changed. Reopen /nightbreak setup to review it.");
            return false;
        }

        void commit() {
            if (!unchanged() || !reserve()) return;
            String translation = language.equals("english") ? "" : language;
            var preparations = new ArrayList<CompletableFuture<?>>();
            if (!translation.isEmpty()) for (Peer peer : initial.languages) {
                Object result = peer.call(player, "prepare", translation);
                preparations.add(result instanceof CompletableFuture<?> f ? f : CompletableFuture.completedFuture(false));
            }
            if (!preparations.isEmpty() || !selected.isEmpty()) player.sendMessage("§6Nightbreak §8· §7Applying your selection…");
            CompletableFuture.allOf(preparations.toArray(CompletableFuture[]::new))
                    .orTimeout(2, TimeUnit.MINUTES).whenComplete((ignored, error) -> sync(() -> {
                if (writing != this || !unchanged()) return;
                if (error != null || preparations.stream().anyMatch(f -> !Boolean.TRUE.equals(f.join()))) {
                    end("§eCould not prepare that language. Retry with /nightbreak setup.");
                    return;
                }
                for (Peer peer : initial.pending) {
                    if (!Boolean.TRUE.equals(peer.call(player, "finish", initial.languages.contains(peer) ? translation : "", style))) {
                        end("§eCould not save " + name(peer.slug()) + ". Review /nightbreak setup.");
                        return;
                    }
                }
                state.update(settings -> {
                    if (!language.isEmpty()) settings.set("language", language);
                    for (String slug : targets) if (!selected.contains(slug)) settings.set("declined." + slug, true);
                    settings.set("later", null);
                });
                install(new ArrayDeque<>(selected));
            }));
        }

        void install(Deque<String> remaining) {
            if (!current() || writing != this) {
                release();
                return;
            }
            if (!remaining.isEmpty()) {
                String slug = remaining.removeFirst();
                FirstInstall.start(plugin, player, slug, result -> runAction(() -> {
                    if (result.status() == NightbreakPluginInstaller.InstallStatus.DOWNLOADED) {
                        installed.add(name(slug));
                        state.update(settings -> settings.set("installed." + slug, result.remoteVersion()));
                        worldEdit |= FirstInstall.needsWorldEdit(slug);
                    } else if (result.status() != NightbreakPluginInstaller.InstallStatus.ALREADY_INSTALLED) failed.add(name(slug));
                    install(remaining);
                }));
                return;
            }
            release();
            boolean restart = !installed.isEmpty() || !language.isEmpty() && !language.equals("english") || !style.isEmpty();
            summary = "§aSetup saved." + (installed.isEmpty() ? "" : " §fDownloaded " + String.join(", ", installed) + ".")
                    + (restart ? " §fRestart when ready." : "")
                    + (failed.isEmpty() ? "" : "\n§eCheck /nightbreak plugins for " + String.join(", ", failed) + ".");
            if (steps.contains(Step.ACCOUNT) && !SetupContent.linked() && player.hasPermission("nightbreak.login")) {
                position = steps.indexOf(Step.ACCOUNT);
                render();
            } else {
                end(summary);
                if (worldEdit) FirstInstall.worldEditLink(player);
            }
        }

        void overview() {
            actions.clear();
            var view = plan(player);
            if (!suggestionsAllowed(view)) {
                home(view, Set.of());
                return;
            }
            var folders = new FirstInstall.Folders(plugin);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                var missing = folders.missing(view.suggestions.keySet());
                sync(() -> home(plan(player), missing));
            });
        }

        boolean suggestionsAllowed(SetupPlan view) {
            return !state.read().getBoolean("muteSuggestions." + player.getUniqueId())
                    && view.pending.isEmpty() && view.notices.isEmpty() && view.updates.isEmpty()
                    && (view.newContentMuted || view.releases.isEmpty())
                    && !view.pendingPlugins && !view.suggestions.isEmpty() && player.hasPermission("nightbreak.plugins");
        }

        void home(SetupPlan view, Set<String> missing) {
            var next = new SetupPage("Server", "Nightbreak plugins", "", 1);
            if (!view.pending.isEmpty())
                button(next, "setup", "§aFinish first-time setup", Material.WRITABLE_BOOK, "Resume setup", this::begin);
            if (!view.notices.isEmpty())
                button(next, "attention", "§eNeeds attention (" + view.notices.size() + ")", Material.REDSTONE_TORCH,
                        "Check configuration and see how to fix it", admin::attention);
            if (!view.manage.isEmpty()) {
                int packs = view.missingCounts(player).values().stream().mapToInt(Integer::intValue).sum();
                button(next, "setupPlugins", "Setup" + (packs > 0 ? " §b(" + missingLabel(packs) + ")" : ""),
                        Material.COMPARATOR, "Open plugin settings and content packs", this::setup);
            }
            if (!view.updates.isEmpty())
                button(next, "updates", "§eUpdates §7· §f" + view.updateLabel(), Material.CLOCK, "Review plugin and pack updates", this::updates);
            if (!view.newContentMuted && !view.releases.isEmpty())
                button(next, "new", "§aNew content (" + view.releases.size() + ")", Material.NETHER_STAR,
                        "Explore newly released packs", () -> newContent(0));
            if (!view.changelogsMuted && !view.changelogs.isEmpty())
                button(next, "changelogs", "§bChangelogs", Material.WRITTEN_BOOK, "Read changelogs or turn off reminders", this::changelogs);
            if (player.hasPermission("nightbreak.plugins"))
                button(next, "plugins", "§bSee all of MagmaGuy's plugins", Material.COMPASS,
                        "Find more plugins and install them for free", () -> run("nightbreak plugins"));
            if (suggestionsAllowed(view))
                view.suggestions.keySet().stream().filter(missing::contains).findFirst().ifPresent(slug ->
                        button(next, "suggest", "§a" + view.benefit(slug), Material.EMERALD,
                                "Free plugin · " + name(slug), () -> suggestion(slug)));
            if (!view.manage.isEmpty() || !view.changelogs.isEmpty() || !view.pending.isEmpty())
                button(next, "settings", "Settings", Material.COMPARATOR, "Server settings and your notifications", admin::settings);
            if (next.actions.isEmpty()) end("§aNightbreak setup is complete.");
            else show(next);
        }

        void setup() {
            actions.clear();
            var view = snapshot();
            if (view.manage.isEmpty()) {
                overview();
                return;
            }
            var counts = view.missingCounts(player);
            var downloads = new SetupDownloads(this, view, plugin);
            if (SetupContent.linked() && counts.values().stream().anyMatch(count -> count > 0))
                downloads.installs(null, null, () -> setupRows(view, counts, downloads));
            else setupRows(view, counts, downloads);
        }

        void setupRows(SetupPlan view, Map<String, Integer> counts, SetupDownloads downloads) {
            boolean missing = counts.values().stream().anyMatch(count -> count > 0);
            boolean linked = SetupContent.linked();
            String body = missing ? "Numbers show missing packs, including locked ones." : "";
            if (view.pendingPlugins) body += "\n§eRestart to load newly downloaded plugins.";
            var next = new SetupPage("Setup", "Plugin setup", body.strip(), 1);
            view.manage.forEach((slug, root) -> {
                Integer count = counts.get(slug);
                String label = name(slug) + (count == null ? "" : " §b(" + count + ")");
                long fresh = view.installableReleases.stream().filter(id -> view.releases.get(id).owner().equals(slug)).count();
                if (fresh > 0) label += " §a· " + fresh + " new";
                button(next, slug, label, icon(slug), "Open /" + root + " setup"
                        + (count == null ? "" : "\n" + missingLabel(count) + ", including locked packs."),
                        () -> run(root + " setup"));
            });
            if (missing && linked) {
                downloads.button(next, true, this::setup);
            } else if (missing && player.hasPermission("nightbreak.login")) {
                button(next, "link", "§aLink account to install all", Material.EMERALD,
                        "Link for free to install all the packs you have access to.", this::account);
            }
            if (!counts.isEmpty())
                button(next, "explore", "Explore installed content", Material.COMPASS, "Find out how to use your packs",
                        () -> admin.explore(List.of(), ""));
            if (!counts.isEmpty())
                next.link("§bBrowse on Nightbreak", view.contentUrl(), "View pictures and previews for your plugins");
            button(next, "back", "Back", Material.ARROW, "Nightbreak", this::overview);
            show(next);
        }

        private record ReleaseAccess(NightbreakAccount account, Set<String> premium, int denied) {}

        void newContent(int requestedPage) {
            newContent(requestedPage, null);
        }

        void newContent(int requestedPage, ReleaseAccess checked) {
            actions.clear();
            var view = snapshot();
            var account = SetupContent.linked() ? NightbreakAccount.getInstance() : null;
            // Even a mixed list can be fully accessible. Check just its premium packs across all pages.
            var premium = new LinkedHashSet<>(view.installableReleases);
            premium.removeIf(id -> view.releases.get(id).free());
            if (account == null || premium.isEmpty()) {
                showNewContent(requestedPage, view, null);
            } else if (checked != null && checked.account() == account && checked.premium().equals(premium)) {
                showNewContent(requestedPage, view, checked);
            } else {
                SetupInstallAll.accessible(plugin, account, premium).orTimeout(2, TimeUnit.SECONDS)
                        .whenComplete((allowed, failure) -> sync(() -> {
                            // Count only confirmed denials. Downloading always checks access again.
                            int denied = failure == null ? premium.size() - allowed.size() : 0;
                            newContent(requestedPage, new ReleaseAccess(account, premium, denied));
                        }));
            }
        }

        void showNewContent(int requestedPage, SetupPlan view, ReleaseAccess checked) {
            var ids = List.copyOf(view.releases.keySet());
            int pages = Math.max(1, (ids.size() + 3) / 4);
            int page = Math.clamp(requestedPage, 0, pages - 1);
            String heading = ids.isEmpty() ? "No new packs" : ids.size() + (ids.size() == 1 ? " new pack" : " new packs");
            if (pages > 1) heading += " §7· Page " + (page + 1) + "/" + pages;
            String body = ids.isEmpty() ? "" : "Select a pack to preview it on Nightbreak.";
            if (view.installableReleases.size() < ids.size())
                body += "\nPreview only means the plugin can't install it yet.";
            var next = new SetupPage("New content", heading, body, 1);
            if (!view.installableReleases.isEmpty()) {
                int available = view.installableReleases.size() - (checked == null ? 0 : checked.denied());
                if (available == 0) {
                    button(next, "checkNew", "§7Download all §8· §6No access", Material.BARRIER,
                            "Your account can't access the remaining premium packs. Click to check again.",
                            () -> newContent(page));
                } else if (SetupContent.linked()) {
                    var account = NightbreakAccount.getInstance();
                    String label = available < ids.size() ? "Download all available to me" : "Download all";
                    button(next, "installNew", "§a" + label, Material.EMERALD,
                            "Install all new packs you can access across all pages. Affected plugins will reload.",
                            () -> new SetupInstallAll(plugin, this, account, view.installableReleases).start());
                } else if (player.hasPermission("nightbreak.login")) {
                    button(next, "linkNew", "§aDownload all §7· Link account", Material.EMERALD,
                            "Link your account first. You'll return here before anything downloads.", () -> {
                                end("");
                                NightbreakSetup.link(player, plugin, inventory, "new");
                            });
                }
            }
            for (String id : ids.subList(page * 4, Math.min(ids.size(), (page + 1) * 4))) {
                var item = view.releases.get(id);
                String title = item.title().replaceFirst("(?i)\\s*\\((free|premium)\\)$", "");
                String price = item.free() ? "§aFree" : "§6Premium";
                boolean supported = view.installableReleases.contains(id);
                String suffix = supported ? price : price + " §7· Preview only";
                int limit = supported ? 25 : 15;
                if (title.codePointCount(0, title.length()) > limit)
                    title = title.substring(0, title.offsetByCodePoints(0, limit - 1)) + "…";
                next.link("§f" + title + " §7· " + suffix, "https://nightbreak.io/content/" + id + "/",
                        name(item.owner()) + "\n" + item.title() + "\nPreview on Nightbreak");
            }
            if (page > 0) button(next, "previous", "Previous page", Material.ARROW, "", () -> newContent(page - 1, checked));
            if (page + 1 < pages) button(next, "next", "Next page", Material.ARROW, "", () -> newContent(page + 1, checked));
            if (!ids.isEmpty()) {
                next.link("§bBrowse on Nightbreak", view.contentUrl(), "See content for your installed plugins");
                button(next, "seen", "Mark all as seen", Material.LIME_DYE, "Clear these packs on all pages for you.", () -> {
                    state.update(s -> SetupReleases.remember(s, SetupReleases.seen(player), ids));
                    overview();
                });
            }
            button(next, "alerts", view.newContentMuted ? "§aTurn on new content alerts" : "§cTurn off new content alerts",
                    view.newContentMuted ? Material.BELL : Material.GRAY_DYE,
                    "Only changes your new content alerts. Updates and changelogs are separate.", () -> {
                        setContentAlerts(player, view.newContentMuted);
                        overview();
                    });
            button(next, "back", "Back", Material.ARROW, "Nightbreak", this::overview);
            show(next);
        }

        void updates() {
            actions.clear();
            var view = snapshot();
            var downloads = new SetupDownloads(this, view, plugin);
            downloads.updates(() -> updateRows(view, downloads, 0));
        }

        void updateRows(SetupPlan view, SetupDownloads downloads, int page) {
            actions.clear();
            int count = view.updateCount();
            boolean linked = SetupContent.linked();
            boolean jars = view.updates.values().stream().anyMatch(u -> u.permitted() && u.version() != null);
            String body = count == 0 ? "" : jars
                    ? SetupCopy.PLUGIN_UPDATES + (downloads.hasPackUpdates() ? "\nOnly packs you can access will update." : "")
                    : "Only installed packs your account can access will update.";
            var next = new SetupPage("Updates", view.updates.isEmpty() ? "No updates available"
                    : "Available updates §7· §f" + view.updateLabel(), body, 1);
            if (count > 0 && linked) {
                downloads.button(next, false, this::updates);
            } else if (count > 0 && player.hasPermission("nightbreak.login")) {
                button(next, "linkUpdates", "§aLink account to update all", Material.EMERALD,
                        "Linking is free. You’ll return here before anything downloads.", () -> {
                            end("");
                            NightbreakSetup.link(player, plugin, inventory, "updates");
                        });
            }
            view.updates.forEach((slug, update) -> {
                if (update.version() != null && downloads.manualDownload(slug)) {
                    var entry = NightbreakPluginCatalog.find(slug);
                    if (entry.isPresent()) {
                        next.link("§bFree download §7· §f" + name(slug), entry.get().downloadPageUrl(),
                                "Download " + name(slug) + " " + update.version() + " to install manually.");
                        if (update.permitted()) return;
                    }
                }
                button(next, slug, "§e" + name(slug) + " §7· §f" + update.label(),
                        icon(slug), (update.version() == null ? "" : "Plugin " + update.version() + "\n")
                                + (update.packs() > 0 ? "Review pack updates" : "Review plugin update"), () -> {
                            end("");
                            if (!Boolean.TRUE.equals(update.owner().call(player, "reviewUpdates", Boolean.toString(update.packs() > 0))))
                                player.performCommand(view.manage.get(slug) + " setup");
                        });
            });
            downloads.packRows(next, page, index -> updateRows(view, downloads, index));
            button(next, "back", "Back", Material.ARROW, "Nightbreak", this::overview);
            show(next);
        }

        void changelogs() {
            actions.clear();
            var view = snapshot();
            var next = new SetupPage("Changelogs", view.changelogs.isEmpty() ? "No new changelogs" : "New changelogs",
                    view.changelogsMuted ? "Changelog reminders are off for you." : "", 1);
            view.changelogs.forEach((slug, notes) -> button(next, slug, name(slug),
                    Material.PAPER, "Read changelogs", () -> run(notes.split(" ")[0])));
            button(next, "reminders", view.changelogsMuted ? "§aTurn on changelog reminders" : "§cNever show changelogs again",
                    view.changelogsMuted ? Material.BELL : Material.GRAY_DYE,
                    "Only affects your changelog reminders across all plugins.", () -> {
                        setChangelogReminders(player, view.changelogsMuted);
                        overview();
                    });
            button(next, "back", "Back", Material.ARROW, "Nightbreak", this::overview);
            show(next);
        }

        void suggestion(String slug) {
            actions.clear();
            var view = plan(player);
            if (!view.suggestions.containsKey(slug)) {
                overview();
                return;
            }
            var entry = NightbreakPluginCatalog.find(slug).orElseThrow();
            var next = new SetupPage("Free plugin", entry.displayName(), view.benefit(slug) + "\n\n"
                    + ChatColor.translateAlternateColorCodes('&', String.join("\n", entry.summaryLore()))
                    + "\n\n§eRestart required.", 1);
            button(next, "download", "§aDownload for free", Material.EMERALD, "Download " + name(slug), () -> {
                end("");
                if (plan(player).suggestions.containsKey(slug))
                    NightbreakPluginInstaller.downloadPluginAsync(plugin, entry, player, null);
            });
            button(next, "hide", "Hide this suggestion", Material.GRAY_DYE, "Hide it for this server", () -> {
                if (player.hasPermission("nightbreak.install")) state.update(s -> s.set("declined." + slug, true));
                overview();
            });
            button(next, "back", "Back", Material.ARROW, "Nightbreak", this::overview);
            show(next);
        }

        void run(String command) {
            end("");
            player.performCommand(command);
        }

        void account() {
            actions.clear();
            if (plan(player).content.isEmpty()) {
                end("§7No content to manage here.");
                return;
            }
            if (SetupContent.linked()) {
                setup();
                return;
            }
            catalog(false, free -> {
                if (SetupContent.linked()) {
                    setup();
                    return;
                }
                int count = free == null ? -1 : plan(player).packs(player, free).size();
                var next = new SetupPage(steps.isEmpty() ? "Account" : title(), "Easily install content",
                        SetupCopy.invitation(count, summary, worldEdit), 2);
                if (player.hasPermission("nightbreak.login")) {
                    if (!steps.isEmpty()) state.update(settings -> settings.set("accountOffered", true));
                    button(next, "link", "§aLink free account", Material.EMERALD,
                            SetupCopy.invitation(count, "", false), () -> {
                                end("");
                                NightbreakSetup.link(player, plugin, inventory);
                            });
                }
                next.link(count == 0 ? "§bBrowse content" : "§cI'll do it manually", snapshot().contentUrl(), "Browse packs on Nightbreak.io");
                if (steps.isEmpty()) button(next, "back", "Back", Material.ARROW, "Plugin setup", this::setup);
                else button(next, "exit", "Finish for now", Material.OAK_DOOR, "Return with /nightbreak setup", () -> end(""));
                if (worldEdit) next.link("§bGet WorldEdit", NightbreakPluginCatalog.find("worldedit").orElseThrow().downloadPageUrl(),
                        "BetterStructures needs WorldEdit before you restart.");
                show(next);
            });
        }

        Map<String, SetupContent.Entry> cachedDownloads() {
            return releases.downloads();
        }

        void downloadCatalog(Set<String> required, Consumer<Map<String, SetupContent.Entry>> action) {
            var cached = cachedDownloads();
            // The version feed can advance between the hourly release scans.
            boolean fresh = !cached.isEmpty() && cached.keySet().containsAll(required);
            if (fresh && !required.isEmpty()) {
                for (var update : initial.updates.values()) {
                    for (var pack : update.installed().entrySet()) {
                        if (!required.contains(pack.getKey())) continue;
                        var item = cached.get(pack.getKey());
                        if (!update.owner().slug().equals(item.owner()) || item.version() <= pack.getValue())
                            fresh = false;
                    }
                }
            }
            if (fresh) action.accept(cached);
            else CompletableFuture.supplyAsync(() -> SetupContent.catalog(true),
                            task -> Bukkit.getScheduler().runTaskAsynchronously(plugin, task))
                    .completeOnTimeout(null, 2, TimeUnit.SECONDS).thenAccept(entries -> sync(() -> action.accept(entries)));
        }

        void catalog(boolean linked, Consumer<Map<String, SetupContent.Entry>> action) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                var catalog = SetupContent.catalog(linked);
                sync(() -> action.accept(catalog));
            });
        }

        SetupPlan snapshot() {
            return plan(player);
        }
    }

    private static String missingLabel(int count) {
        return count + (count == 1 ? " pack missing" : " packs missing");
    }

    static Material icon(String slug) {
        return switch (slug) {
            case "elitemobs" -> Material.DIAMOND_SWORD;
            case "betterstructures" -> Material.BRICKS;
            case "freeminecraftmodels" -> Material.ARMOR_STAND;
            case "eternaltd" -> Material.BOW;
            case "cannonrtp" -> Material.ENDER_PEARL;
            case "resourcepackmanager" -> Material.CHEST;
            default -> Material.BOOK;
        };
    }

    static String name(String slug) {
        return NightbreakPluginCatalog.find(slug).orElseThrow().displayName();
    }
}
