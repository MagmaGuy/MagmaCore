package com.magmaguy.magmacore.menus;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Read-only chest pages. Each render gets a new inventory and its own server-side actions. */
public final class PagedMenu implements Listener, AutoCloseable {
    public static final int PAGE_SIZE = 36;
    private final Plugin plugin;
    private final Map<UUID, View> open = new HashMap<>();

    public PagedMenu(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public View create(Player viewer, String title) {
        return new View(viewer, title);
    }

    public final class View implements InventoryHolder {
        private final PagedMenu owner = PagedMenu.this;
        private final Player viewer;
        private final Inventory inventory;
        private final Map<Integer, Runnable> actions = new HashMap<>();
        private boolean pending;

        private View(Player viewer, String title) {
            this.viewer = viewer;
            inventory = Bukkit.createInventory(this, 54, title);
        }

        @Override public Inventory getInventory() { return inventory; }

        public View button(int slot, ItemStack icon, Runnable action) {
            inventory.setItem(slot, icon);
            if (action == null) actions.remove(slot);
            else actions.put(slot, action);
            return this;
        }

        public <T> void entries(List<T> entries, int page, BiConsumer<Integer, T> draw) {
            if (page < 0 || page >= pages(entries.size())) return;
            int start = page * PAGE_SIZE;
            for (int i = start; i < Math.min(start + PAGE_SIZE, entries.size()); i++)
                draw.accept(9 + i - start, entries.get(i));
        }

        public void show() {
            if (!viewer.isOnline()) return;
            viewer.openInventory(inventory);
            if (viewer.getOpenInventory().getTopInventory().getHolder() == this)
                open.put(viewer.getUniqueId(), this);
        }

        public boolean current() {
            return viewer.isOnline() && open.get(viewer.getUniqueId()) == this
                    && viewer.getOpenInventory().getTopInventory().getHolder() == this;
        }

        public void dismiss() {
            if (current()) viewer.closeInventory();
            open.remove(viewer.getUniqueId(), this);
        }
    }

    public static int pages(int size) {
        return Math.max(1, (size + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view) || view.owner != this) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || event.getWhoClicked() != view.viewer || event.getClick() != ClickType.LEFT
                || view.pending || !view.current() || event.getClickedInventory() != event.getView().getTopInventory()) return;
        Runnable action = view.actions.get(event.getRawSlot());
        if (action == null) return;
        view.pending = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                if (view.current()) action.run();
            } finally {
                view.pending = false;
            }
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View view && view.owner == this)
            event.setCancelled(true);
    }

    @EventHandler
    public void closed(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof View view && view.owner == this)
            open.remove(event.getPlayer().getUniqueId(), view);
    }

    public void closeViews() {
        List.copyOf(open.values()).forEach(View::dismiss);
    }

    @EventHandler
    public void disabled(PluginDisableEvent event) {
        if (event.getPlugin() == plugin) close();
    }

    @Override public void close() {
        closeViews();
        HandlerList.unregisterAll(this);
    }
}
