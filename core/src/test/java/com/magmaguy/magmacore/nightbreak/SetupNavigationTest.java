package com.magmaguy.magmacore.nightbreak;

import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SetupNavigationTest {
    private final Player player = mock(Player.class);
    private final Plugin owner = mock(Plugin.class);

    SetupNavigationTest() {
        List<MetadataValue> markers = new ArrayList<>();
        when(owner.isEnabled()).thenReturn(true);
        when(player.getMetadata(anyString())).thenReturn(markers);
        doAnswer(call -> {
            markers.add(call.getArgument(1));
            return null;
        }).when(player).setMetadata(anyString(), any());
        doAnswer(call -> {
            markers.removeIf(value -> value.getOwningPlugin() == owner);
            return null;
        }).when(player).removeMetadata(anyString(), same(owner));
    }

    @Test void onlyTheExplicitBackButtonRestoresTheCaller() {
        var back = mock(Runnable.class);
        var beforeLink = mock(Runnable.class);
        var route = SetupNavigation.child(null, "packs", true, back, beforeLink);
        SetupNavigation.open(owner, player, route, () -> {
            var received = SetupNavigation.current(player);
            assertEquals("packs", received.label());
            assertTrue(received.inventory());
            received.back().run();
        });
        verify(back).run();
        verifyNoInteractions(beforeLink);
        assertNull(SetupNavigation.current(player));
    }

    @Test void failedCommandsAndDisabledOwnersCannotRedirectAnotherCommand() {
        var route = SetupNavigation.child(null, "guide", false, () -> fail("Unexpected return"));
        assertThrows(IllegalStateException.class, () -> SetupNavigation.open(owner, player, route, () -> {
            assertNotNull(SetupNavigation.current(player));
            when(owner.isEnabled()).thenReturn(false);
            assertNull(SetupNavigation.current(player));
            throw new IllegalStateException("Plugin stopped while opening its menu");
        }));
        when(owner.isEnabled()).thenReturn(true);
        assertNull(SetupNavigation.current(player));
    }
}
