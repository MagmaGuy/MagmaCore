package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mockStatic;

/** Packs move between a live folder and a disabled one, and an administrator may have edited either copy. */
class NightbreakFileUtilsTest {
    @TempDir
    Path data;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void startServer() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(java.util.logging.Logger.getLogger(getClass().getName()));
    }

    @AfterEach
    void stopServer() {
        bukkit.close();
    }

    private Path write(String path, String content) throws IOException {
        Path file = data.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    /** The content of every file kept aside, whatever folder it was put in. */
    private List<String> kept() throws IOException {
        Path root = data.resolve("replaced_content");
        if (!Files.exists(root)) return List.of();
        try (var files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).sorted().map(file -> {
                try {
                    return file.getFileName() + "=" + Files.readString(file);
                } catch (IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            }).toList();
        }
    }

    @Test
    void anEditedFileIsKeptWhenAPackMovesOverIt() throws IOException {
        Path disabled = write("scripts_disabled/pack_lamp.lua", "old");
        Path live = write("scripts/pack_lamp.lua", "edited");

        NightbreakFileUtils.moveEntriesFlat(List.of(disabled.toFile()), data.resolve("scripts").toFile());

        assertEquals("old", Files.readString(live));
        assertFalse(Files.exists(disabled));
        assertEquals(List.of("pack_lamp.lua=edited"), kept());
    }

    @Test
    void anIdenticalOrMissingTargetLeavesNoCopy() throws IOException {
        Path same = write("scripts_disabled/pack_lamp.lua", "same");
        Path other = write("scripts_disabled/pack_chair.lua", "chair");
        write("scripts/pack_lamp.lua", "same");

        NightbreakFileUtils.moveEntriesFlat(List.of(same.toFile(), other.toFile()), data.resolve("scripts").toFile());

        assertEquals("chair", Files.readString(data.resolve("scripts/pack_chair.lua")));
        assertEquals(List.of(), kept());
    }

    /** A pack updated while it was disabled leaves its folder on both sides. */
    @Test
    void aPackFolderReplacesAnOlderOneAndKeepsIt() throws IOException {
        write("models/pack/lamp.yml", "new");
        write("models_disabled/pack/lamp.yml", "edited");

        NightbreakFileUtils.moveEntriesFlat(List.of(data.resolve("models/pack").toFile()), data.resolve("models_disabled").toFile());

        assertEquals("new", Files.readString(data.resolve("models_disabled/pack/lamp.yml")));
        assertFalse(Files.exists(data.resolve("models/pack")));
        assertEquals(List.of("lamp.yml=edited"), kept());
    }

    @Test
    void filesMovedWithTheirFoldersKeepWhatTheyReplaceToo() throws IOException {
        Path live = write("models/chests/pack_chest.yml", "edited");
        Path disabled = write("models_disabled/chests/pack_chest.yml", "old");

        NightbreakFileUtils.moveEntriesPreservingRelativePaths(List.of(disabled.toFile()),
                data.resolve("models_disabled").toFile(), data.resolve("models").toFile());

        assertEquals("old", Files.readString(live));
        assertEquals(List.of("pack_chest.yml=edited"), kept());
    }
}
