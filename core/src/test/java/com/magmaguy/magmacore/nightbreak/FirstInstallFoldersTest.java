package com.magmaguy.magmacore.nightbreak;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** What keeps the setup from installing a plugin has to be something the owner can find and fix. */
class FirstInstallFoldersTest {
    @TempDir
    Path plugins;
    private FirstInstall.Folders folders;

    @BeforeEach
    void folders() {
        folders = new FirstInstall.Folders(plugins.toFile(), new File(plugins.toFile(), "update"));
    }

    private void jar(Path file, String name) throws IOException {
        try (var jar = new JarOutputStream(Files.newOutputStream(file))) {
            jar.putNextEntry(new JarEntry("plugin.yml"));
            jar.write(("name: " + name + "\n").getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
    }

    @Test
    void readableJarsBlockNothing() throws IOException {
        jar(plugins.resolve("other.jar"), "Other");
        assertEquals(Set.of("elitemobs"), folders.missing(Set.of("elitemobs")));
        assertNull(folders.unreadable());
    }

    @Test
    void anUnreadableJarIsNamed() throws IOException {
        jar(plugins.resolve("other.jar"), "Other");
        Files.writeString(plugins.resolve("cut-off-download.jar"), "not a zip");
        assertEquals(Set.of(), folders.missing(Set.of("elitemobs")));
        assertEquals("cut-off-download.jar", folders.unreadable());
    }

    @Test
    void theUpdateFolderIsCheckedToo() throws IOException {
        Files.writeString(Files.createDirectories(plugins.resolve("update")).resolve("half.jar"), "not a zip");
        assertEquals("half.jar", folders.unreadable());
    }
}
