package com.magmaguy.magmacore.enchantments;

import com.magmaguy.magmacore.util.ItemDataReader;
import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseArmorEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Starts the {@link EnchantmentInputs#EQUIP} effects of the armor a player wears. Every host registers one; only
 * the elected input owner acts, like the other inputs.
 *
 * <p>A tick after anything that can change what a player wears, and once a second for changes no event reports
 * (commands, other plugins), each armor slot is compared with what it held when its effects last started. A piece
 * put on starts its worn effects; a piece taken off needs nothing here, since its activation ends by itself when the
 * item leaves the slot. Death, a world change and quitting end every activation of a player, so those forget what
 * the player wore and the next look starts it again; a reloaded effect has a new revision and starts again too.
 */
final class WornEffects implements Listener, AutoCloseable {
    private static final long POLL_TICKS = 20;
    private final Plugin plugin;
    private final ProviderElection election;
    private final Set<UUID> pending = new HashSet<>();
    // Per player and slot: the item whose effects last started, and the effect identities they started with.
    private final Map<UUID, Map<EnchantmentDefinition.Slot, Started>> started = new HashMap<>();
    private final BukkitTask poll;

    private record Started(EnchantmentItemAccess item, Map<String, String> effects) { }

    WornEffects(Plugin plugin, String namespace) {
        this.plugin = plugin;
        this.election = new ProviderElection(plugin, namespace);
        poll = Bukkit.getScheduler().runTaskTimer(plugin, this::pollAll, POLL_TICKS, POLL_TICKS);
    }

    @Override public void close() {
        poll.cancel();
        pending.clear();
        started.clear();
    }

    private void pollAll() {
        if (!plugin.isEnabled() || !election.elected()) {
            started.clear();
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) refresh(player);
        started.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }

    private void schedule(HumanEntity entity) {
        if (!(entity instanceof Player player) || !plugin.isEnabled() || !pending.add(player.getUniqueId())) return;
        UUID id = player.getUniqueId();
        Bukkit.getScheduler().runTask(plugin, () -> {
            pending.remove(id);
            Player current = Bukkit.getPlayer(id);
            if (current != null && election.elected()) refresh(current);
        });
    }

    private void refresh(Player player) {
        if (!player.isOnline() || player.isDead()) return;
        var slots = started.computeIfAbsent(player.getUniqueId(), ignored -> new EnumMap<>(EnchantmentDefinition.Slot.class));
        for (var slot : EnchantmentInputs.ARMOR) {
            int index = slot == EnchantmentDefinition.Slot.HEAD ? 39 : slot == EnchantmentDefinition.Slot.CHEST ? 38
                    : slot == EnchantmentDefinition.Slot.LEGS ? 37 : 36;
            ItemStack item = player.getInventory().getItem(index);
            Map<String, String> effects = identities(item);
            Started previous = slots.get(slot);
            if (effects.isEmpty()) {
                slots.remove(slot);
                continue;
            }
            if (previous != null && previous.effects().equals(effects) && previous.item().isEquipped()) continue;
            slots.put(slot, new Started(new EnchantmentItemAccess(player.getUniqueId(), index, item), effects));
            try {
                EnchantmentInputs.dispatchWorn(plugin, EnchantmentInputs.captureWorn(player, slot),
                        player.getUniqueId() + "/" + slot + "/" + UUID.randomUUID());
            } catch (RuntimeException rejected) {
                // Remembered all the same, so a piece that cannot start is reported once, not every second.
                plugin.getLogger().warning("Worn enchantments could not start for " + player.getName() + " ("
                        + slot + "): " + rejected.getMessage());
            }
        }
    }

    /**
     * The custom enchantments on an item with the provider generation and revision each resolves to now, read
     * without copying the item. Empty when it carries none.
     */
    private static Map<String, String> identities(ItemStack item) {
        if (item == null || item.getType().isAir() || !ItemDataReader.mayCarry(item, EnchantmentItemData.ROOT)) return Map.of();
        Map<String, Integer> levels;
        try {
            levels = EnchantmentItemData.read(item.getItemMeta());
        } catch (RuntimeException malformed) {
            return Map.of();
        }
        if (levels.isEmpty()) return Map.of();
        Map<String, String> identities = new TreeMap<>();
        levels.forEach((id, level) -> {
            var resolved = EnchantmentDefinitions.resolve(id);
            identities.put(id, level + "|" + (resolved == null ? "missing"
                    : resolved.provider().generation() + "|" + resolved.provider().revision()));
        });
        return identities;
    }

    private void forget(Player player) { started.remove(player.getUniqueId()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void click(InventoryClickEvent event) { schedule(event.getWhoClicked()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) { schedule(event.getWhoClicked()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void close(InventoryCloseEvent event) { schedule(event.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swap(PlayerSwapHandItemsEvent event) { schedule(event.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) schedule(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void wornOut(PlayerItemBreakEvent event) { schedule(event.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dispense(BlockDispenseArmorEvent event) {
        if (event.getTargetEntity() instanceof Player player) schedule(player);
    }

    /** Right-clicking an item that can be worn puts it on without an inventory click. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void interact(PlayerInteractEvent event) {
        if (event.getItem() != null && event.getItem().hasItemMeta()) schedule(event.getPlayer());
    }

    @EventHandler public void join(PlayerJoinEvent event) { schedule(event.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void death(PlayerDeathEvent event) { forget(event.getEntity()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent event) {
        forget(event.getPlayer());
        schedule(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void worldChange(PlayerChangedWorldEvent event) {
        forget(event.getPlayer());
        schedule(event.getPlayer());
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        forget(event.getPlayer());
        pending.remove(event.getPlayer().getUniqueId());
    }
}
