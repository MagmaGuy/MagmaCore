package com.magmaguy.easyminecraftgoals.network;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Access to the server's own network listeners, for plugins that need to see a
 * connection before the Minecraft protocol handlers do.
 *
 * <p>Nothing here names a server-internal class, field or method: the listener
 * list is found by its declared type ({@code List<ChannelFuture>}), so the same
 * code runs on every supported Spigot and Paper version.</p>
 */
public final class ServerNetworkAccess {

    private static volatile Method virtualHostMethod;
    private static volatile boolean virtualHostResolved;

    private ServerNetworkAccess() {
    }

    /**
     * The channels the server accepts Minecraft connections on.
     *
     * @return the bound listener channels; empty while the server has not bound
     * yet (Paper's late-bind) or when the internals could not be read
     */
    public static List<Channel> listenerChannels() {
        List<Channel> channels = new ArrayList<>();
        try {
            Object craftServer = Bukkit.getServer();
            Object minecraftServer = craftServer.getClass().getMethod("getServer").invoke(craftServer);
            if (minecraftServer == null) return channels;
            for (Class<?> type = minecraftServer.getClass(); type != null && type != Object.class;
                 type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                    Object holder = read(field, minecraftServer);
                    if (holder == null || holder == minecraftServer) continue;
                    collectListenerChannels(holder, channels);
                    if (!channels.isEmpty()) return channels;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Unknown server implementation: the caller falls back to its other routes.
        }
        return channels;
    }

    private static void collectListenerChannels(Object holder, List<Channel> channels) {
        for (Field field : holder.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType())) continue;
            if (!holdsChannelFutures(field.getGenericType())) continue;
            Object value = read(field, holder);
            if (!(value instanceof List<?> list)) continue;
            synchronized (list) {
                for (Object element : list) {
                    if (element instanceof ChannelFuture future && future.channel() != null) {
                        channels.add(future.channel());
                    }
                }
            }
        }
    }

    private static boolean holdsChannelFutures(Type type) {
        if (!(type instanceof ParameterizedType parameterized)) return false;
        Type[] arguments = parameterized.getActualTypeArguments();
        return arguments.length == 1 && arguments[0] == ChannelFuture.class;
    }

    /** Whether {@link #virtualHost(Player)} can answer on this server (Paper and its forks). */
    public static boolean exposesVirtualHost() {
        return virtualHostMethod() != null;
    }

    private static Method virtualHostMethod() {
        Method method = virtualHostMethod;
        if (method != null || virtualHostResolved) return method;
        synchronized (ServerNetworkAccess.class) {
            if (!virtualHostResolved) {
                try {
                    virtualHostMethod = Player.class.getMethod("getVirtualHost");
                } catch (NoSuchMethodException | RuntimeException absent) {
                    virtualHostMethod = null;
                }
                virtualHostResolved = true;
            }
            return virtualHostMethod;
        }
    }

    private static Object read(Field field, Object owner) {
        try {
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException | RuntimeException inaccessible) {
            return null;
        }
    }

    /**
     * The host name and port the player's client says it connected to. The
     * value comes from the client's handshake, so treat it as a claim to verify,
     * never as a fact.
     *
     * @return the address, or {@code null} when the server does not expose it
     * (Spigot), in which case the caller reads it from the login event
     */
    public static InetSocketAddress virtualHost(Player player) {
        if (player == null) return null;
        Method method = virtualHostMethod();
        if (method == null) return null;
        try {
            Object result = method.invoke(player);
            return result instanceof InetSocketAddress address ? address : null;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return null;
        }
    }
}
