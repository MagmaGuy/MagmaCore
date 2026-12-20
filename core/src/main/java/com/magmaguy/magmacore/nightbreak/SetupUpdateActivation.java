package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One swap at a time. Even the menu's plugin can be replaced during a swap.
 * Keep only JDK and Bukkit references here and rediscover the next owner on each turn.
 */
final class SetupUpdateActivation implements Runnable {
    private final Player player;
    final LinkedHashMap<String, String> pending = new LinkedHashMap<>();
    final Set<String> restart = new LinkedHashSet<>();
    private final Set<String> waiting = new LinkedHashSet<>();
    int updated, failed, locked, supporter;
    private Map.Entry<String, String> applying;
    private int retries;

    SetupUpdateActivation(Player player) {
        this.player = player;
    }

    @Override
    public void run() {
        if (!player.isOnline()) return;
        if (applying != null) {
            var owner = Bukkit.getPluginManager().getPlugin(applying.getKey());
            if (owner != null && owner.isEnabled() && applying.getValue().equals(owner.getDescription().getVersion()))
                updated++;
            else restart.add(applying.getKey());
            applying = null;
        }
        while (!pending.isEmpty()) {
            var entry = pending.firstEntry();
            var owner = Bukkit.getPluginManager().getPlugin(entry.getKey());
            String status = "restart";
            if (owner != null && owner.isEnabled()) {
                try {
                    status = activate(owner, entry.getValue());
                    // A dependent reloaded by the last swap can still be initializing.
                    if (status == null && retries++ < 60) {
                        Bukkit.getScheduler().runTaskLater(owner, this, 10L);
                        return;
                    }
                } catch (RuntimeException | LinkageError failure) {
                    owner.getLogger().warning("Could not activate the downloaded update: " + failure);
                }
            }
            retries = 0;
            pending.pollFirstEntry();
            if ("applying".equals(status)) {
                applying = entry;
                return;
            }
            if ("waiting".equals(status)) waiting.add(entry.getKey());
            else restart.add(entry.getKey());
        }
        var lines = new ArrayList<String>();
        if (updated > 0) lines.add("§a" + updated + (updated == 1 ? " update applied." : " updates applied."));
        if (!waiting.isEmpty()) lines.add("§eWhen the server is empty: " + String.join(", ", waiting) + ".");
        if (!restart.isEmpty()) lines.add("§eRestart required: " + String.join(", ", restart) + ".");
        if (supporter > 0) lines.add("§eSkipped " + supporter + (supporter == 1 ? " plugin." : " plugins.")
                + " §7Manual updates are free. In-game auto-updates need a Nightbreak or Patreon subscription.");
        if (locked > 0) lines.add("§7No access to " + locked + (locked == 1 ? " pack." : " packs."));
        if (failed > 0) lines.add("§c" + failed + " unconfirmed. Check /nb updates.");
        player.sendMessage("§6Nightbreak §8· " + String.join(" ", lines));
    }

    @SuppressWarnings("unchecked")
    private String activate(Plugin owner, String version) {
        for (var registration : Bukkit.getServicesManager().getRegistrations(owner)) {
            if (registration.getPlugin() != owner || !registration.getService().getName().endsWith(".nightbreak.NightbreakSetup")
                    || !(registration.getProvider() instanceof BiFunction<?, ?, ?> service)) continue;
            var peer = (BiFunction<Player, List<String>, Object>) service;
            if (peer.apply(null, List.of("protocol")) == null) return null;
            Object action = peer.apply(player, List.of("applyUpdate", version));
            return action instanceof Function<?, ?> apply ? ((Function<Runnable, String>) apply).apply(this) : "restart";
        }
        return null;
    }
}
