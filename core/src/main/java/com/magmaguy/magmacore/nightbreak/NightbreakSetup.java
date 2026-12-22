package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.initialization.PluginInitializationManager;
import com.magmaguy.magmacore.initialization.PluginInitializationState;
import com.magmaguy.magmacore.menus.SetupMenu;
import com.magmaguy.magmacore.translations.TranslationLanguages;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

/**
 * Each plugin shades its own copy. Only Bukkit and JDK values cross that boundary.
 * Register the concrete class so we never invoke unrelated functional services.
 * All discovery, snapshots and configuration changes run on the server thread.
 */
public final class NightbreakSetup implements Listener, BiFunction<Player, List<String>, Object> {
    private static final String PROTOCOL = "nightbreak.setup.v1";
    static final String INVITED = PROTOCOL + ".invited";
    static final String UPDATES_SHOWN = PROTOCOL + ".updatesShown";
    private static final String VANILLA_ICONS = PROTOCOL + ".vanillaIcons";
    private static NightbreakSetup local;
    private final JavaPlugin plugin;
    private final String slug;
    private final String generation = UUID.randomUUID().toString();
    private final SetupWizard wizard;
    private final NightbreakStartupProgress startup;
    private Map<String, Boolean> packTiers;

    /** Only the Java pack sender knows whether this viewer actually received the menu textures. */
    public static void packModels(Player player, boolean loaded) {
        if (local == null || !local.slug.equals("resourcepackmanager")) return;
        boolean useVanilla = !loaded;
        if (needsVanillaIcons(player) == useVanilla) return;
        if (loaded) player.removeMetadata(VANILLA_ICONS, local.plugin);
        else player.setMetadata(VANILLA_ICONS, new FixedMetadataValue(local.plugin, true));
        if (player.getOpenInventory().getType() == InventoryType.CHEST)
            for (var peer : peers()) peer.call(player, "packModelsChanged");
    }

    public static boolean needsVanillaIcons(Player player) {
        return player.hasMetadata(VANILLA_ICONS);
    }

    // Load once per catalog revision, including when a plugin joins an already running presenter.
    @SuppressWarnings("unchecked")
    static Boolean freePack(String slug) {
        if (local == null || slug == null || slug.isBlank()) return null;
        if (local.packTiers == null) {
            var participants = peers();
            if (participants.isEmpty()) return null;
            Object tiers = participants.getFirst().call(null, "packTiers");
            local.packTiers = tiers instanceof Map<?, ?> map ? (Map<String, Boolean>) map : Map.of();
        }
        return local.packTiers.get(slug);
    }
    private record Notice(String impact, String action, Predicate<Player> applies, Consumer<Player> details,
                          Consumer<Player> dismiss) {}
    private final Map<UUID, Boolean> structureAlerts = new HashMap<>();

    public static void toggleStructureAlerts(Player player) {
        if (local == null || !local.slug.equals("betterstructures")) return;
        boolean mute = structureAlerts(player);
        new SetupState(local.plugin).update(s -> s.set("muteStructures." + player.getUniqueId(), mute ? true : null));
        local.structureAlerts.remove(player.getUniqueId());
        player.sendMessage(mute ? "§7Your structure alerts are off. §f/nb notifications" : "§aYour structure alerts are on.");
    }

    public static boolean structureAlerts(Player player) {
        return local == null || local.structureAlerts.computeIfAbsent(player.getUniqueId(), id ->
                !new SetupState(local.plugin).read().getBoolean("muteStructures." + id));
    }
    private final Map<String, Notice> notices = new LinkedHashMap<>();
    private NightbreakPluginSpec spec;
    private final Map<String, Supplier<List<String>>> browsers = new HashMap<>();

    public static void browser(String id, Supplier<List<String>> values) {
        local.browsers.put(id, values);
    }

    /** The owner supplies only destinations this player can visit, in display order. */
    public record Destination(String id, String label, String detail, Material icon, boolean opensMenu, Runnable visit) {}
    private Function<Player, List<Destination>> destinations = player -> List.of();

    public static void destinations(Function<Player, List<Destination>> provider) {
        local.destinations = provider;
    }

    public static boolean returnToDestinations(Player player) {
        var peers = peers();
        return local != null && !peers.isEmpty()
                && Boolean.TRUE.equals(peers.getFirst().call(player, "returnToDestinations", local.slug));
    }

    /** Root commands already enforce their own permission. Only send the local plugin's id. */
    public static boolean openGuide(CommandSender sender, boolean help) {
        if (!(sender instanceof Player player) || local == null || !local.ready()) return false;
        var peers = peers();
        return !peers.isEmpty() && Boolean.TRUE.equals(peers.getFirst().call(player, "guide", local.slug,
                help ? "help" : "home"));
    }

    static boolean explore(Player player, Collection<String> owners, String summary) {
        var request = new ArrayList<>(List.of("explore", summary));
        request.addAll(owners);
        var peers = peers();
        return !peers.isEmpty() && Boolean.TRUE.equals(peers.getFirst().service.apply(player, request));
    }
    private BooleanSupplier done = () -> true;
    private Consumer<String> finish;
    private Supplier<String> language;
    private Function<String, CompletableFuture<Boolean>> prepare;
    private Predicate<String> save;
    private String languagePermission;
    private Supplier<? extends List<? extends NightbreakManagedContent>> packages = List::of;
    private Consumer<CommandSender> reloadContent;

    private NightbreakSetup(JavaPlugin plugin, String slug) {
        this.plugin = plugin;
        this.slug = slug;
        startup = new NightbreakStartupProgress(slug);
        wizard = new SetupWizard(plugin);
    }

    public static void start(JavaPlugin plugin) {
        String slug = plugin.getName().toLowerCase(Locale.ROOT);
        if (!NightbreakPluginInstaller.released(slug)) return;
        stop(plugin);
        local = new NightbreakSetup(plugin, slug);
        notice("Reconnect Nightbreak", "Your saved login is no longer valid. Reconnect to restore downloads.",
                "Link account", player -> player.hasPermission("nightbreak.login")
                        && NightbreakAccount.hasToken() && NightbreakAccount.getLastAuthFailureStatus() == 401,
                player -> link(player, plugin, SetupPage.inventoryClient(player), "settings"));
        Bukkit.getServicesManager().register(NightbreakSetup.class, local, plugin, ServicePriority.Normal);
        Bukkit.getPluginManager().registerEvents(local, plugin);
        Bukkit.getPluginManager().registerEvents(local.wizard, plugin);
    }

    public static void stop(JavaPlugin plugin) {
        if (local == null || local.plugin != plugin) return;
        local.startup.complete();
        if (local.slug.equals("resourcepackmanager"))
            for (Player player : Bukkit.getOnlinePlayers()) player.removeMetadata(VANILLA_ICONS, plugin);
        Bukkit.getServicesManager().unregister(local);
        HandlerList.unregisterAll(local);
        local.wizard.close();
        local = null;
    }

    public static void notice(String label, Predicate<Player> applies, Consumer<Player> details) {
        notice(label, "", "Review configuration", applies, details);
    }

    public static void notice(String label, String impact, String action, Predicate<Player> applies, Consumer<Player> details) {
        notice(label, impact, action, applies, details, null);
    }

    public static void notice(String label, String impact, String action, Predicate<Player> applies,
                              Consumer<Player> details, Consumer<Player> dismiss) {
        local.notices.put(label, new Notice(impact, action, applies, details, dismiss));
    }

    public static void refreshNotices() {
        var peers = peers();
        if (!peers.isEmpty()) peers.getFirst().call(null, "refresh");
    }

    public static boolean inventoryClient(Player player) {
        return SetupPage.inventoryClient(player);
    }

    public static boolean participating() {
        return local != null;
    }

    /** A live import retains the existing spec, while a
     * full reload registers its requester before starting the new instance. */
    public static boolean coordinatingStartup(JavaPlugin plugin) {
        return local != null && local.plugin == plugin && local.spec == null
                && !NightbreakPluginStateRegistry.hasPendingReload(plugin);
    }

    public static NightbreakStartupProgress startupProgress(JavaPlugin plugin) {
        return coordinatingStartup(plugin) ? local.startup : null;
    }

    public static void contribute(BooleanSupplier done, Consumer<String> finish) {
        local.done = done;
        local.finish = finish;
    }

    public static void language(String permission, Supplier<String> current,
                                Function<String, CompletableFuture<Boolean>> prepare, Predicate<String> save) {
        local.languagePermission = permission;
        local.language = current;
        local.prepare = prepare;
        local.save = save;
    }

    static void content(JavaPlugin plugin, Supplier<? extends List<? extends NightbreakManagedContent>> packages,
                        Consumer<CommandSender> reload) {
        if (local == null || local.plugin != plugin) return;
        local.packages = packages;
        local.reloadContent = reload;
    }

    /** Prefer a dedicated live import when the plugin has one. */
    public static void contentReload(JavaPlugin plugin, Consumer<CommandSender> reload) {
        if (local != null && local.plugin == plugin) local.reloadContent = reload;
    }

    static void ready(JavaPlugin plugin, NightbreakPluginSpec spec) {
        if (local == null || local.plugin != plugin) return;
        local.spec = spec;
        local.wizard.releases.start();
        NightbreakSetup participant = local;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (participant == local && participant.ready()) participant.reconcileInstall();
        });
        for (Player player : Bukkit.getOnlinePlayers()) local.schedule(player, 60);
    }

    private void reconcileInstall() {
        // A selected companion that needs no settings was already confirmed in the global wizard.
        // Leave the marker in place if its hard dependencies prevented it from starting.
        var state = new SetupState(plugin);
        String key = "installed." + slug;
        if (!plugin.getDescription().getVersion().equals(state.read().getString(key))) return;
        if (finish != null && language == null && !slug.equals("elitemobs") && !done.getAsBoolean())
            finish.accept("");
        state.update(settings -> settings.set(key, null));
    }

    private boolean ready() {
        return spec != null && plugin.isEnabled() && (slug.equals("betterfood")
                || PluginInitializationManager.getState(plugin.getName()) == PluginInitializationState.INITIALIZED);
    }

    record Peer(String slug, BiFunction<Player, List<String>, Object> service) {
        Object call(Player player, String... request) {
            return service.apply(player, List.of(request));
        }

        @SuppressWarnings("unchecked")
        Map<String, String> view(Player player) {
            return (Map<String, String>) call(player, "view");
        }
    }

    static List<Peer> peers() {
        return services().stream().filter(peer -> PROTOCOL.equals(peer.call(null, "protocol"))).toList();
    }

    @SuppressWarnings("unchecked")
    static List<Peer> services() {
        var peers = new TreeMap<String, Peer>();
        for (var plugin : Bukkit.getPluginManager().getPlugins()) {
            if (!plugin.isEnabled()) continue;
            String slug = plugin.getName().toLowerCase(Locale.ROOT);
            if (!NightbreakPluginInstaller.released(slug)) continue;
            for (var registration : Bukkit.getServicesManager().getRegistrations(plugin)) {
                if (!registration.getService().getName().endsWith(".nightbreak.NightbreakSetup")
                        || registration.getPlugin() != plugin
                        || !(registration.getProvider() instanceof BiFunction<?, ?, ?> provider)) continue;
                peers.put(slug, new Peer(slug, (BiFunction<Player, List<String>, Object>) provider));
            }
        }
        return List.copyOf(peers.values());
    }

    static boolean presenting(SetupWizard wizard) {
        var peers = peers();
        return local != null && local.wizard == wizard && !peers.isEmpty() && peers.getFirst().service == local;
    }

    private static final String LINK = PROTOCOL + ".link";

    static void linkFromMenu(Player player) {
        link(player, local.plugin, SetupPage.inventoryClient(player));
    }

    static void link(Player player, JavaPlugin presenter, boolean inventory) {
        link(player, presenter, inventory, "content");
    }

    static void link(Player player, JavaPlugin presenter, boolean inventory, String page) {
        if (!player.hasPermission("nightbreak.login")) return;
        // The command owner also handles confirmation, even when it is a different shaded copy.
        for (var previous : player.getMetadata(LINK))
            if (previous.getOwningPlugin() != null) player.removeMetadata(LINK, previous.getOwningPlugin());
        String target = page + (inventory ? " inventory" : "");
        var marker = new FixedMetadataValue(presenter, target);
        player.setMetadata(LINK, marker);
        Bukkit.getScheduler().runTaskLater(presenter, () -> {
            if (player.getMetadata(LINK).contains(marker)) player.removeMetadata(LINK, presenter);
        }, 35L * 60 * 20);
        player.performCommand("nightbreaklogin");
    }

    static boolean linked(Player player) {
        for (var marker : player.getMetadata(LINK)) {
            var owner = marker.getOwningPlugin();
            if (owner == null || !owner.isEnabled()) continue;
            player.removeMetadata(LINK, owner);
            if (!player.hasPermission("nightbreak.login")) return false;
            player.sendMessage(SetupCopy.LINKED);
            String target = marker.asString().split(" ")[0];
            if (target.startsWith("plugin-")) {
                for (Peer peer : peers()) if (target.equals("plugin-" + peer.slug())) {
                    String root = peer.view(player).get("manage");
                    if (root != null) return player.performCommand(root + " setup");
                }
            }
            String page = switch (target) {
                case "settings" -> "settings";
                case "updates" -> "updates";
                case "new" -> "new";
                default -> "content";
            };
            boolean inventory = marker.asBoolean() || marker.asString().endsWith(" inventory");
            command(player, inventory ? new String[]{page, "inventory"} : new String[]{page});
            return true;
        }
        return false;
    }

    public static void reviewPacks(Player player, Collection<String> packs, String filter) {
        if (local == null || !player.hasPermission(local.spec.adminPermission())) return;
        var request = new ArrayList<>(List.of("review", local.slug, filter));
        request.addAll(packs);
        var peers = peers();
        if (!peers.isEmpty()) peers.getFirst().service.apply(player, request);
    }

    public static void open(Player player) {
        command(player, new String[]{"setup"});
    }

    public static Set<String> newPacks(JavaPlugin plugin, Player player) {
        if (local == null || local.plugin != plugin || local.spec == null
                || !player.hasPermission(local.spec.adminPermission())) return Set.of();
        var ids = SetupReleases.unseen(new SetupState(plugin).read(), local.slug, player);
        if (!ids.isEmpty()) ids.retainAll(SetupContent.missing(plugin, local.packages.get()).keySet());
        return ids;
    }

    public static void command(Player player, String[] args) {
        var peers = peers();
        if (peers.isEmpty()) {
            player.sendMessage("§eNightbreak is still starting. Try /nightbreak again shortly.");
            return;
        }
        var request = new ArrayList<>(List.of("command"));
        request.addAll(Arrays.asList(args));
        peers.getFirst().service.apply(player, request);
    }

    private boolean pending(Player player) {
        return finish != null && player.hasPermission(spec.initializePermission()) && !done.getAsBoolean();
    }

    private boolean languageAllowed(Player player) {
        return language != null && player.hasPermission(languagePermission)
                && "english".equalsIgnoreCase(language.get());
    }

    private Map<String, String> snapshot(Player player) {
        var view = new HashMap<String, String>();
        view.put("generation", generation);
        if (pending(player)) {
            view.put("pending", spec.displayName());
            if (languageAllowed(player)) view.put("language", language.get());
        }
        if (player.hasPermission(spec.adminPermission()) || player.hasPermission(spec.setupPermission())) {
            view.put("manage", spec.rootCommand());
            view.put("apiSlug", spec.pluginSlug());
            var check = NightbreakPluginUpdater.getCachedUpdateCheck(plugin, spec).settledCheck();
            if (check != null && check.updateAvailable()) view.put("version", String.valueOf(check.remoteVersion()));
            if (player.hasPermission(spec.adminPermission())) view.put("batch", "true");
            if (spec.hasContentPackages()) {
                var updates = SetupContent.updates(packages.get());
                if (!updates.isEmpty()) view.put("updates", Integer.toString(updates.size()));
                updates.forEach((key, pack) -> view.put("pack." + key, Integer.toString(pack.getLocalVersion())));
            }
        }
        if (player.hasPermission(spec.adminPermission())) view.put("settings", slug);
        if (language != null && player.hasPermission(languagePermission))
            view.put("currentLanguage", language.get());
        if (spec.hasContentPackages() && player.hasPermission(spec.adminPermission())) view.put("content", slug);
        if (view.containsKey("pending") || view.containsKey("manage")) {
            if (finish == null) view.put("noInitialization", "true");
            // Older v1 presenters preselect every suggest.* entry. Never send them an optional install.
            for (var recommendation : NightbreakPluginCatalog.recommendationsFor(slug)) {
                if (recommendation.relationType() == NightbreakPluginCatalog.RelationType.RECOMMENDED
                        && NightbreakPluginInstaller.released(recommendation.slug()))
                    view.put("suggest." + recommendation.slug(), spec.displayName());
            }
        }
        notices.forEach((label, notice) -> {
            if (notice.applies.test(player)) view.put("notice." + label, label);
        });
        String notes = NightbreakChangelogManager.announcement(player);
        if (notes != null) view.put("notes", notes);
        return view;
    }

    @Override
    public Object apply(Player player, List<String> request) {
        if (local != this) return null;
        // Only progress can be shared before the plugin's commands and setup are ready.
        if (NightbreakStartupProgress.PROTOCOL.equals(request.getFirst())) return startup.presenter();
        if (!ready()) return null;
        return switch (request.getFirst()) {
            case "protocol" -> PROTOCOL;
            case "rejectedTokenRevision" -> NightbreakAccount.rejectedTokenRevision();
            case "publishes" -> spec.hasContentPackages();
            case "packTiers" -> wizard.releases.tiers();
            case "catalogChanged" -> {
                packTiers = null;
                if (spec.hasContentPackages()) SetupMenu.refreshContentFor(plugin);
                yield null;
            }
            case "packModelsChanged" -> {
                if (player.getOpenInventory().getTopInventory().getHolder() instanceof SetupPage page) page.draw(player);
                else SetupMenu.refreshInPlaceFor(player);
                yield null;
            }
            case "command" -> {
                wizard.command(player, request.subList(1, request.size()));
                yield null;
            }
            case "guide", "explore" -> wizard.guide(player, request);
            case "returnToDestinations" -> wizard.returnToDestinations(player, request.get(1));
            case "destinations", "visit" -> {
                if (!player.hasPermission(spec.setupPermission()) && !player.hasPermission(spec.adminPermission()))
                    yield null;
                var available = destinations.apply(player);
                if (request.getFirst().equals("visit")) {
                    // Re-resolve by stable ID. A reload or a permission change can invalidate a visible button.
                    var target = available.stream().filter(d -> d.id().equals(request.get(1))).findFirst();
                    if (target.isEmpty()) yield null;
                    target.get().visit().run();
                    yield target.get().opensMenu() ? "menu" : "travel";
                }
                var entries = new LinkedHashMap<String, List<String>>();
                for (var destination : available)
                    entries.put(destination.id(), List.of(destination.label(), destination.detail(), destination.icon().name()));
                yield entries;
            }
            case "help" -> com.magmaguy.magmacore.command.CommandManager.helpFor(player);
            case "checkUpdate" -> player.hasPermission(spec.adminPermission()) || player.hasPermission(spec.setupPermission())
                    ? SetupUpdateChecks.local(plugin, spec, "start".equals(request.get(1))) : null;
            case "changelog" -> NightbreakChangelogManager.menu(player, request.get(1), Boolean.parseBoolean(request.get(2)));
            case "browse" -> {
                var values = browsers.get(request.get(1));
                yield values != null && player.hasPermission(spec.adminPermission()) ? values.get() : List.of();
            }
            case "reviewUpdates" -> {
                if (!player.hasPermission(spec.adminPermission()) && !player.hasPermission(spec.setupPermission())) yield false;
                com.magmaguy.magmacore.menus.SetupMenu.openUpdates(player, plugin, spec.rootCommand(), Boolean.parseBoolean(request.get(1)));
                yield true;
            }
            case "review" -> {
                wizard.review(player, request.get(1), request.get(2), Set.copyOf(request.subList(3, request.size())));
                yield null;
            }
            case "view" -> snapshot(player);
            case "refresh" -> {
                for (Player online : Bukkit.getOnlinePlayers()) schedule(online, 60);
                yield null;
            }
            case "noticeInfo" -> {
                var notice = notices.get(request.get(1));
                yield notice != null && notice.applies.test(player) ? List.of(notice.impact, notice.action, notice.dismiss != null) : null;
            }
            case "dismissNotice" -> {
                var notice = notices.get(request.get(1));
                if (notice != null && notice.dismiss != null && notice.applies.test(player)) notice.dismiss.accept(player);
                yield null;
            }
            case "preferencesChanged" -> {
                structureAlerts.remove(player.getUniqueId());
                yield true;
            }
            case "automatic" -> player.hasPermission(spec.adminPermission())
                    ? NightbreakPluginUpdater.isAutoDownloadPluginUpdatesEnabled(plugin) : null;
            case "setAutomatic" -> player.hasPermission(spec.adminPermission())
                    && NightbreakPluginUpdater.setAutoDownloadPluginUpdatesEnabled(plugin, Boolean.parseBoolean(request.get(1)));
            case "prepareLanguage", "saveLanguage" -> {
                String choice = request.get(1);
                boolean allowed = language != null && player.hasPermission(languagePermission)
                        && (TranslationLanguages.ENGLISH.equals(choice) || TranslationLanguages.OFFICIAL.contains(choice));
                if (request.getFirst().equals("saveLanguage")) yield allowed && save.test(choice);
                yield allowed && !TranslationLanguages.ENGLISH.equals(choice)
                        ? prepare.apply(choice) : CompletableFuture.completedFuture(allowed);
            }
            case "notice" -> {
                var notice = notices.get(request.get(1));
                if (notice != null && notice.applies.test(player)) notice.details.accept(player);
                yield null;
            }
            case "prepare" -> {
                String choice = request.get(1);
                yield pending(player) && languageAllowed(player) && TranslationLanguages.OFFICIAL.contains(choice)
                        ? prepare.apply(choice) : CompletableFuture.completedFuture(false);
            }
            case "finish" -> {
                String choice = request.get(1);
                String style = request.get(2);
                if (!pending(player)) yield false;
                if (slug.equals("elitemobs") && !Set.of("defaults", "content", "minimal").contains(style)) yield false;
                if (!choice.isEmpty() && (!languageAllowed(player)
                        || !TranslationLanguages.OFFICIAL.contains(choice) || !save.test(choice))) yield false;
                finish.accept(style);
                yield done.getAsBoolean();
            }
            case "missing" -> player.hasPermission(spec.adminPermission())
                    ? SetupContent.missing(plugin, packages.get()).keySet() : Set.of();
            // The server-wide release scan needs to exclude local files even before an admin joins.
            case "localPacks" -> packages.get().stream().filter(Objects::nonNull)
                    .filter(pack -> pack.isInstalled() || pack.isDownloaded() || pack.isOutOfDate())
                    .map(NightbreakManagedContent::getNightbreakSlug).filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            case "staged" -> {
                if (!player.hasPermission(spec.adminPermission())) yield Set.of();
                var files = new java.io.File(plugin.getDataFolder(), "imports").list();
                yield files == null ? Set.of() : new TreeSet<>(Arrays.asList(files));
            }
            case "download" -> SetupContent.download(plugin, spec, player, packages, request.get(1),
                    request.size() > 2 ? request.get(2) : "");
            case "updatePack" -> SetupContent.download(plugin, spec, player, packages, request.get(1),
                    request.get(2), Integer.valueOf(request.get(3)));
            case "packVersions" -> {
                var versions = new HashMap<String, Integer>();
                if (player.hasPermission(spec.adminPermission())) for (var pack : packages.get()) {
                    if (pack != null && pack.getNightbreakSlug() != null && pack.isInstalled())
                        versions.put(pack.getNightbreakSlug(), pack.getLocalVersion());
                }
                yield versions;
            }
            case "stageUpdate" -> player.isOnline() && player.hasPermission(spec.adminPermission())
                    ? NightbreakPluginUpdater.stageUpdate(plugin, spec, request.get(1), player) : null;
            case "updateMode" -> NightbreakPluginHotSwap.applyMode(plugin);
            case "applyUpdate" -> player.isOnline() && player.hasPermission(spec.adminPermission())
                    ? (Function<Runnable, String>) next -> NightbreakPluginHotSwap.applyBatchUpdate(plugin, request.get(1), next)
                    : null;
            case "installed" -> player.hasPermission(spec.adminPermission()) ? packages.get().stream()
                    .filter(Objects::nonNull).filter(NightbreakManagedContent::isInstalled)
                    .map(NightbreakManagedContent::getNightbreakSlug).filter(Objects::nonNull).toList() : List.of();
            case "import" -> player.hasPermission(spec.adminPermission()) && reloadContent != null
                    && SetupContent.apply(plugin, request.subList(1, request.size()), reloadContent);
            default -> null;
        };
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        startup.join(event.getPlayer());
        schedule(event.getPlayer(), 60);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        startup.quit(event.getPlayer());
        event.getPlayer().removeMetadata(INVITED, plugin);
        event.getPlayer().removeMetadata(UPDATES_SHOWN, plugin);
        event.getPlayer().removeMetadata(LINK, plugin);
        event.getPlayer().removeMetadata(VANILLA_ICONS, plugin);
        structureAlerts.remove(event.getPlayer().getUniqueId());
        wizard.forget(event.getPlayer());
    }

    private void schedule(Player player, int elapsed) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (local != this || !player.isOnline() || !presenting(wizard)) return;
            if (elapsed < 200 && Arrays.stream(Bukkit.getPluginManager().getPlugins())
                    .anyMatch(p -> NightbreakPluginInstaller.released(p.getName().toLowerCase(Locale.ROOT))
                            && PluginInitializationManager.getState(p.getName()) == PluginInitializationState.INITIALIZING)) {
                schedule(player, elapsed + 20);
                return;
            }
            if (wizard.invite(player)) player.setMetadata(INVITED, new FixedMetadataValue(plugin, true));
        }, elapsed == 60 ? 60 : 20);
    }
}
