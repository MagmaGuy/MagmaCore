package com.magmaguy.magmacore.nightbreak;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SetupStateTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    private static SetupState presenter(Path root, String pluginName) {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(root.resolve(pluginName).toFile());
        return new SetupState(plugin);
    }

    @Test void snoozesFollowTheAdminAcrossPresentersAndExpireIndependently(@TempDir Path root) {
        var em = presenter(root, "EliteMobs");
        var bs = presenter(root, "BetterStructures");
        em.snooze(first, 200);
        assertTrue(SetupState.snoozed(bs.read(), first, 100));
        assertFalse(SetupState.snoozed(bs.read(), second, 100));
        bs.snooze(second, 300);
        assertFalse(SetupState.snoozed(em.read(), first, 200));
        assertTrue(SetupState.snoozed(em.read(), second, 200));
        assertFalse(SetupState.snoozed(bs.read(), second, 300));
    }

    @Test void personalPauseDoesNotExtendALegacyPauseAndSavingResetsBoth(@TempDir Path root) {
        var store = presenter(root, "EliteMobs");
        store.update(state -> {
            state.set("later", 200L);
            state.set("language", "english");
            state.set("muteChangelogs." + first, true);
        });
        store.snooze(first, 300);
        assertTrue(SetupState.snoozed(store.read(), second, 199));
        assertFalse(SetupState.snoozed(store.read(), second, 200));
        assertTrue(SetupState.snoozed(store.read(), first, 200));
        store.update(SetupState::clearSnoozes);
        var saved = store.read();
        assertFalse(SetupState.snoozed(saved, first, 100));
        assertFalse(SetupState.snoozed(saved, second, 100));
        assertEquals("english", saved.getString("language"));
        assertTrue(saved.getBoolean("muteChangelogs." + first));
    }
}
