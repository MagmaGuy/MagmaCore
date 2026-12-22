package com.magmaguy.magmacore.enchantments;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** An item keeps the enchantments that work when one it also carries is disabled, removed or missing its provider. */
class EnchantmentInputsCaptureTest {
    private static final EnchantmentProviders.Provider PROVIDER = provider(EnchantmentProviderEndpoint.VERSION);

    private static EnchantmentProviders.Provider provider(int protocol) {
        return new EnchantmentProviders.Provider("test", "Test", UUID.randomUUID(), 1, protocol,
                Set.of(EnchantmentActions.CAPABILITY));
    }

    private static EnchantmentItems.Resolved resolved(String id, EnchantmentProviders.Provider provider) {
        return new EnchantmentItems.Resolved(new EnchantmentDefinition(id, "Name", "", 3, false, Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), EnchantmentDefinition.Stacking.SOURCE_ITEM, "script.lua", Map.of(), null),
                provider);
    }

    private static List<?> capturedIds(Map<String, Integer> levels) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        Player actor = mock(Player.class);
        when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
        when(actor.getWorld()).thenReturn(world);
        ItemStack item = mock(ItemStack.class);
        // A mocked type: asking a real Material whether it is air needs a server's registries.
        Material sword = mock(Material.class);
        when(item.getType()).thenReturn(sword);
        when(item.hasItemMeta()).thenReturn(true);
        when(item.getItemMeta()).thenReturn(mock(ItemMeta.class));
        when(item.clone()).thenReturn(item);
        try (var providers = mockStatic(EnchantmentProviders.class);
             var data = mockStatic(EnchantmentItemData.class);
             var items = mockStatic(EnchantmentItems.class);
             var definitions = mockStatic(EnchantmentDefinitions.class);
             var actions = mockStatic(EnchantmentActions.class)) {
            data.when(() -> EnchantmentItemData.read(any())).thenReturn(levels);
            items.when(() -> EnchantmentItems.classify(any())).thenReturn(new EnchantmentItemProfile(
                    EnchantmentDefinition.ItemType.SWORD, Set.of(EnchantmentDefinition.Slot.MAINHAND), Set.of()));
            definitions.when(() -> EnchantmentDefinitions.resolve("test:working")).thenReturn(resolved("test:working", PROVIDER));
            definitions.when(() -> EnchantmentDefinitions.resolve("test:incompatible"))
                    .thenReturn(resolved("test:incompatible", provider(EnchantmentProviderEndpoint.VERSION + 1)));
            actions.when(() -> EnchantmentActions.captureEquipment(any())).thenReturn(Map.of());
            actions.when(() -> EnchantmentActions.captureProviderFacts(any(), any())).thenReturn(Map.of());
            var captured = EnchantmentInputs.capture(actor, item, EnchantmentDefinition.Slot.MAINHAND, 0, null, "",
                    UUID.randomUUID());
            return captured.isEmpty() ? List.of()
                    : ((List<?>) captured.get("effects")).stream().map(effect -> ((Map<?, ?>) effect).get("id")).toList();
        }
    }

    @Test
    void aDisabledEnchantmentDoesNotSilenceTheOthers() {
        assertEquals(List.of("test:working"), capturedIds(Map.of("test:disabled", 1, "test:working", 2)));
    }

    @Test
    void anEnchantmentFromAnIncompatibleProviderDoesNotSilenceTheOthers() {
        assertEquals(List.of("test:working"), capturedIds(Map.of("test:incompatible", 1, "test:working", 2)));
    }

    @Test
    void anItemWithOnlyDisabledEnchantmentsHasNoEffects() {
        assertEquals(List.of(), capturedIds(Map.of("test:disabled", 1)));
    }
}
