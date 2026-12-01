package com.magmaguy.magmacore.scripting;

import com.magmaguy.magmacore.MagmaCore;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Keyed values a Lua script keeps on a player, for scripts that run in separate Lua instances and must agree on
 * something: {@code em.player_data} in Lua. Nothing is written to a file of ours. A player's values live in one
 * nested container of their PersistentDataContainer, named after the plugin that shades this copy of MagmaCore, so
 * each plugin has a space of its own and removing that one key clears it.
 *
 * <p>Every entry carries the time it was written and the time it expires, and no entry can outlive
 * {@link #MAX_TTL_SECONDS}. A dead entry reads as absent and is deleted by the next read, write or join of that
 * player. Clearing a key or the whole space for every player cannot reach offline players, whose data no server
 * lets a plugin write, so it records the time of the clear in the main world's container instead: entries written
 * before it are dead wherever they are found. A clear record is dropped once it is older than the longest
 * lifetime, when nothing it covers can still exist.
 *
 * <p>This class keeps no per-player state in memory. All calls belong to the server thread.
 */
public final class ScriptPlayerData {
    public static final int MAX_KEYS = 64;
    public static final int MAX_KEY_LENGTH = 64;
    public static final int MAX_STRING_BYTES = 256;
    public static final long DEFAULT_TTL_SECONDS = 7 * 86_400L;
    public static final long MAX_TTL_SECONDS = 30 * 86_400L;

    private static final String SPACE = "script_player_data";
    private static final String CLEARS = "script_player_data_clears";
    // '/' is valid in a NamespacedKey and refused in a script key, so these cannot collide with one.
    private static final String GENERATION = "meta/generation";
    private static final String ALL_CLEARED = "meta/all";

    /** Epoch milliseconds. Tests replace it. */
    static LongSupplier clock = System::currentTimeMillis;
    private static int generation = 1;
    private static Listener joinSweep;
    private static boolean warnedFull;

    private ScriptPlayerData() {
    }

    public enum WriteResult {STORED, FULL}

    /**
     * Registers the join sweep that deletes a returning player's dead entries, which is what removes the data of a
     * script nobody runs any more. Safe to call on every enable and reload.
     */
    public static void enable(JavaPlugin plugin) {
        if (plugin == null || !plugin.isEnabled() || joinSweep != null) return;
        joinSweep = new JoinSweep();
        Bukkit.getPluginManager().registerEvents(joinSweep, plugin);
        World world = mainWorld();
        if (world != null) pruneClears(world, clock.getAsLong());
    }

    public static void shutdown() {
        if (joinSweep != null) HandlerList.unregisterAll(joinSweep);
        joinSweep = null;
        warnedFull = false;
        Keys.cached = null;
    }

    /**
     * A plugin raises this in a release to discard everything its earlier releases stored: a player's space with
     * another generation is deleted when they next join or a script next touches it.
     */
    public static void setGeneration(int newGeneration) {
        generation = newGeneration;
    }

    public static long nowSeconds() {
        return clock.getAsLong() / 1000L;
    }

    /** The stored String, Double or Boolean, or null when the key is unset, expired or cleared. */
    public static Object get(Player player, String key) {
        Space space = open(player);
        PersistentDataContainer entry = space.data.get(space.keys.script(key), PersistentDataType.TAG_CONTAINER);
        space.close();
        return entry == null ? null : value(entry, space.keys);
    }

    /**
     * Stores a String, Double or Boolean for {@code ttlSeconds}, restarting the lifetime of an existing key.
     * {@link WriteResult#FULL} means the player already holds {@link #MAX_KEYS} other live keys in this space and
     * nothing was written.
     */
    public static WriteResult set(Player player, String key, Object value, long ttlSeconds) {
        if (ttlSeconds < 1 || ttlSeconds > MAX_TTL_SECONDS)
            throw new IllegalArgumentException("Player data ttl must be between 1 and " + MAX_TTL_SECONDS
                    + " seconds, got " + ttlSeconds);
        Space space = open(player);
        NamespacedKey scriptKey = space.keys.script(key);
        // The value is checked before the count, so a script bug is reported even when the space is full.
        PersistentDataContainer entry = space.data.getAdapterContext().newPersistentDataContainer();
        if (value instanceof String text) {
            if (text.getBytes(StandardCharsets.UTF_8).length > MAX_STRING_BYTES)
                throw new IllegalArgumentException("Player data strings hold at most " + MAX_STRING_BYTES
                        + " bytes; '" + key + "' was given " + text.getBytes(StandardCharsets.UTF_8).length);
            entry.set(space.keys.value, PersistentDataType.STRING, text);
        } else if (value instanceof Number number) {
            if (!Double.isFinite(number.doubleValue()))
                throw new IllegalArgumentException("Player data numbers must be finite; '" + key + "' was not");
            entry.set(space.keys.value, PersistentDataType.DOUBLE, number.doubleValue());
        } else if (value instanceof Boolean flag) {
            entry.set(space.keys.value, PersistentDataType.BOOLEAN, flag);
        } else {
            throw new IllegalArgumentException("Player data holds a string, a number or a boolean; '" + key
                    + "' was given " + (value == null ? "nothing" : value.getClass().getSimpleName()));
        }
        if (!space.data.has(scriptKey, PersistentDataType.TAG_CONTAINER) && space.entries() >= MAX_KEYS) {
            space.close();
            if (!warnedFull) {
                warnedFull = true;
                Logger.warn("Script player data is full for " + player.getName() + ": " + MAX_KEYS
                        + " keys in the " + space.keys.namespace + " space. The write of '" + key
                        + "' was refused. Scripts must remove keys they no longer need.");
            }
            return WriteResult.FULL;
        }
        // A write in the same millisecond as a clear must survive it.
        long written = Math.max(space.now, space.clearedAt(scriptKey) + 1);
        entry.set(space.keys.written, PersistentDataType.LONG, written);
        entry.set(space.keys.expires, PersistentDataType.LONG, written + ttlSeconds * 1000L);
        space.data.set(scriptKey, PersistentDataType.TAG_CONTAINER, entry);
        space.dirty = true;
        space.close();
        return WriteResult.STORED;
    }

    /** True when a live value was removed. */
    public static boolean remove(Player player, String key) {
        Space space = open(player);
        NamespacedKey scriptKey = space.keys.script(key);
        boolean existed = space.data.has(scriptKey, PersistentDataType.TAG_CONTAINER);
        if (existed) {
            space.data.remove(scriptKey);
            space.dirty = true;
        }
        space.close();
        return existed;
    }

    /** Deletes the player's dead entries and returns how many live ones remain. */
    public static int sweep(Player player) {
        Space space = open(player);
        int live = space.entries();
        space.close();
        return live;
    }

    /** Removes the player's whole space. True when there was one. */
    public static boolean clear(Player player) {
        requireServerThread();
        NamespacedKey spaceKey = Keys.of().space;
        boolean existed = player.getPersistentDataContainer().has(spaceKey, PersistentDataType.TAG_CONTAINER);
        player.getPersistentDataContainer().remove(spaceKey);
        return existed;
    }

    /** Kills this key for every player, online or not. False when no world is loaded to record it in. */
    public static boolean clearForEveryone(String key) {
        return recordClear(Keys.of().script(key));
    }

    /** Kills every key in this plugin's space for every player. False when no world is loaded to record it in. */
    public static boolean wipe() {
        Keys keys = Keys.of();
        return recordClear(keys.allCleared);
    }

    private static boolean recordClear(NamespacedKey marker) {
        requireServerThread();
        World world = mainWorld();
        if (world == null) return false;
        long now = clock.getAsLong();
        pruneClears(world, now);
        Keys keys = Keys.of();
        PersistentDataContainer holder = world.getPersistentDataContainer();
        PersistentDataContainer clears = holder.get(keys.clears, PersistentDataType.TAG_CONTAINER);
        if (clears == null) clears = holder.getAdapterContext().newPersistentDataContainer();
        clears.set(marker, PersistentDataType.LONG, now);
        holder.set(keys.clears, PersistentDataType.TAG_CONTAINER, clears);
        // Online players lose the data now instead of on their next read.
        for (Player player : Bukkit.getOnlinePlayers()) sweep(player);
        return true;
    }

    /** Drops clear records older than the longest lifetime: nothing they cover can still exist. */
    private static void pruneClears(World world, long now) {
        Keys keys = Keys.of();
        PersistentDataContainer holder = world.getPersistentDataContainer();
        PersistentDataContainer clears = holder.get(keys.clears, PersistentDataType.TAG_CONTAINER);
        if (clears == null) return;
        boolean changed = false;
        for (NamespacedKey marker : new ArrayList<>(clears.getKeys())) {
            Long at = clears.get(marker, PersistentDataType.LONG);
            if (at != null && at + MAX_TTL_SECONDS * 1000L > now) continue;
            clears.remove(marker);
            changed = true;
        }
        if (!changed) return;
        if (clears.isEmpty()) holder.remove(keys.clears);
        else holder.set(keys.clears, PersistentDataType.TAG_CONTAINER, clears);
    }

    private static Object value(PersistentDataContainer entry, Keys keys) {
        if (entry.has(keys.value, PersistentDataType.STRING)) return entry.get(keys.value, PersistentDataType.STRING);
        if (entry.has(keys.value, PersistentDataType.DOUBLE)) return entry.get(keys.value, PersistentDataType.DOUBLE);
        if (entry.has(keys.value, PersistentDataType.BOOLEAN))
            return entry.get(keys.value, PersistentDataType.BOOLEAN);
        return null;
    }

    private static World mainWorld() {
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    private static void requireServerThread() {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("Script player data requires the server thread");
    }

    /** Reads the player's space with every dead entry already removed. {@link Space#close} writes changes back. */
    private static Space open(Player player) {
        requireServerThread();
        Keys keys = Keys.of();
        long now = clock.getAsLong();
        PersistentDataContainer holder = player.getPersistentDataContainer();
        PersistentDataContainer data = holder.get(keys.space, PersistentDataType.TAG_CONTAINER);
        boolean stored = data != null;
        World world = mainWorld();
        PersistentDataContainer clears = world == null ? null
                : world.getPersistentDataContainer().get(keys.clears, PersistentDataType.TAG_CONTAINER);
        Space space = new Space(holder, keys, now, clears, stored);
        if (!stored) {
            space.data = holder.getAdapterContext().newPersistentDataContainer();
            return space;
        }
        Integer storedGeneration = data.get(keys.generation, PersistentDataType.INTEGER);
        if (storedGeneration == null || storedGeneration != generation) {
            space.data = holder.getAdapterContext().newPersistentDataContainer();
            space.dirty = true;
            return space;
        }
        space.data = data;
        for (NamespacedKey scriptKey : new ArrayList<>(data.getKeys())) {
            if (scriptKey.equals(keys.generation)) continue;
            if (space.alive(scriptKey)) continue;
            data.remove(scriptKey);
            space.dirty = true;
        }
        return space;
    }

    private static final class Space {
        private final PersistentDataContainer holder;
        private final Keys keys;
        private final long now;
        private final PersistentDataContainer clears;
        private final boolean stored;
        private PersistentDataContainer data;
        private boolean dirty;

        private Space(PersistentDataContainer holder, Keys keys, long now, PersistentDataContainer clears,
                      boolean stored) {
            this.holder = holder;
            this.keys = keys;
            this.now = now;
            this.clears = clears;
            this.stored = stored;
        }

        private int entries() {
            return data.getKeys().size() - (data.has(keys.generation, PersistentDataType.INTEGER) ? 1 : 0);
        }

        private long clearedAt(NamespacedKey scriptKey) {
            if (clears == null) return Long.MIN_VALUE + 1;
            Long key = clears.get(scriptKey, PersistentDataType.LONG);
            Long all = clears.get(keys.allCleared, PersistentDataType.LONG);
            return Math.max(key == null ? Long.MIN_VALUE + 1 : key, all == null ? Long.MIN_VALUE + 1 : all);
        }

        private boolean alive(NamespacedKey scriptKey) {
            PersistentDataContainer entry = data.get(scriptKey, PersistentDataType.TAG_CONTAINER);
            if (entry == null) return false;
            Long written = entry.get(keys.written, PersistentDataType.LONG);
            Long expires = entry.get(keys.expires, PersistentDataType.LONG);
            if (written == null || expires == null || value(entry, keys) == null) return false;
            // An expiry beyond the ceiling cannot come from this build's set(). The extra day keeps a clock
            // correction from killing an entry written at the ceiling.
            return expires > now && expires <= now + (MAX_TTL_SECONDS + 86_400L) * 1000L
                    && written > clearedAt(scriptKey);
        }

        /** An empty space leaves nothing behind in the player's container. */
        private void close() {
            if (entries() == 0) {
                if (stored) holder.remove(keys.space);
                return;
            }
            if (!dirty) return;
            data.set(keys.generation, PersistentDataType.INTEGER, generation);
            holder.set(keys.space, PersistentDataType.TAG_CONTAINER, data);
        }
    }

    private static final class Keys {
        private static Keys cached;
        private final String namespace;
        private final NamespacedKey space, clears, generation, allCleared, value, written, expires;

        private Keys(String namespace) {
            this.namespace = namespace;
            space = named(SPACE);
            clears = named(CLEARS);
            generation = named(GENERATION);
            allCleared = named(ALL_CLEARED);
            value = named("v");
            written = named("w");
            expires = named("e");
        }

        /** The namespace is the plugin that shades this copy of MagmaCore, as {@code new NamespacedKey(plugin, ..)}. */
        private static Keys of() {
            MagmaCore core = MagmaCore.getInstance();
            if (core == null) throw new IllegalStateException("Script player data needs an initialized MagmaCore");
            String namespace = core.getRequestingPlugin().getName().toLowerCase(Locale.ROOT);
            if (cached == null || !cached.namespace.equals(namespace)) cached = new Keys(namespace);
            return cached;
        }

        private NamespacedKey named(String key) {
            return NamespacedKey.fromString(namespace + ":" + key);
        }

        private NamespacedKey script(String key) {
            if (key == null || key.isEmpty() || key.length() > MAX_KEY_LENGTH || !key.chars().allMatch(Keys::allowed))
                throw new IllegalArgumentException("A player data key is 1 to " + MAX_KEY_LENGTH
                        + " characters of a-z, 0-9, '_', '.' and '-', got '" + key + "'");
            return named(key);
        }

        private static boolean allowed(int character) {
            return character >= 'a' && character <= 'z' || character >= '0' && character <= '9'
                    || character == '_' || character == '.' || character == '-';
        }
    }

    private static final class JoinSweep implements Listener {
        @EventHandler(priority = EventPriority.LOWEST)
        public void onJoin(PlayerJoinEvent event) {
            try {
                sweep(event.getPlayer());
            } catch (RuntimeException failure) {
                Logger.warn("Could not sweep script player data for " + event.getPlayer().getName() + ": "
                        + failure.getMessage());
            }
        }
    }
}
