package com.magmaguy.easyminecraftgoals.packetshared.packets;

import com.magmaguy.magmacore.util.ItemDataReader;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/**
 * Looks up one key of an item's Bukkit data in the server item itself. The API only offers the data inside ItemMeta,
 * which copies the whole item, and from 1.21.9 every public method of {@link CustomData} copies the data as well. So
 * CraftItemStack's server item and CustomData's tag are read from their fields. Spigot obfuscates the second name
 * before 26.1, so both are found by type, which must match exactly one field. Nothing here writes to either, and the
 * tag never leaves this class.
 */
public final class NativeItemData implements ItemDataReader.NativeItems {
    /** Where CraftBukkit keeps every item's persistent data. */
    private static final String BUKKIT_DATA = "PublicBukkitValues";
    private static final Class<?> CRAFT_ITEM;
    private static final MethodHandle SERVER_ITEM;
    private static final MethodHandle TAG;
    private static final MethodHandle CRAFT_COPY;

    // Throws where a field is missing or ambiguous: MagmaCore's build initializes this on every 26.x server and fails,
    // and a running server keeps reading the meta.
    static {
        try {
            CRAFT_ITEM = craftItem();
            SERVER_ITEM = only(CRAFT_ITEM, net.minecraft.world.item.ItemStack.class)
                    .asType(MethodType.methodType(net.minecraft.world.item.ItemStack.class, ItemStack.class));
            TAG = only(CustomData.class, CompoundTag.class);
            CRAFT_COPY = MethodHandles.publicLookup().unreflect(CRAFT_ITEM.getMethod("asCraftCopy", ItemStack.class));
        } catch (ReflectiveOperationException missing) {
            throw new ExceptionInInitializerError(missing);
        }
    }

    /** Spigot before 26.1 names CraftBukkit's package after its internals, as this adapter's own package is. */
    private static Class<?> craftItem() throws ClassNotFoundException {
        ClassLoader loader = NativeItemData.class.getClassLoader();
        try {
            return Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack", false, loader);
        } catch (ClassNotFoundException versioned) {
            String internals = "packetshared".replace("_spigot", "");
            return Class.forName("org.bukkit.craftbukkit." + internals + ".inventory.CraftItemStack", false, loader);
        }
    }

    private static MethodHandle only(Class<?> owner, Class<?> type) throws IllegalAccessException {
        Field[] fields = Arrays.stream(owner.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()) && field.getType() == type)
                .toArray(Field[]::new);
        if (fields.length != 1)
            throw new IllegalStateException(fields.length + " fields of " + owner.getName() + " are a " + type.getName());
        fields[0].setAccessible(true);
        return MethodHandles.lookup().unreflectGetter(fields[0]);
    }

    @Override
    public boolean reads(ItemStack item) {
        return CRAFT_ITEM.isInstance(item);
    }

    @Override
    public boolean has(ItemStack item, NamespacedKey key) {
        return find(item, key) != null;
    }

    @Override
    public String readString(ItemStack item, NamespacedKey key) {
        Tag value = find(item, key);
        return value == null ? null : NbtOps.INSTANCE.getStringValue(value).getOrThrow();
    }

    @Override
    public ItemStack probe() {
        try {
            return (ItemStack) CRAFT_COPY.invoke(new ItemStack(Material.STONE));
        } catch (Throwable failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Tag find(ItemStack item, NamespacedKey key) {
        try {
            var serverItem = (net.minecraft.world.item.ItemStack) SERVER_ITEM.invokeExact(item);
            CustomData data = serverItem == null ? null : serverItem.get(DataComponents.CUSTOM_DATA);
            if (data == null) return null;
            CompoundTag tag = (CompoundTag) TAG.invokeExact(data);
            // CraftBukkit ignores this entry too when it is not a compound.
            return tag.get(BUKKIT_DATA) instanceof CompoundTag values ? values.get(key.toString()) : null;
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
