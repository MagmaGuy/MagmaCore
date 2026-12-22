package com.magmaguy.magmacore.util;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
}
