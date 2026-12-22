package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Server-thread only. Each initializing plugin borrows the same presenter through its setup service. */
public final class NightbreakStartupProgress {
    static final String PROTOCOL = "nightbreak.startup.v1";
    private final String slug;
    private BiConsumer<Player, List<String>> presenter;

    NightbreakStartupProgress(String slug) {
        this.slug = slug;
    }

    BiConsumer<Player, List<String>> presenter() {
        return presenter;
    }

    @SuppressWarnings("unchecked")
    private static BiConsumer<Player, List<String>> findPresenter() {
        for (var peer : NightbreakSetup.services()) {
            if (peer.call(null, PROTOCOL) instanceof BiConsumer<?, ?> active)
                return (BiConsumer<Player, List<String>>) active;
        }
        return new Presenter();
    }

    public void start(String name, String permission, int totalSteps) {
        presenter = findPresenter();
        presenter.accept(null, List.of("start", slug, name, permission == null ? "" : permission, Integer.toString(totalSteps)));
    }

    public void update(String description, int step) {
        if (presenter != null) presenter.accept(null, List.of("update", slug, description, Integer.toString(step)));
    }

    public void complete() {
        if (presenter == null) return;
        var active = presenter;
        presenter = null;
        active.accept(null, List.of("complete", slug));
    }

    void join(Player player) {
        if (presenter != null) presenter.accept(player, List.of("join"));
    }

    void quit(Player player) {
        if (presenter != null) presenter.accept(player, List.of("quit"));
    }

    // Only JDK and Bukkit types cross classloaders. No scheduler or listener belongs to the first
    // plugin, so the others can keep using the bar even if that plugin finishes or is disabled.
    private static final class Presenter implements BiConsumer<Player, List<String>> {
        private final Map<String, Entry> plugins = new LinkedHashMap<>();
        private final Map<UUID, BossBar> bars = new HashMap<>();

        @Override
        public void accept(Player player, List<String> event) {
            switch (event.getFirst()) {
                case "join" -> {
                    if (!bars.containsKey(player.getUniqueId())) render(player);
                    return;
                }
                case "quit" -> {
                    hide(player);
                    return;
                }
                case "start" -> plugins.put(event.get(1), new Entry(event.get(2), event.get(3), Integer.parseInt(event.get(4))));
                case "update" -> {
                    // Prefer the most recently active plugin over one waiting on a dependency.
                    Entry entry = plugins.remove(event.get(1));
                    entry.description = event.get(2);
                    entry.step = Integer.parseInt(event.get(3));
                    plugins.put(event.get(1), entry);
                }
                case "complete" -> {
                    plugins.get(event.get(1)).finished = true;
                    if (plugins.values().stream().allMatch(entry -> entry.finished)) {
                        bars.values().forEach(BossBar::removeAll);
                        bars.clear();
                        plugins.clear();
                        return;
                    }
                }
            }
            Bukkit.getOnlinePlayers().forEach(this::render);
        }

        private void render(Player player) {
            int total = 0, finished = 0;
            double progress = 0;
            Entry active = null;
            for (var entry : plugins.values()) {
                if (!entry.canView(player)) continue;
                total++;
                if (entry.finished) {
                    finished++;
                    progress++;
                } else {
                    progress += entry.progress();
                    if (active == null || !entry.description.startsWith("Waiting for ")) active = entry;
                }
            }
            if (active == null) {
                hide(player);
                return;
            }
            String title = "§a§lNightbreak §f" + finished + "/" + total + " ▸ §e" + active.name + " §7· §f" + active.description;
            BossBar bar = bars.get(player.getUniqueId());
            if (bar == null) {
                bar = Bukkit.createBossBar(title, BarColor.GREEN, BarStyle.SEGMENTED_10);
                bar.setProgress(progress / total);
                bars.put(player.getUniqueId(), bar);
                bar.addPlayer(player);
            } else {
                bar.setTitle(title);
                bar.setProgress(progress / total);
            }
        }

        private void hide(Player player) {
            BossBar bar = bars.remove(player.getUniqueId());
            if (bar != null) bar.removeAll();
        }
    }

    private static final class Entry {
        private final String name;
        private final String permission;
        private final int totalSteps;
        private String description = "Initializing...";
        private int step;
        private boolean finished;

        private Entry(String name, String permission, int totalSteps) {
            this.name = name;
            this.permission = permission;
            this.totalSteps = Math.max(0, totalSteps);
        }

        private boolean canView(Player player) {
            return permission.isBlank() ? player.isOp() : player.hasPermission(permission);
        }

        private double progress() {
            // Steps announce their start. Reserve the last increment for the actual completion callback.
            return Math.min(step, totalSteps) / (totalSteps + 1.0);
        }
    }
}
