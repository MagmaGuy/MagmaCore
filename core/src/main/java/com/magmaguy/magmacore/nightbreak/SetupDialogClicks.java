package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonElement;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.function.Function;

/** Spigot and Paper expose different, mutually exclusive APIs for minecraft:custom clicks. */
final class SetupDialogClicks {
    private SetupDialogClicks() {}

    interface Handler {
        void click(Player player, String id, Function<String, Boolean> input);
    }

    static boolean register(JavaPlugin plugin, Listener listener, Handler handler) {
        try {
            Class.forName("org.bukkit.event.player.PlayerCustomClickEvent");
            Spigot.register(plugin, listener, handler);
            return true;
        } catch (ClassNotFoundException | LinkageError unavailable) {
            // Paper uses its own event. Early dialog builds expose neither event.
        }
        try {
            var event = Class.forName("io.papermc.paper.event.player.PlayerCustomClickEvent").asSubclass(Event.class);
            var connection = event.getMethod("getCommonConnection");
            var game = Class.forName("io.papermc.paper.connection.PlayerGameConnection");
            var player = game.getMethod("getPlayer");
            var identifier = event.getMethod("getIdentifier");
            var response = event.getMethod("getDialogResponseView");
            var read = response.getReturnType().getMethod("getBoolean", String.class);
            Bukkit.getPluginManager().registerEvent(event, listener, EventPriority.NORMAL, (ignored, click) -> {
                if (!event.isInstance(click) || click.isAsynchronous()) return;
                try {
                    String id = identifier.invoke(click).toString();
                    if (!id.startsWith(SetupPage.ACTION_PREFIX)) return;
                    Object sender = connection.invoke(click);
                    if (!game.isInstance(sender)) return;
                    Object values = response.invoke(click);
                    handler.click((Player) player.invoke(sender), id, key -> {
                        if (values == null) return null;
                        try {
                            return (Boolean) read.invoke(values, key);
                        } catch (ReflectiveOperationException unavailable) {
                            return null;
                        }
                    });
                } catch (ReflectiveOperationException failure) {
                    throw new EventException(failure);
                }
            }, plugin);
            return true;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return false;
        }
    }

    // Only link the Spigot event class on a server that has it.
    private static final class Spigot {
        static void register(JavaPlugin plugin, Listener listener, Handler handler) {
            Bukkit.getPluginManager().registerEvent(org.bukkit.event.player.PlayerCustomClickEvent.class,
                    listener, EventPriority.NORMAL, (ignored, event) -> {
                        if (!(event instanceof org.bukkit.event.player.PlayerCustomClickEvent click)
                                || event.isAsynchronous()) return;
                        String id = click.getId().toString();
                        if (id.startsWith(SetupPage.ACTION_PREFIX))
                            handler.click(click.getPlayer(), id, key -> checkbox(click.getData(), key));
                    }, plugin);
        }
    }

    static Boolean checkbox(JsonElement data, String key) {
        if (data == null || !data.isJsonObject()) return null;
        JsonElement value = data.getAsJsonObject().get(key);
        if (value == null || !value.isJsonPrimitive()) return null;
        var field = value.getAsJsonPrimitive();
        if (field.isBoolean()) return field.getAsBoolean();
        // CraftBukkit converts NBT bytes to JSON numbers.
        if (!field.isNumber()) return null;
        return switch (field.getAsString()) {
            case "1" -> true;
            case "0" -> false;
            default -> null;
        };
    }
}
