package com.magmaguy.magmacore.menus;

import com.google.gson.JsonElement;
import com.magmaguy.magmacore.dialog.DialogClicks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static com.magmaguy.magmacore.dialog.DialogManager.*;

/** One live prompt per player. Never interpolate user input into a command. */
public final class MenuSearch implements Listener, AutoCloseable {
    private static final String PREFIX = "nightbreak:search/";
    private static final int LIMIT = 64;
    private final Map<UUID, Prompt> pending = new HashMap<>();
    private final Plugin plugin;
    private final boolean dialogs;

    private record Prompt(Player player, String id, Consumer<String> apply, Runnable back, long expires) {}

    public MenuSearch(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        dialogs = DialogClicks.register(plugin, this, PREFIX, String.class, MenuSearch::read, this::click);
    }

    static String read(JsonElement data, String key) {
        if (data == null || !data.isJsonObject()) return null;
        var field = data.getAsJsonObject().get(key);
        return field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                ? field.getAsString() : null;
    }

    static MultiActionDialogBuilder dialog(String id, String title, String label, String initial,
                                           String submit, String back) {
        return new MultiActionDialogBuilder().title(title).canCloseWithEscape(true).pause(false).columns(1)
                .addInput(TextInput.of("query", label).initial(initial).maxLength(LIMIT).width(260))
                .addAction(ActionButton.of(submit, new DynamicCustomAction(id)).width(200))
                .exitAction(ActionButton.of(back, new CustomAction(id + "/back")).width(200));
    }

    public void open(Player player, boolean allowDialog, String title, String label, String initial,
                     String submit, String cancel, Consumer<String> apply, Runnable back, Runnable fallback) {
        dismiss(player);
        player.closeInventory();
        var prompt = new Prompt(player, PREFIX + UUID.randomUUID(), apply, back, System.nanoTime() + 30_000_000_000L);
        pending.put(player.getUniqueId(), prompt);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pending.get(player.getUniqueId()) == prompt) dismiss(player);
        }, 600L);
        if (dialogs && allowDialog) {
            try {
                sendDialog(player, dialog(prompt.id, title, label, initial, submit, cancel), prompt);
                if (ownsDialog(player, prompt)) return;
            } catch (RuntimeException | LinkageError unavailable) {
                plugin.getLogger().warning("Menu search dialog unavailable: " + unavailable.getMessage());
            }
        }
        fallback.run();
    }

    private void click(Player player, String id, java.util.function.Function<String, String> input) {
        var prompt = pending.get(player.getUniqueId());
        if (prompt == null || prompt.player != player || prompt.expires <= System.nanoTime()
                || !ownsDialog(player, prompt)) return;
        if (id.equals(prompt.id + "/back")) {
            dismiss(player);
            prompt.back.run();
        } else if (id.equals(prompt.id)) {
            submit(player, input.apply("query"));
        }
    }

    /** Hosts can submit the same pending search from a fallback command. */
    public boolean submit(Player player, String value) {
        var prompt = pending.get(player.getUniqueId());
        if (prompt == null || prompt.player != player || prompt.expires <= System.nanoTime()
                || value == null || value.length() > LIMIT || value.chars().anyMatch(Character::isISOControl)) return false;
        dismiss(player);
        prompt.apply.accept(value.strip());
        return true;
    }

    public void dismiss(Player player) {
        var prompt = pending.remove(player.getUniqueId());
        if (prompt != null) clearOwnedDialog(player, prompt);
    }

    @EventHandler(ignoreCancelled = true)
    public void inventory(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) dismiss(player);
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        var prompt = pending.remove(event.getPlayer().getUniqueId());
        if (prompt != null) forgetDialogOwner(event.getPlayer(), prompt);
    }

    public void clear() {
        for (var prompt : List.copyOf(pending.values())) dismiss(prompt.player);
    }

    @Override public void close() {
        clear();
        HandlerList.unregisterAll(this);
    }
}
