package com.magmaguy.magmacore.nightbreak;

import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The release a server had when tracking began is its baseline, not news. */
class NightbreakChangelogAnnouncementTest {
    @TempDir
    Path data;

    @AfterEach
    void clearManager() throws ReflectiveOperationException {
        field("active").set(null, null);
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field field = NightbreakChangelogManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** Starts the manager on a saved state file, as after a restart, with its command registered. */
    private String announcement(String installed, String state) throws Exception {
        Files.writeString(data.resolve("nightbreak-changelogs.yml"), state);
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getName()).thenReturn("Test");
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile("Test", installed, "test.Main"));
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("NightbreakChangelogAnnouncementTest"));
        var spec = new NightbreakPluginSpec("Test Plugin", "wc", "test.admin", "test.setup", "test.initialize",
                "https://nightbreak.io/plugin/test/", "Reloaded.");
        var constructor = NightbreakChangelogManager.class.getDeclaredConstructor(JavaPlugin.class, NightbreakPluginSpec.class);
        constructor.setAccessible(true);
        var manager = constructor.newInstance(plugin, spec);
        Class<?> command = Arrays.stream(NightbreakChangelogManager.class.getDeclaredClasses())
                .filter(Command.class::isAssignableFrom).findFirst().orElseThrow();
        field("registeredCommand").set(manager, mock(command));
        field("active").set(null, manager);
        Player admin = mock(Player.class);
        when(admin.getUniqueId()).thenReturn(UUID.randomUUID());
        when(admin.isOp()).thenReturn(true);
        return NightbreakChangelogManager.announcement(admin);
    }

    private static String cached(String version) {
        return """
                cache:
                  plugin:
                    targetVersion: '%1$s'
                    complete: true
                    releases:
                    - version: '%1$s'
                      changelog: Notes
                """.formatted(version);
    }

    @Test
    void theFirstTrackedReleaseStaysSilentAfterTheNextRestart() throws Exception {
        assertNull(announcement("1.0.0", "trackingSinceVersion: 1.0.0\n" + cached("1.0.0")));
    }

    @Test
    void aReleaseInstalledAfterTrackingBeganIsAnnounced() throws Exception {
        assertNotNull(announcement("1.1.0", "trackingSinceVersion: 1.0.0\n" + cached("1.1.0")));
    }
}
