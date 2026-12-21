package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import java.util.*;
import java.util.function.*;

import static com.magmaguy.magmacore.nightbreak.SetupWizard.name;

/** Navigation only. Gameplay actions use the owning plugin's normal commands and permissions. */
final class SetupGuide {
    private final SetupAdministration ui;
    private final Player player;
    private final SetupWizard.Session session;
    private final String slug;
    private final Runnable back;

    SetupGuide(SetupAdministration ui, String slug) {
        this(ui, slug, ui.session::overview);
    }

    SetupGuide(SetupAdministration ui, String slug, Runnable back) {
        this.ui = ui;
        this.player = ui.player;
        this.session = ui.session;
        this.slug = slug;
        this.back = back;
    }

    private NightbreakSetup.Peer peer() {
        return NightbreakSetup.peers().stream().filter(p -> p.slug().equals(slug)).findFirst().orElse(null);
    }

    void home() {
        var view = session.snapshot();
        String root = view.manage.get(slug);
        if (root == null) {
            session.end("");
            return;
        }
        String about = switch (slug) {
            case "betterstructures" -> "Structures appear as players explore newly generated chunks.";
            case "betterfood" -> "BetterFood automatically feeds players from their inventory. Use /betterfood to change your preferences.";
            case "resurrectionchest" -> SetupCopy.RESURRECTION_CHEST
                    + "\n\nBy default, attach a sign to a chest at home and write [DeathChest] on the first line.";
            case "eternaltd" -> "Choose a map and defend it against waves of enemies.";
            case "cannonrtp" -> "Place cannons and check where they send players.";
            case "resourcepackmanager" -> "Check how your server delivers resource packs.";
            case "freeminecraftmodels" -> "Explore furniture, pets and mounts in the model menu.";
            case "elitemobs" -> "Use Setup to manage the Guild hub, dungeons, events and model packs.";
            default -> "";
        };
        var next = ui.page(name(slug), name(slug), about);
        var count = view.missingCounts(player).get(slug);
        ui.add(next, "Setup" + (count != null && count > 0 ? " §b(" + count + " missing)" : ""),
                Material.COMPARATOR, "Open plugin settings and content",
                () -> session.openMenu("guide", this::home, root + " setup"));
        switch (slug) {
            case "betterstructures" -> {
                if (player.hasPermission("betterstructures.*")) {
                    ui.add(next, "Recent structures", Material.COMPASS, "Teleport to a recently generated structure",
                            () -> browse("recent", "Recent structures", 0, this::home));
                    ui.add(next, "Place a structure", Material.BRICKS, "Choose a schematic and placement type",
                            () -> browse("schematics", "Schematics", 0, this::home));
                }
            }
            case "elitemobs" -> destinationsButton(next, this::home);
            case "freeminecraftmodels" -> {
                if (player.hasPermission("freeminecraftmodels.menu")) models(next, this::home);
            }
            case "eternaltd" -> maps(next, this::home);
            case "resourcepackmanager" -> {
                if (player.hasPermission("resourcepackmanager.*")) discovery(next);
            }
            case "cannonrtp" -> {
                command(next, "My cannons", Material.DISPENSER, "List configured cannons", "wc list");
                command(next, "Check destinations", Material.COMPASS, "Show cannon status in chat", "wc status");
            }
        }
        ui.add(next, "Settings", Material.REDSTONE, "Nightbreak settings and notifications", () -> ui.settingsFrom(this::home));
        ui.add(next, "Help", Material.BOOK, "View commands and support", () -> help(0));
        ui.show(next, back);
    }

    /** A completion screen links to the activity itself. Keep setup and help on the plugin guide. */
    void discovery(SetupPage page) {
        switch (slug) {
            case "elitemobs" -> {
                destinationsButton(page, back);
                return;
            }
            case "freeminecraftmodels" -> {
                if (player.hasPermission("freeminecraftmodels.menu")) {
                    models(page, back);
                    return;
                }
            }
            case "resourcepackmanager" -> {
                if (player.hasPermission("resourcepackmanager.*")) {
                    command(page, "Check pack delivery", Material.CHEST, name(slug) + " · Show the report in chat", "rspm status");
                    return;
                }
            }
            case "eternaltd" -> {
                maps(page, back);
                return;
            }
            case "betterstructures" -> {
                ui.add(page, "Find structures", Material.BRICKS, name(slug) + " · Generation and locations", this::home);
                return;
            }
            case "cannonrtp" -> {
                command(page, "Check cannons", Material.DISPENSER, name(slug) + " · Show cannon status", "wc status");
                return;
            }
        }
        ui.add(page, name(slug), SetupWizard.icon(slug), "Open the plugin guide", this::home);
    }

    private void maps(SetupPage page, Runnable previous) {
        ui.add(page, "Play a map", Material.BOW, name(slug) + " · Choose an in-season level",
                () -> browse("levels", "Available maps", 0, previous));
    }

    private void models(SetupPage page, Runnable previous) {
        ui.add(page, "Browse models", Material.ARMOR_STAND, name(slug) + " · Furniture, pets and mounts",
                () -> session.openMenu("previous menu", previous, "fmm menu"));
    }

    private void destinationsButton(SetupPage page, Runnable previous) {
        ui.add(page, "EliteMobs destinations", Material.COMPASS, "Visit the Guild hub or choose an adventure",
                () -> destinations(0, previous));
    }

    @SuppressWarnings("unchecked")
    private void destinations(int requested, Runnable previous) {
        var owner = peer();
        if (owner == null || !session.snapshot().manage.containsKey(slug)) {
            previous.run();
            return;
        }
        var response = owner.call(player, "destinations");
        // A previous plugin build may not yet expose its destinations.
        var entries = response instanceof Map<?, ?> ? (Map<String, List<String>>) response : Map.<String, List<String>>of();
        var ids = List.copyOf(entries.keySet());
        int pages = Math.max(1, Math.ceilDiv(ids.size(), 6));
        int page = Math.clamp(requested, 0, pages - 1);
        String message = response == null ? "Open EliteMobs setup to manage content."
                : ids.isEmpty() ? "No destinations available. Only installed places you can visit appear here. Events and model packs stay in Setup."
                : "";
        String title = "Destinations" + (pages > 1 ? "  §b" + (page + 1) + "/" + pages : "");
        var next = ui.page(title, "EliteMobs destinations", message);
        for (String id : ids.subList(page * 6, Math.min(ids.size(), page * 6 + 6))) {
            var item = entries.get(id);
            ui.add(next, SetupCopy.shorten(item.get(0), 34), Material.valueOf(item.get(2)), item.get(1), () -> {
                Object result = owner.call(player, "visit", id);
                if ("menu".equals(result))
                    session.destinationReturn = new SetupWizard.DestinationReturn(slug, () -> destinations(page, previous));
                else if ("travel".equals(result)) session.end("");
                else destinations(page, previous);
            });
        }
        pagination(next, ids.size(), page, index -> destinations(index, previous));
        if (player.hasPermission("elitemobs.setup"))
            ui.add(next, "Set up content", Material.COMPARATOR, "Install and manage all EliteMobs packs",
                    () -> session.openMenu("destinations", () -> destinations(page, previous), "em setup"));
        ui.show(next, previous);
    }

    private void command(SetupPage page, String label, Material icon, String detail, String command) {
        ui.add(page, label, icon, detail, () -> session.run(command));
    }

    @SuppressWarnings("unchecked")
    void help(int page) {
        var owner = peer();
        if (owner == null || !(owner.call(player, "help") instanceof Map<?, ?> entries)) {
            session.end("§ePlugin help is unavailable.");
            return;
        }
        var commands = new LinkedHashMap<>((Map<String, String>) entries);
        if (slug.equals("betterfood") && player.hasPermission("betterfood.admin")) {
            commands.put("/betterfood toggleeating", "Change automatic eating for yourself.");
            commands.put("/betterfood togglemessage", "Change automatic eating messages for yourself.");
            commands.put("/betterfood setup", "Open settings and manage plugin updates.");
            commands.put("/betterfood recommendedplugins", "See recommended plugins.");
        }
        var keys = List.copyOf(commands.keySet());
        var next = ui.page("Help", name(slug) + " commands", "Select a command to see how to use it.");
        list(next, keys, page, this::help, commands::get, key -> {
            var detail = ui.page("Help", "Command usage", key + "\n\n" + commands.get(key));
            ui.show(detail, () -> help(page));
        });
        String section = slug.equals("cannonrtp") ? "WorldCannon" : name(slug);
        String article = slug.equals("betterfood") || slug.equals("cannonrtp") ? "info" : "setup";
        next.link("Documentation", "https://wiki.nightbreak.io/" + section + "/" + article + "/", "Read the " + name(slug) + " wiki");
        next.link("Discord support", "https://discord.gg/eSxvPbWYy4", "Open the support server");
        if (session.snapshot().manage.containsKey(slug)) ui.show(next, this::home);
        else ui.show(next, () -> session.end(""));
    }

    private void browse(String key, String title, int page, Runnable previous) {
        var owner = peer();
        if (owner == null || !(owner.call(player, "browse", key) instanceof List<?> entries)) {
            previous.run();
            return;
        }
        var options = entries.stream().map(Object::toString).toList();
        var next = ui.page(title, title, options.isEmpty() ? "Nothing available yet." : "");
        list(next, options, page, index -> browse(key, title, index, previous), id -> switch (key) {
            case "recent" -> "Teleport to " + id;
            case "levels" -> "Join " + id;
            default -> "Choose placement for " + id;
        }, id -> {
            if (!(owner.call(player, "browse", key) instanceof List<?> current) || !current.contains(id)) {
                previous.run();
                return;
            }
            switch (key) {
                case "recent" -> session.run("betterstructures teleport " + id);
                case "levels" -> session.run("etd join " + id);
                case "schematics" -> placement(id, () -> browse(key, title, page, previous));
            }
        });
        ui.show(next, previous);
    }

    private void placement(String id, Runnable back) {
        var next = ui.page("Placement", "Choose a placement", id);
        for (String type : List.of("SURFACE", "SKY", "LIQUID_SURFACE", "UNDERGROUND_SHALLOW", "UNDERGROUND_DEEP")) {
            String label = type.replace('_', ' ').toLowerCase(Locale.ROOT);
            ui.add(next, label, Material.BRICKS, "Review placement", () -> {
                var confirm = ui.page("Placement", "Place this structure?", id + "\n" + label
                        + "\nThis changes blocks in your current chunk.");
                command(confirm, "§cPlace in my chunk", Material.RED_CONCRETE, "Change blocks here",
                        "betterstructures place " + id + " " + type);
                ui.show(confirm, () -> placement(id, back));
            });
        }
        ui.show(next, back);
    }

    private void list(SetupPage next, List<String> options, int requested, IntConsumer open,
                      Function<String, String> detail, Consumer<String> select) {
        int page = Math.clamp(requested, 0, Math.max(0, (options.size() - 1) / 6));
        for (String id : options.subList(page * 6, Math.min(options.size(), page * 6 + 6)))
            ui.add(next, SetupCopy.shorten(id, 34), Material.PAPER, id + "\n" + detail.apply(id), () -> select.accept(id));
        pagination(next, options.size(), page, open);
    }

    private void pagination(SetupPage next, int size, int page, IntConsumer open) {
        if (page > 0) session.button(next, "previous", "Previous page", Material.ARROW, "", () -> open.accept(page - 1));
        if (page * 6 + 6 < size) session.button(next, "next", "Next page", Material.ARROW, "", () -> open.accept(page + 1));
    }
}
