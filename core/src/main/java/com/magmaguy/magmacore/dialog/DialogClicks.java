package com.magmaguy.magmacore.dialog;

import com.google.gson.JsonElement;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.function.BiFunction;
import java.util.function.Function;

/** Spigot and Paper expose different, mutually exclusive APIs for minecraft:custom clicks. */
public final class DialogClicks {
    private DialogClicks() {}

    public interface Handler<T> {
        void click(Player player, String id, Function<String, T> input);
    }

    public static <T> boolean register(Plugin plugin, Listener listener, String prefix, Class<T> type,
                                       BiFunction<JsonElement, String, T> decode, Handler<T> handler) {
        try {
            Class.forName("org.bukkit.event.player.PlayerCustomClickEvent");
            Spigot.register(plugin, listener, prefix, decode, handler);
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
            var read = response.getReturnType().getMethod(type == String.class ? "getText" : "getBoolean", String.class);
            Bukkit.getPluginManager().registerEvent(event, listener, EventPriority.NORMAL, (ignored, click) -> {
                if (!event.isInstance(click) || click.isAsynchronous()) return;
                try {
                    String id = identifier.invoke(click).toString();
                    if (!id.startsWith(prefix)) return;
                    Object sender = connection.invoke(click);
                    if (!game.isInstance(sender)) return;
                    Object values = response.invoke(click);
                    handler.click((Player) player.invoke(sender), id, key -> {
                        if (values == null) return null;
                        try {
                            return type.cast(read.invoke(values, key));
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
        static <T> void register(Plugin plugin, Listener listener, String prefix,
                                 BiFunction<JsonElement, String, T> decode, Handler<T> handler) {
            Bukkit.getPluginManager().registerEvent(org.bukkit.event.player.PlayerCustomClickEvent.class,
                    listener, EventPriority.NORMAL, (ignored, event) -> {
                        if (!(event instanceof org.bukkit.event.player.PlayerCustomClickEvent click)
                                || event.isAsynchronous()) return;
                        String id = click.getId().toString();
                        if (id.startsWith(prefix))
                            handler.click(click.getPlayer(), id, key -> decode.apply(click.getData(), key));
                    }, plugin);
        }
    }
}
