package com.magmaguy.magmacore.nightbreak;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Plugin version checks are independent of account access and of the automatic download setting. */
record SetupUpdateChecks(List<String> pending, List<String> failed) {
    private static final long FRESH_MS = Duration.ofMinutes(5).toMillis();
    private static final long RETRY_MS = Duration.ofSeconds(15).toMillis();

    static boolean shouldRefresh(NightbreakPluginUpdater.CachedPluginUpdateCheck cached, long now) {
        if (cached.checking()) return false;
        if (!cached.hasResult() || cached.checkedAtMillis() <= 0) return true;
        return now - cached.checkedAtMillis() >= (verified(cached) ? FRESH_MS : RETRY_MS);
    }

    private static boolean verified(NightbreakPluginUpdater.CachedPluginUpdateCheck cached) {
        return cached.hasResult() && cached.check().remoteVersion() != null && !cached.check().remoteVersion().isBlank();
    }

    static String local(JavaPlugin plugin, NightbreakPluginSpec spec, boolean start) {
        var cached = NightbreakPluginUpdater.getCachedUpdateCheck(plugin, spec);
        if (start && shouldRefresh(cached, System.currentTimeMillis())) {
            NightbreakPluginUpdater.refreshPluginUpdateCheckAsync(plugin, spec, null);
            cached = NightbreakPluginUpdater.getCachedUpdateCheck(plugin, spec);
        }
        if (cached.checking()) return "checking";
        return verified(cached) ? "checked" : "unavailable";
    }

    static SetupUpdateChecks collect(Player player, Set<String> managed, boolean start) {
        var pending = new ArrayList<String>();
        var failed = new ArrayList<String>();
        var unresolved = new LinkedHashSet<>(managed);
        for (var peer : NightbreakSetup.peers()) {
            if (!managed.contains(peer.slug())) continue;
            unresolved.remove(peer.slug());
            Object status = peer.call(player, "checkUpdate", start ? "start" : "status");
            if ("checking".equals(status)) pending.add(SetupWizard.name(peer.slug()));
            // An older participant can still report updates, but cannot confirm a successful check.
            else if (!"checked".equals(status)) failed.add(SetupWizard.name(peer.slug()));
        }
        for (String slug : unresolved) failed.add(SetupWizard.name(slug));
        return new SetupUpdateChecks(pending, failed);
    }

    String summary() {
        var lines = new ArrayList<String>();
        if (!pending.isEmpty()) lines.add("§eStill checking " + String.join(", ", pending) + ".");
        if (!failed.isEmpty()) lines.add("§cCouldn't check " + String.join(", ", failed) + ".");
        return String.join("\n", lines);
    }
}
