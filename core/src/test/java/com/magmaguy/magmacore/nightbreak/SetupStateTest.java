package com.magmaguy.magmacore.nightbreak;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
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
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("SetupStateTest"));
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

    @Test void aBrokenFileIsSetAsideInsteadOfFailingEveryReader(@TempDir Path root) throws java.io.IOException {
        var folder = Files.createDirectories(root.resolve("MagmaCore"));
        String broken = "language: english\nmuteChangelogs: [unclosed\n";
        Files.writeString(folder.resolve("setup.yml"), broken);
        var store = presenter(root, "EliteMobs");

        assertTrue(store.read().getKeys(false).isEmpty());
        assertEquals(broken, Files.readString(folder.resolve("setup.yml.broken")), "the admins' choices can still be repaired");
        store.snooze(first, 200);
        assertTrue(SetupState.snoozed(presenter(root, "BetterStructures").read(), first, 100));
        assertEquals(broken, Files.readString(folder.resolve("setup.yml.broken")));
    }

    @Test void anUnreadableFileIsNamedAndNeverReplaced(@TempDir Path root) throws java.io.IOException {
        // A directory in its place fails to open, as a locked file would.
        Files.createDirectories(root.resolve("MagmaCore/setup.yml"));
        var store = presenter(root, "EliteMobs");
        var failure = assertThrows(IllegalStateException.class, () -> store.snooze(first, 200));
        assertTrue(failure.getMessage().contains("setup.yml"), failure.getMessage());
        assertTrue(Files.isDirectory(root.resolve("MagmaCore/setup.yml")));
    }
}
