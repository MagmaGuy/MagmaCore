package com.magmaguy.magmacore.util;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Reads an item's persistent data without its ItemMeta where the server allows it. hasItemMeta and getItemMeta each
 * decode and copy the whole item, lore included, which is too much for a check made every tick or on every slot.
 * Paper's items read their data in place; Spigot has no such method, so there these fall back to the meta.
 */
public final class ItemDataReader {
    private static final Access IN_PLACE = Access.find(ItemStack.class);

    private ItemDataReader() { }

    /**
     * The text stored under this key, or null when the item is null, air, has no meta or lacks the key. Like the meta's
     * own data, throws IllegalArgumentException when the key holds another type.
     */
    public static String readString(ItemStack item, NamespacedKey key) {
        return readString(IN_PLACE, item, key);
    }

    /**
     * False when the item cannot carry this key, so its meta need not be read. True means it may: exact on Paper,
     * whether the item has meta at all on Spigot, so a caller still checks the meta it then reads.
     */
    public static boolean mayCarry(ItemStack item, NamespacedKey key) {
        return mayCarry(IN_PLACE, item, key);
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
