package com.magmaguy.magmacore.util;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemDataReaderTest {
    private static final NamespacedKey KEY = new NamespacedKey("magmacore", "test");

    /** An item with Paper's method, which the Spigot API these tests compile against does not have. */
    public abstract static class PaperStyleItem extends ItemStack {
        public abstract PersistentDataContainer getPersistentDataContainer();
    }

    private static final ItemDataReader.Access PAPER = ItemDataReader.Access.find(PaperStyleItem.class);

    /** A mocked type: asking a real Material whether it is air needs a server's registries. */
    private static Material type(boolean air) {
        Material type = mock(Material.class);
        when(type.isAir()).thenReturn(air);
        return type;
    }

    private static PersistentDataContainer data(String text) {
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(data.has(KEY)).thenReturn(text != null);
        when(data.get(KEY, PersistentDataType.STRING)).thenReturn(text);
        return data;
    }

    private static PersistentDataContainer wrongType() {
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(data.has(KEY)).thenReturn(true);
        when(data.get(any(), any())).thenThrow(new IllegalArgumentException("not a string"));
        return data;
    }

    private static PaperStyleItem paperItem(PersistentDataContainer data) {
        PaperStyleItem item = mock(PaperStyleItem.class);
        Material itemType = type(false);
        when(item.getType()).thenReturn(itemType);
        when(item.getPersistentDataContainer()).thenReturn(data);
        return item;
    }

    private static ItemStack spigotItem(PersistentDataContainer data) {
        ItemStack item = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        Material itemType = type(false);
        when(item.getType()).thenReturn(itemType);
        when(meta.getPersistentDataContainer()).thenReturn(data);
        when(item.hasItemMeta()).thenReturn(data != null);
        when(item.getItemMeta()).thenReturn(data == null ? null : meta);
        return item;
    }

    @Test
    void theReadInPlaceNeverBuildsMeta() {
        assertNotNull(PAPER);
        PaperStyleItem item = paperItem(data("wand"));
        assertEquals("wand", ItemDataReader.readString(PAPER, item, KEY));
        assertTrue(ItemDataReader.mayCarry(PAPER, item, KEY));
        PaperStyleItem without = paperItem(data(null));
        assertNull(ItemDataReader.readString(PAPER, without, KEY));
        assertFalse(ItemDataReader.mayCarry(PAPER, without, KEY));
        verify(item, never()).hasItemMeta();
        verify(item, never()).getItemMeta();
        verify(without, never()).hasItemMeta();
    }

    @Test
    void aServerWithoutTheMethodReadsTheMeta() {
        assertNull(ItemDataReader.Access.find(ItemStack.class));
        assertEquals("wand", ItemDataReader.readString(spigotItem(data("wand")), KEY));
        assertTrue(ItemDataReader.mayCarry(spigotItem(data("wand")), KEY));
        assertNull(ItemDataReader.readString(spigotItem(data(null)), KEY));
        // Without the read in place only the meta can rule the key out, so an item with meta may carry it.
        assertTrue(ItemDataReader.mayCarry(spigotItem(data(null)), KEY));
    }

    @Test
    void anItemWithoutMetaHasNothing() {
        ItemStack plain = spigotItem(null);
        assertNull(ItemDataReader.readString(plain, KEY));
        assertFalse(ItemDataReader.mayCarry(plain, KEY));
        verify(plain, never()).getItemMeta();
        ItemStack metaRefused = mock(ItemStack.class);
        Material metaRefusedType = type(false);
        when(metaRefused.getType()).thenReturn(metaRefusedType);
        when(metaRefused.hasItemMeta()).thenReturn(true);
        assertNull(ItemDataReader.readString(metaRefused, KEY));
    }

    @Test
    void noItemHasNothing() {
        assertNull(ItemDataReader.readString(null, KEY));
        assertFalse(ItemDataReader.mayCarry(null, KEY));
        assertNull(ItemDataReader.readString(PAPER, null, KEY));
        assertFalse(ItemDataReader.mayCarry(PAPER, null, KEY));
        PaperStyleItem air = mock(PaperStyleItem.class);
        Material airType = type(true);
        when(air.getType()).thenReturn(airType);
        assertNull(ItemDataReader.readString(PAPER, air, KEY));
        assertFalse(ItemDataReader.mayCarry(PAPER, air, KEY));
        assertNull(ItemDataReader.readString(air, KEY));
        verify(air, never()).getPersistentDataContainer();
    }

    @Test
    void aKeyOfAnotherTypeThrowsOnBothPaths() {
        assertThrows(IllegalArgumentException.class, () -> ItemDataReader.readString(PAPER, paperItem(wrongType()), KEY));
        assertThrows(IllegalArgumentException.class, () -> ItemDataReader.readString(spigotItem(wrongType()), KEY));
    }

    // ---- Reads through a server adapter, for servers whose items have no read in place ----

    @AfterEach
    void forgetTheAdapter() throws ReflectiveOperationException {
        installed().set(null, null);
    }

    private static java.lang.reflect.Field installed() throws ReflectiveOperationException {
        java.lang.reflect.Field field = ItemDataReader.class.getDeclaredField("nativeItems");
        field.setAccessible(true);
        return field;
    }

    private static ItemDataReader.NativeItems adapter(boolean reads, boolean has, String text) {
        ItemDataReader.NativeItems items = mock(ItemDataReader.NativeItems.class);
        when(items.reads(any())).thenReturn(reads);
        when(items.has(any(), any())).thenReturn(has);
        when(items.readString(any(), any())).thenReturn(text);
        return items;
    }

    @Test
    void theAdapterAnswersWithoutTheMeta() {
        ItemStack item = spigotItem(data("from the meta"));
        assertEquals("wand", ItemDataReader.readStringNatively(adapter(true, true, "wand"), item, KEY));
        assertTrue(ItemDataReader.mayCarryNatively(adapter(true, true, "wand"), item, KEY));
        // An item with other data only: the meta path had to say it may carry the key.
        assertNull(ItemDataReader.readStringNatively(adapter(true, false, null), item, KEY));
        assertFalse(ItemDataReader.mayCarryNatively(adapter(true, false, null), item, KEY));
        verify(item, never()).hasItemMeta();
        verify(item, never()).getItemMeta();
    }

    @Test
    void nullAndAirNeverReachTheAdapter() {
        ItemDataReader.NativeItems items = adapter(true, true, "wand");
        assertNull(ItemDataReader.readStringNatively(items, null, KEY));
        assertFalse(ItemDataReader.mayCarryNatively(items, null, KEY));

        // The same stack before and after setAmount(0) or a type change turned it into air.
        ItemStack item = mock(ItemStack.class);
        Material sword = type(false), air = type(true);
        when(item.getType()).thenReturn(sword);
        assertEquals("wand", ItemDataReader.readStringNatively(items, item, KEY));
        assertTrue(ItemDataReader.mayCarryNatively(items, item, KEY));
        when(item.getType()).thenReturn(air);
        assertNull(ItemDataReader.readStringNatively(items, item, KEY));
        assertFalse(ItemDataReader.mayCarryNatively(items, item, KEY));
        verify(items, times(1)).readString(any(), any());
        verify(items, times(1)).has(any(), any());
    }

    @Test
    void anyFailureOfTheAdapterFallsBackToTheMeta() {
        for (Throwable failure : List.of(new IllegalStateException("moved"), new NoSuchFieldError("handle"))) {
            ItemDataReader.NativeItems cannotTell = adapter(true, false, null);
            when(cannotTell.reads(any())).thenThrow(failure);
            ItemDataReader.NativeItems cannotRead = adapter(true, false, null);
            when(cannotRead.has(any(), any())).thenThrow(failure);
            when(cannotRead.readString(any(), any())).thenThrow(failure);
            for (ItemDataReader.NativeItems items : List.of(cannotTell, cannotRead)) {
                assertEquals("wand", ItemDataReader.readStringNatively(items, spigotItem(data("wand")), KEY));
                assertTrue(ItemDataReader.mayCarryNatively(items, spigotItem(data("wand")), KEY), "never absent");
                assertFalse(ItemDataReader.mayCarryNatively(items, spigotItem(null), KEY));
            }
        }
    }

    @Test
    void anItemTheAdapterCannotReadUsesTheMeta() {
        ItemDataReader.NativeItems foreign = adapter(false, false, null);
        assertEquals("wand", ItemDataReader.readStringNatively(foreign, spigotItem(data("wand")), KEY));
        assertTrue(ItemDataReader.mayCarryNatively(foreign, spigotItem(data("wand")), KEY));
        verify(foreign, never()).readString(any(), any());
        assertEquals("wand", ItemDataReader.readStringNatively(null, spigotItem(data("wand")), KEY));
    }

    @Test
    void aKeyOfAnotherTypeStillThrowsTheMetasException() {
        ItemDataReader.NativeItems items = adapter(true, true, null);
        when(items.readString(any(), any())).thenThrow(new IllegalStateException("Not a string"));
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> ItemDataReader.readStringNatively(items, spigotItem(wrongType()), KEY));
        assertEquals("not a string", thrown.getMessage());
        assertTrue(ItemDataReader.mayCarryNatively(items, spigotItem(wrongType()), KEY));
    }

    /**
     * The one difference from reading the meta: an item whose meta the server cannot decode no longer throws here,
     * because its meta is not read. Paper's read in place has the same effect.
     */
    @Test
    void anItemWhoseMetaCannotBeDecodedIsStillAnswered() {
        ItemStack broken = mock(ItemStack.class);
        Material sword = type(false);
        when(broken.getType()).thenReturn(sword);
        when(broken.hasItemMeta()).thenThrow(new IllegalStateException("undecodable"));
        when(broken.getItemMeta()).thenThrow(new IllegalStateException("undecodable"));
        assertThrows(IllegalStateException.class, () -> ItemDataReader.mayCarryNatively(null, broken, KEY));
        assertFalse(ItemDataReader.mayCarryNatively(adapter(true, false, null), broken, KEY));
        assertNull(ItemDataReader.readStringNatively(adapter(true, false, null), broken, KEY));
        assertEquals("wand", ItemDataReader.readStringNatively(adapter(true, true, "wand"), broken, KEY));
    }

    /** A server item whose data the meta copies out and back, as CraftBukkit's do, and an adapter that reads it. */
    private static class FakeServerItems implements ItemDataReader.NativeItems {
        final Map<NamespacedKey, Object> stored = new HashMap<>();

        @Override public boolean reads(ItemStack item) { return true; }

        @Override public boolean has(ItemStack item, NamespacedKey key) { return stored.containsKey(key); }

        @Override public String readString(ItemStack item, NamespacedKey key) { return (String) stored.get(key); }

        @Override public ItemStack probe() {
            ItemStack item = mock(ItemStack.class);
            when(item.getItemMeta()).thenAnswer(call -> {
                Map<NamespacedKey, Object> copy = new HashMap<>(stored);
                PersistentDataContainer data = mock(PersistentDataContainer.class);
                doAnswer(set -> copy.put(set.getArgument(0), set.getArgument(2))).when(data).set(any(), any(), any());
                doAnswer(remove -> copy.remove((NamespacedKey) remove.getArgument(0))).when(data).remove(any());
                ItemMeta meta = mock(ItemMeta.class);
                when(meta.getPersistentDataContainer()).thenReturn(data);
                when(item.setItemMeta(meta)).thenAnswer(set -> {
                    stored.clear();
                    stored.putAll(copy);
                    return true;
                });
                return meta;
            });
            return item;
        }
    }

    /** Installs the adapter and returns what was logged. */
    private static List<LogRecord> install(Supplier<ItemDataReader.NativeItems> adapter) {
        List<LogRecord> lines = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord line) { lines.add(line); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        ItemDataReader.install(adapter, logger);
        return lines;
    }

    @Test
    void anAdapterThatAgreesWithTheMetaIsInstalledOnce() throws ReflectiveOperationException {
        FakeServerItems first = new FakeServerItems();
        assertTrue(install(() -> first).isEmpty());
        assertEquals(first, installed().get(null));
        // A plugin reload initializes its adapter again.
        assertTrue(install(() -> { throw new IllegalStateException("must not be asked again"); }).isEmpty());
        assertEquals(first, installed().get(null));

        first.stored.put(KEY, "wand");
        ItemStack item = mock(ItemStack.class);
        Material sword = type(false);
        when(item.getType()).thenReturn(sword);
        assertEquals("wand", ItemDataReader.readString(item, KEY));
        assertTrue(ItemDataReader.mayCarry(item, KEY));
        verify(item, never()).getItemMeta();
    }

    @Test
    void anAdapterThatFailsOrDisagreesIsNotInstalled() throws ReflectiveOperationException {
        List<Supplier<ItemDataReader.NativeItems>> unusable = List.of(
                () -> { throw new ExceptionInInitializerError("2 fields are a CompoundTag"); },
                () -> { throw new IllegalStateException("no such class"); },
                // Finds nothing, as a read of the wrong field would.
                () -> new FakeServerItems() {
                    @Override public boolean has(ItemStack item, NamespacedKey key) { return false; }
                    @Override public String readString(ItemStack item, NamespacedKey key) { return null; }
                },
                // Remembers its first answer for a key.
                () -> new FakeServerItems() {
                    private final Map<NamespacedKey, String> remembered = new HashMap<>();
                    @Override public String readString(ItemStack item, NamespacedKey key) {
                        String text = super.readString(item, key);
                        return text == null ? null : remembered.computeIfAbsent(key, ignored -> text);
                    }
                },
                // Reports a key of another type as missing text instead of throwing.
                () -> new FakeServerItems() {
                    @Override public String readString(ItemStack item, NamespacedKey key) {
                        return stored.get(key) instanceof String text ? text : null;
                    }
                },
                () -> new FakeServerItems() {
                    @Override public boolean reads(ItemStack item) { return false; }
                });
        for (Supplier<ItemDataReader.NativeItems> adapter : unusable) {
            assertEquals(1, install(adapter).size(), "one line");
            assertNull(installed().get(null));
            assertEquals("wand", ItemDataReader.readString(spigotItem(data("wand")), KEY));
        }
        assertTrue(install(() -> null).isEmpty(), "an adapter without such a read is ordinary");
        assertNull(installed().get(null));
    }
}
