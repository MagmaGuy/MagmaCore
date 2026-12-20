package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.initialization.PluginInitializationManager;
import com.magmaguy.magmacore.initialization.PluginInitializationState;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.*;

import static com.magmaguy.magmacore.nightbreak.SetupWizard.name;

/** All downloads finish before any reload. Soft reloads can replace the wizard, its
 * participant and its scheduler tasks, so rediscover owners between imports. */
final class SetupImports {
    private final Player player;
    private final int total;
    private final Map<String, Map<String, String>> files = new LinkedHashMap<>();
    private final Deque<String> pending = new ArrayDeque<>();
    private Runnable onApplied;
    private long deadline;

    SetupImports(Player player, int total) {
        this.player = player;
        this.total = total;
    }

    void add(String owner, String slug, String filename) {
        files.computeIfAbsent(owner, ignored -> new LinkedHashMap<>()).put(slug, filename);
    }

    void start() {
        start(this::reportInstalls);
    }

    void start(Runnable onApplied) {
        this.onApplied = onApplied;
        // Shrines can trigger an EliteMobs reload, which may import its queued packs too.
        // Let that finish before deciding whether EliteMobs still needs its own reload.
        pending.addAll(files.keySet());
        if (pending.remove("elitemobs")) pending.addLast("elitemobs");
        if (pending.remove("freeminecraftmodels")) pending.addFirst("freeminecraftmodels");
        deadline = System.nanoTime() + Duration.ofMinutes(10).toNanos();
        advance();
    }

    private void advance() {
        if (!player.isOnline()) return;
        if (System.nanoTime() >= deadline) {
            onApplied.run();
            return;
        }
        for (String slug : files.keySet()) {
            Plugin owner = Bukkit.getPluginManager().getPlugin(name(slug));
            if (owner != null && owner.isEnabled() && PluginInitializationManager.getState(owner.getName())
                    == PluginInitializationState.INITIALIZING) {
                Bukkit.getScheduler().runTaskLater(owner, this::advance, 10);
                return;
            }
        }
        while (!pending.isEmpty()) {
            String slug = pending.removeFirst();
            Plugin owner = Bukkit.getPluginManager().getPlugin(name(slug));
            if (owner == null || !owner.isEnabled()) continue;
            var peer = NightbreakSetup.peers().stream().filter(p -> p.slug().equals(slug)).findFirst().orElse(null);
            if (peer == null) continue;
            var request = new ArrayList<String>();
            request.add("import");
            request.addAll(files.get(slug).values());
            try {
                if (Boolean.TRUE.equals(peer.call(player, request.toArray(String[]::new)))) {
                    // Schedule after the plugin's synchronous shutdown has cancelled its old tasks.
                    Bukkit.getScheduler().runTaskLater(owner, this::advance, 10);
                    return;
                }
            } catch (RuntimeException failure) {
                owner.getLogger().warning("Could not apply Nightbreak content: " + failure.getMessage());
            }
        }
        onApplied.run();
    }

    private void reportInstalls() {
        int installed = 0;
        var activeOwners = new ArrayList<String>();
        var check = new ArrayList<String>();
        var peers = NightbreakSetup.peers();
        for (var entry : files.entrySet()) {
            var peer = peers.stream().filter(p -> p.slug().equals(entry.getKey())).findFirst().orElse(null);
            int expected = entry.getValue().size();
            int found = peer != null && peer.call(player, "installed") instanceof Collection<?> active
                    ? (int) entry.getValue().keySet().stream().filter(active::contains).count() : 0;
            if (found > 0) activeOwners.add(entry.getKey());
            installed += found;
            if (found != expected) check.add(name(entry.getKey()));
        }
        String outcome = installed == total ? "§aInstalled " + total + (total == 1 ? " pack." : " packs.")
                : "§e" + installed + "/" + total + " packs active."
                + (check.isEmpty() ? "" : " Check imports for " + String.join(", ", check) + ".")
                + " Review /nightbreak setup.";
        // Never interrupt an inventory the admin opened while the downloads were running.
        boolean idle = switch (player.getOpenInventory().getType()) {
            case CRAFTING, CREATIVE -> true;
            default -> false;
        };
        if (idle && !activeOwners.isEmpty() && NightbreakSetup.explore(player, activeOwners, outcome)) return;
        player.sendMessage("§6Nightbreak §8· " + outcome + (activeOwners.isEmpty() ? "" : " §b/nb explore"));
    }
}
