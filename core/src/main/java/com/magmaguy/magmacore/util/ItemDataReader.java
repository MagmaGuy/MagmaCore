package com.magmaguy.magmacore.util;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reads an item's persistent data without its ItemMeta where the server allows it. hasItemMeta and getItemMeta each
 * decode and copy the whole item, lore included, which is too much for a check made every tick or on every slot.
 * Paper's items read their data in place. Spigot has no such method, so there a server adapter does it, and without
 * one these fall back to the meta.
 */
public final class ItemDataReader {
    private static final Access IN_PLACE = Access.find(ItemStack.class);
    private static volatile NativeItems nativeItems;

    private ItemDataReader() { }

    /**
     * Reads data straight from the server's own items. Neither method may change the item or hand out its data. One that
     * throws sends that read to the item's meta, so throw rather than report a key absent when the answer is unknown.
     */
    public interface NativeItems {
        /** False for an item this cannot read, such as one a plugin created and no inventory has held. */
        boolean reads(ItemStack item);

        /** Whether the item has this key, whatever its type. */
        boolean has(ItemStack item, NamespacedKey key);

        /** The text under this key, or null without the key. Throws when the key holds another type. */
        String readString(ItemStack item, NamespacedKey key);

        /** A new item of the server's own kind, without data, for {@link #install} to try these on. */
        ItemStack probe();
    }

    /**
     * Gives servers without a read in place an adapter's. It is first tried on a probe item against what the item's meta
     * wrote; one that cannot be created, fails or disagrees is not used and logs one line. Later calls keep the first.
     */
    public static void install(Supplier<NativeItems> adapter, Logger logger) {
        if (IN_PLACE != null || nativeItems != null) return;
        try {
            NativeItems items = adapter.get();
            if (items == null) return;
            prove(items);
            nativeItems = items;
        } catch (RuntimeException | LinkageError unusable) {
            logger.log(Level.WARNING, "This server''s items cannot be read directly, so item checks stay slower: {0}",
                    String.valueOf(unusable));
        }
    }

    private static void prove(NativeItems items) {
        NamespacedKey text = new NamespacedKey("magmacore", "probe_text");
        NamespacedKey number = new NamespacedKey("magmacore", "probe_number");
        ItemStack probe = items.probe();
        expect(items, probe, text, null);
        ItemMeta meta = probe.getItemMeta();
        PersistentDataContainer data = meta.getPersistentDataContainer();
        data.set(text, PersistentDataType.STRING, "first");
        data.set(number, PersistentDataType.BYTE, (byte) 1);
        probe.setItemMeta(meta);
        expect(items, probe, text, "first");
        expect(items, probe, number, (byte) 1);
        expect(items, probe, new NamespacedKey("magmacore", "probe_absent"), null);
        // The same item again after a change, so a read that remembers an old answer is caught too.
        data.set(text, PersistentDataType.STRING, "second");
        data.remove(number);
        probe.setItemMeta(meta);
        expect(items, probe, text, "second");
        expect(items, probe, number, null);
    }

    private static void expect(NativeItems items, ItemStack probe, NamespacedKey key, Object stored) {
        boolean agrees = items.reads(probe) && items.has(probe, key) == (stored != null);
        if (agrees) try {
            agrees = Objects.equals(items.readString(probe, key), stored);
        } catch (RuntimeException otherType) {
            agrees = stored != null && !(stored instanceof String);
        }
        if (!agrees) throw new IllegalStateException("a direct read of " + key + " disagrees with the item's meta");
    }

    /**
     * The text stored under this key, or null when the item is null, air, has no meta or lacks the key. Like the meta's
     * own data, throws IllegalArgumentException when the key holds another type.
     */
    public static String readString(ItemStack item, NamespacedKey key) {
        return IN_PLACE == null ? readStringNatively(nativeItems, item, key) : readString(IN_PLACE, item, key);
    }

    /**
     * False when the item cannot carry this key, so its meta need not be read. True means it may: exact where the data
     * is read in place, otherwise whether the item has meta at all, so a caller still checks the meta it then reads.
     */
    public static boolean mayCarry(ItemStack item, NamespacedKey key) {
        return IN_PLACE == null ? mayCarryNatively(nativeItems, item, key) : mayCarry(IN_PLACE, item, key);
    }

    /** Through the adapter when there is one and it can answer, otherwise through the meta. */
    static String readStringNatively(NativeItems items, ItemStack item, NamespacedKey key) {
        if (item == null || item.getType().isAir()) return null;
        try {
            if (items != null && items.reads(item)) return items.readString(item, key);
        } catch (RuntimeException | LinkageError unknown) {
            // Another type, or a failed read: the meta gives the answer, or the exception callers always got.
        }
        return readString((Access) null, item, key);
    }

    /** Through the adapter when there is one and it can answer, otherwise through the meta. */
    static boolean mayCarryNatively(NativeItems items, ItemStack item, NamespacedKey key) {
        if (item == null || item.getType().isAir()) return false;
        try {
            if (items != null && items.reads(item)) return items.has(item, key);
        } catch (RuntimeException | LinkageError unknown) {
            // The meta answers instead.
        }
        return mayCarry((Access) null, item, key);
    }

    static String readString(Access access, ItemStack item, NamespacedKey key) {
        if (item == null || item.getType().isAir()) return null;
        if (access != null) return access.readString(item, key);
        if (!item.hasItemMeta()) return null;
        ItemMeta meta = item.getItemMeta();
        return meta == null ? null : meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    static boolean mayCarry(Access access, ItemStack item, NamespacedKey key) {
        if (item == null || item.getType().isAir()) return false;
        return access == null ? item.hasItemMeta() : access.has(item, key);
    }

    /** Paper's {@code ItemStack.getPersistentDataContainer()}, a read-only view that is not in the Spigot API. */
    record Access(MethodHandle get, MethodHandle has) {
        /** Null when this item type has no such method. */
        static Access find(Class<? extends ItemStack> itemType) {
            try {
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandle data = lookup.unreflect(itemType.getMethod("getPersistentDataContainer"));
                Class<?> view = data.type().returnType();
                MethodHandle get = lookup.findVirtual(view, "get",
                        MethodType.methodType(Object.class, NamespacedKey.class, PersistentDataType.class));
                MethodHandle has = lookup.findVirtual(view, "has", MethodType.methodType(boolean.class, NamespacedKey.class));
                return new Access(
                        MethodHandles.collectArguments(get, 0, data).asType(MethodType.methodType(
                                Object.class, ItemStack.class, NamespacedKey.class, PersistentDataType.class)),
                        MethodHandles.collectArguments(has, 0, data).asType(MethodType.methodType(
                                boolean.class, ItemStack.class, NamespacedKey.class)));
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return null;
            }
        }

        private String readString(ItemStack item, NamespacedKey key) {
            try {
                PersistentDataType<?, ?> type = PersistentDataType.STRING;
                return (String) (Object) get.invokeExact(item, key, type);
            } catch (RuntimeException | Error failure) {
                throw failure;
            } catch (Throwable impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        private boolean has(ItemStack item, NamespacedKey key) {
            try {
                return (boolean) has.invokeExact(item, key);
            } catch (RuntimeException | Error failure) {
                throw failure;
            } catch (Throwable impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }
}
