package com.magmaguy.magmacore.menus;

import com.magmaguy.magmacore.MagmaCore;
import com.magmaguy.magmacore.nightbreak.*;
import com.magmaguy.magmacore.util.ItemStackGenerator;
import com.magmaguy.magmacore.util.SpigotMessage;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.function.Supplier;

import static com.magmaguy.magmacore.menus.ContentPackage.ContentState;

public class SetupMenu {
    private static final int PAGE_SIZE = 36;
    private static final String RETURN_TO = "nightbreak.setup.return";
    public static final Map<Inventory, SetupMenu> setupMenus = new HashMap<>();
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private final Map<Screen, Runnable> navigation = new EnumMap<>(Screen.class);
    private final Player player;
    private final JavaPlugin ownerPlugin;
    private final MenuButton infoButton;
    record ContentGroups(List<? extends ContentPackage> packs, List<SetupMenuFilter> filters) {}
    private final Supplier<ContentGroups> groupPackages;
    private ContentGroups groups;
    private final List<MenuButton> toolbarButtons;
    private final NightbreakPluginSpec spec;
    private final MenuButton bulk;
    private final Inventory inventory;
    private final SetupNavigation parent;
    private boolean settingsRoot;
    @Getter private int currentPage = 1;
    private SetupMenuFilter category;
    private Status status = Status.ALL;
    private Set<String> newPacks = Set.of();
    private Screen screen = Screen.PACKS;
    private ContentPackage confirming;
    private int confirmSlot;

    private enum Screen { PACKS, CATEGORY, STATUS, SETTINGS, DISABLE }
    private record Position(int page, String category, Status status) {
        void remember(Player player, JavaPlugin plugin, long ttl) {
            player.setMetadata(RETURN_TO, new FixedMetadataValue(plugin,
                    new PendingReturn(this, System.currentTimeMillis() + ttl)));
        }
    }
    private record PendingReturn(Position position, long expires) {}

    private enum Status {
        ALL("All statuses", Material.CHEST),
        INSTALLED("Installed", Material.LIME_DYE),
        AVAILABLE("Available to install", Material.EMERALD),
        UPDATES("Updates available", Material.CLOCK),
        NEW("New content", Material.NETHER_STAR);

        final String label;
        final Material icon;

        Status(String label, Material icon) {
            this.label = label;
            this.icon = icon;
        }

        boolean matches(ContentPackage pack, Set<String> newPacks) {
            if (this == ALL) return true;
            if (pack.isComingSoon()) return false;
            ContentState state = pack.getContentState();
            boolean outdated = state == ContentState.OUT_OF_DATE_UPDATABLE || state == ContentState.OUT_OF_DATE_NO_ACCESS;
            return switch (this) {
                case ALL -> true;
                case NEW -> isNew(pack, newPacks);
                case INSTALLED -> outdated || state == ContentState.INSTALLED || state == ContentState.PARTIALLY_INSTALLED;
                case UPDATES -> outdated;
                case AVAILABLE -> state == ContentState.NOT_INSTALLED
                        || state == ContentState.NOT_DOWNLOADED && accessible(pack);
            };
        }

        static boolean isNew(ContentPackage pack, Set<String> newPacks) {
            return pack instanceof NightbreakManagedContent content && content.getNightbreakSlug() != null
                    && newPacks.contains(content.getNightbreakSlug());
        }

        private static boolean accessible(ContentPackage pack) {
            if (!(pack instanceof NightbreakManagedContent managed)) return false;
            var access = managed.getCachedAccessInfo();
            return access != null && access.hasAccess && !access.isError()
                    && NightbreakAccount.hasToken() && !NightbreakAccount.hasAuthFailure();
        }
    }

    public SetupMenu(Player player,
                     MenuButton infoButton,
                     List<? extends ContentPackage> mainContentList,
                     List<SetupMenuFilter> filterList) {
        this(MagmaCore.getInstance().getRequestingPlugin(), player, infoButton, mainContentList, filterList, "Setup menu");
    }

    public SetupMenu(Player player,
                     MenuButton infoButton,
                     List<? extends ContentPackage> mainContentList,
                     List<SetupMenuFilter> filterList,
                     String title) {
        this(MagmaCore.getInstance().getRequestingPlugin(), player, infoButton, mainContentList, filterList, title);
    }

    public SetupMenu(JavaPlugin ownerPlugin,
                     Player player,
                     MenuButton infoButton,
                     List<? extends ContentPackage> mainContentList,
                     List<SetupMenuFilter> filterList) {
        this(ownerPlugin, player, infoButton, mainContentList, filterList, "Setup menu");
    }

    public SetupMenu(JavaPlugin ownerPlugin,
                     Player player,
                     MenuButton infoButton,
                     List<? extends ContentPackage> mainContentList,
                     List<SetupMenuFilter> filterList,
                     String title) {
        this(ownerPlugin, player, infoButton, mainContentList, filterList, List.of(), title);
    }

    public SetupMenu(JavaPlugin ownerPlugin,
                     Player player,
                     MenuButton infoButton,
                     List<? extends ContentPackage> mainContentList,
                     List<SetupMenuFilter> filterList,
                     List<MenuButton> toolbarButtons,
                     String title) {
        this(ownerPlugin, player, infoButton, () -> new ContentGroups(mainContentList, List.copyOf(filterList)),
                toolbarButtons, title, null, null);
    }

    SetupMenu(JavaPlugin ownerPlugin, Player player, MenuButton infoButton,
              Supplier<ContentGroups> groupPackages, List<MenuButton> toolbarButtons,
              String title, NightbreakPluginSpec spec, MenuButton bulk) {
        this.ownerPlugin = ownerPlugin;
        this.player = player;
        this.infoButton = infoButton;
        this.groupPackages = groupPackages;
        this.groups = groupPackages.get();
        this.toolbarButtons = toolbarButtons == null ? List.of() : List.copyOf(toolbarButtons);
        this.spec = spec;
        this.bulk = bulk;
        this.parent = SetupNavigation.current(player);
        this.inventory = Bukkit.createInventory(player, 45, title);
        if (spec != null) {
            if (!spec.hasContentPackages()) {
                screen = Screen.SETTINGS;
                settingsRoot = true;
            }
            else restorePosition();
        }
        draw();
        player.openInventory(inventory);
        if (inventory.equals(player.getOpenInventory().getTopInventory())) setupMenus.put(inventory, this);
    }

    // Only resume after a pack action. A normal close starts fresh. Store no menu or pack references.
    private void rememberPosition() {
        if (spec == null) return;
        new Position(currentPage, categoryName(), status).remember(player, ownerPlugin, 300_000);
    }

    private void restorePosition() {
        for (var value : player.getMetadata(RETURN_TO)) {
            if (value.getOwningPlugin() != ownerPlugin) continue;
            player.removeMetadata(RETURN_TO, ownerPlugin);
            if (value.value() instanceof PendingReturn pending && pending.expires > System.currentTimeMillis()) {
                var position = pending.position;
                currentPage = position.page;
                status = position.status;
                category = findCategory(position.category);
            }
            break;
        }
    }

    // Keeping the same container open avoids dropped taps through Geyser.
    public static boolean refreshInPlaceFor(Player player) {
        SetupMenu menu = setupMenus.get(player.getOpenInventory().getTopInventory());
        if (menu == null || !menu.player.equals(player)) return false;
        menu.draw();
        return true;
    }

    /** One catalog check can serve several viewers, including someone who reopened the menu mid-check. */
    public static void refreshContentFor(JavaPlugin plugin) {
        for (SetupMenu menu : List.copyOf(setupMenus.values())) {
            if (menu.ownerPlugin != plugin || !menu.inventory.equals(menu.player.getOpenInventory().getTopInventory())) continue;
            menu.groups = menu.groupPackages.get();
            if (menu.category != null) menu.category = menu.findCategory(menu.category.name());
            if (menu.screen == Screen.PACKS || menu.screen == Screen.STATUS || menu.screen == Screen.CATEGORY) menu.draw();
        }
    }

    // Clicks run next tick. Keep the same action only for fixed destinations across a catalog
    // or texture redraw. Pack selections and confirmations must still fail the stale-slot check.
    private Runnable navigate(Screen destination) {
        return navigation.computeIfAbsent(destination, target -> () -> show(target));
    }

    private void show(Screen next) {
        screen = next;
        draw();
    }

    private void draw() {
        inventory.clear();
        actions.clear();
        if (spec != null && spec.hasContentPackages() && (screen == Screen.PACKS || screen == Screen.STATUS))
            newPacks = NightbreakSetup.newPacks(ownerPlugin, player);
        switch (screen) {
            case PACKS -> packs();
            case CATEGORY -> categories();
            case STATUS -> statuses();
            case SETTINGS -> settings();
            case DISABLE -> confirmDisable();
        }
    }

    private void put(int slot, ItemStack item, Runnable action) {
        inventory.setItem(slot, NightbreakSetupIcons.forViewer(player, item));
        actions.put(slot, action);
    }

    private void button(int slot, Material icon, String name, Runnable action, String... lore) {
        put(slot, ItemStackGenerator.generateItemStack(icon, name, List.of(lore)), action);
    }

    private void control(int slot, MenuButton button) {
        put(slot, button instanceof ContentPackage p ? p.getItemstack() : button.getItemStack(), () -> {
            if (spec != null && screen == Screen.SETTINGS)
                openChild(() -> button.onClick(player));
            else button.onClick(player);
        });
    }

    // Keep filters and the caller, never the old inventory, items or pack instances.
    private void openChild(Runnable open) {
        var position = new Position(currentPage, categoryName(), status);
        Runnable restore = restoreAction(player, ownerPlugin, spec, position, screen, settingsRoot, parent);
        String label = screen == Screen.SETTINGS ? spec.displayName() + " settings" : "packs";
        // A review can be closed with Escape. Only persist its filters if the admin actually leaves to link.
        Player viewer = player;
        JavaPlugin plugin = ownerPlugin;
        var route = SetupNavigation.child(parent, label, parent != null && parent.inventory(), restore,
                () -> position.remember(viewer, plugin, 300_000));
        SetupNavigation.open(ownerPlugin, player, route, open);
    }

    private static Runnable restoreAction(Player player, JavaPlugin plugin, NightbreakPluginSpec spec,
                                          Position position, Screen screen, boolean settingsRoot, SetupNavigation parent) {
        return () -> {
            if (!player.isOnline()) return;
            if (!plugin.isEnabled() || !player.hasPermission(spec.setupPermission()) && !player.hasPermission(spec.adminPermission())) {
                if (parent != null) parent.back().run();
                return;
            }
            SetupNavigation.open(plugin, player, parent, () -> player.performCommand(spec.rootCommand() + " setup"));
            var menu = setupMenus.get(player.getOpenInventory().getTopInventory());
            if (menu == null || menu.ownerPlugin != plugin || menu.spec == null) return;
            menu.currentPage = position.page;
            menu.category = menu.findCategory(position.category);
            menu.status = position.status;
            menu.settingsRoot = settingsRoot;
            menu.show(screen);
        };
    }

    private void returnButton(int slot) {
        put(slot, MenuNavigationIcon.BACK.item("§fBack to " + parent.label()), () -> {
            player.closeInventory();
            parent.back().run();
        });
    }

    private SetupMenuFilter findCategory(String name) {
        return groups.filters().stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
    }

    private String categoryName() {
        return category == null ? "All categories" : category.name();
    }

    private List<? extends ContentPackage> categoryPacks() {
        return category == null ? groups.packs() : category.contentPackageList;
    }

    private void reviewButton(List<? extends ContentPackage> visible) {
        var ids = new LinkedHashSet<String>();
        for (var pack : visible) {
            if (pack.isComingSoon() || !(pack instanceof NightbreakManagedContent managed)) continue;
            String id = managed.getNightbreakSlug();
            if (id != null && !id.isBlank() && (managed.isInstalled() ? managed.isOutOfDate()
                    : !managed.isDownloaded() && !managed.isOutOfDate())) ids.add(id);
        }
        String filter = categoryName() + " · " + status.label;
        if (ids.isEmpty()) {
            button(6, Material.GRAY_DYE, "&7No downloads here", this::reset,
                    "&7No missing downloads or updates.", "&eClick to reset filters.");
            return;
        }
        button(6, Material.EMERALD, "&aReview downloads (" + ids.size() + ")", () -> {
            if (!permitted()) return;
            player.closeInventory();
            openChild(() -> NightbreakSetup.reviewPacks(player, ids, filter));
        }, "&7" + filter, "&7Includes all matching pages.", "&7Plugin updates are separate.");
    }

    public static void openUpdates(Player player, JavaPlugin plugin, String root, boolean packs) {
        new Position(1, "", packs ? Status.UPDATES : Status.ALL).remember(player, plugin, 5000);
        player.performCommand(root + " setup");
        var menu = setupMenus.get(player.getOpenInventory().getTopInventory());
        if (!packs && menu != null && menu.ownerPlugin == plugin && menu.spec != null) {
            menu.settingsRoot = menu.parent != null || !menu.spec.hasContentPackages();
            menu.show(Screen.SETTINGS);
        }
    }

    private void reset() {
        category = null;
        status = Status.ALL;
        currentPage = 1;
        show(Screen.PACKS);
    }

    private void packs() {
        var visible = categoryPacks().stream().filter(pack -> status.matches(pack, newPacks)).toList();
        int pages = Math.max(1, (visible.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        currentPage = Math.clamp(currentPage, 1, pages);
        if (currentPage > 1) put(0, MenuNavigationIcon.PREVIOUS.item("§fPrevious page"), () -> { currentPage--; draw(); });
        if (currentPage < pages) put(8, MenuNavigationIcon.NEXT.item("§fNext page"), () -> { currentPage++; draw(); });
        if (spec == null) {
            control(1, infoButton);
            if (parent != null && currentPage == 1) returnButton(0);
            if (!groups.filters().isEmpty()) categoryButton();
            for (int i = 0; i < Math.min(toolbarButtons.size(), 5); i++) control(3 + i, toolbarButtons.get(i));
        } else {
            if (parent != null) returnButton(1);
            else nightbreak();
            if (!groups.filters().isEmpty()) categoryButton();
            button(3, Material.HOPPER, "&bStatus &7· &f" + status.label, navigate(Screen.STATUS),
                    "&7Filter by installation or update status.");
            button(4, Material.PAPER, "&fPage " + currentPage + "/" + pages + " &7· " + visible.size()
                            + (visible.size() == 1 ? " pack" : " packs"),
                    this::reset, "&7" + categoryName(), "&7" + status.label, "&eClick to reset filters.");
            button(5, Material.MAP, "&bBrowse on Nightbreak", this::browse,
                    "&7See " + spec.displayName() + " packs online.", "&7Click for a link in chat.");
            if (bulk != null && player.hasPermission(spec.adminPermission())) {
                if (NightbreakSetup.participating()) reviewButton(visible);
                else control(6, bulk);
            }
            button(7, Material.COMPARATOR, "&e" + spec.displayName() + " settings", navigate(Screen.SETTINGS),
                    "&7Updates, recommendations and help.");
            if (visible.isEmpty()) button(22, Material.BARRIER, "&7No matching packs", this::reset,
                    status == Status.AVAILABLE ? "&7Only local or verified downloads appear." : "&7Try another category or status.",
                    "&eClick to reset filters.");
        }
        int start = (currentPage - 1) * PAGE_SIZE;
        for (int i = start; i < Math.min(start + PAGE_SIZE, visible.size()); i++) {
            var pack = visible.get(i);
            int slot = 9 + i - start;
            put(slot, packIcon(pack), () -> select(pack, slot));
        }
    }

    private ItemStack packIcon(ContentPackage pack) {
        var item = pack.getItemstack();
        if (!Status.isNew(pack, newPacks)) return item;
        var copy = item.clone();
        var meta = copy.getItemMeta();
        meta.setDisplayName("§a[New] §r" + meta.getDisplayName());
        copy.setItemMeta(meta);
        return copy;
    }

    private void nightbreak() {
        button(1, Material.COMPASS, "&6Nightbreak", () -> {
            player.closeInventory();
            NightbreakSetup.command(player, new String[0]);
        }, "&7Manage all your plugins and content.");
    }

    private void browse() {
        String url = NightbreakPluginCatalog.contentUrl(List.of(spec.pluginSlug()));
        player.closeInventory();
        player.spigot().sendMessage(SpigotMessage.hoverLinkMessage("&b&nBrowse " + spec.displayName() + " on Nightbreak",
                "&7" + url, url));
    }

    private void categoryButton() {
        button(2, Material.BOOKSHELF, "&bCategory &7· &f" + categoryName(), navigate(Screen.CATEGORY));
    }

    private void back() {
        put(0, MenuNavigationIcon.BACK.item("§fBack to packs"), navigate(Screen.PACKS));
    }

    private void categories() {
        back();
        button(4, Material.CHEST, "&fAll categories", () -> choose(null));
        int slot = 10;
        for (var filter : groups.filters()) put(slot++, filter.itemStack, () -> choose(filter));
    }

    private void choose(SetupMenuFilter filter) {
        category = filter;
        if (category != null && category.contentPackageList.stream().anyMatch(ContentPackage::isComingSoon))
            status = Status.ALL;
        currentPage = 1;
        show(Screen.PACKS);
    }

    private void statuses() {
        back();
        int slot = 10;
        for (Status option : Status.values()) {
            if (option == Status.NEW) slot = 22;
            long count = categoryPacks().stream().filter(pack -> option.matches(pack, newPacks)).count();
            button(slot, option.icon, "&f" + option.label + " &7(" + count + ")", () -> {
                status = option;
                currentPage = 1;
                show(Screen.PACKS);
            }, option == Status.AVAILABLE ? "&7Local packs and verified downloads." : "&7" + categoryName());
            slot += 2;
        }
    }

    private void settings() {
        if (settingsRoot && parent != null) returnButton(0);
        else if (spec.hasContentPackages()) back();
        nightbreak();
        control(4, infoButton);
        int slot = 13 - (toolbarButtons.size() - 1);
        for (var control : toolbarButtons) {
            control(slot, control);
            slot += 2;
        }
    }

    private void select(ContentPackage pack, int slot) {
        if (!permitted()) return;
        if (pack.canDisable() && !pack.isComingSoon() && pack.getContentState() == ContentState.INSTALLED) {
            confirming = pack;
            // A second tap in the original slot must never confirm the action.
            confirmSlot = slot == 24 ? 25 : 24;
            show(Screen.DISABLE);
            return;
        }
        rememberPosition();
        pack.onClick(player);
    }

    private boolean permitted() {
        // A menu without a plugin spec leaves permissions to whoever opened it.
        if (spec == null || player.hasPermission(spec.setupPermission()) || player.hasPermission(spec.adminPermission())) return true;
        player.closeInventory();
        return false;
    }

    private void confirmDisable() {
        ContentPackage pack = confirming;
        button(20, Material.ARROW, "&aCancel", navigate(Screen.PACKS));
        ItemStack preview = pack.getItemstack().clone();
        var meta = preview.getItemMeta();
        meta.setLore(List.of("§7Disable this pack for the whole server?"));
        preview.setItemMeta(meta);
        inventory.setItem(22, NightbreakSetupIcons.forViewer(player, preview));
        button(confirmSlot, Material.RED_CONCRETE, "&cDisable " + ChatColor.stripColor(meta.getDisplayName()), () -> {
            if (!permitted()) return;
            if (!pack.canDisable() || pack.isComingSoon() || pack.getContentState() != ContentState.INSTALLED) {
                show(Screen.PACKS);
                return;
            }
            rememberPosition();
            player.closeInventory();
            pack.doUninstall(player);
        }, "&7This disables the pack for the server.", "&7Click to confirm.");
    }

    public record SetupMenuFilter(ItemStack itemStack, List<? extends ContentPackage> contentPackageList) {
        String name() {
            return ChatColor.stripColor(itemStack.getItemMeta().getDisplayName());
        }
    }

    public static class SetupMenuListeners implements Listener {
        @EventHandler
        public void onInventoryInteraction(InventoryClickEvent event) {
            Inventory top = event.getView().getTopInventory();
            SetupMenu menu = setupMenus.get(top);
            if (menu == null) return;
            event.setCancelled(true);
            if (event.getWhoClicked() != menu.player || !(event.isLeftClick() || event.isRightClick()) || event.isShiftClick()) return;
            int slot = event.getRawSlot();
            Runnable action = menu.actions.get(slot);
            if (action == null) return;
            // Inventory actions may close a view or reload the plugin. Never execute a stale slot after a redraw.
            Bukkit.getScheduler().runTask(menu.ownerPlugin, () -> {
                if (setupMenus.get(top) == menu && menu.player.getOpenInventory().getTopInventory().equals(top)
                        && menu.actions.get(slot) == action) action.run();
            });
        }

        @EventHandler
        public void onDrag(InventoryDragEvent event) {
            if (setupMenus.containsKey(event.getView().getTopInventory())) event.setCancelled(true);
        }

        @EventHandler
        public void onClose(InventoryCloseEvent event) {
            setupMenus.remove(event.getInventory());
        }
    }
}
