package com.magmaguy.magmacore.nightbreak;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.function.Consumer;

/** Read the shared file at the start of each transaction so a new presenter sees the last choices. */
final class SetupState {
    private final Path file;

    SetupState(JavaPlugin owner) {
        file = owner.getDataFolder().toPath().getParent().resolve("MagmaCore/setup.yml");
    }

    static boolean snoozed(YamlConfiguration state, UUID admin, long now) {
        // Old server-wide snoozes have no owner. Honor their original expiry without extending it.
        return state.getLong("later") > now || state.getLong("setupLater." + admin) > now;
    }

    void snooze(UUID admin, long until) {
        update(state -> state.set("setupLater." + admin, until));
    }

    static void clearSnoozes(YamlConfiguration state) {
        state.set("later", null);
        state.set("setupLater", null);
    }

    YamlConfiguration read() {
        var state = new YamlConfiguration();
        if (Files.notExists(file)) return state;
        try {
            state.load(file.toFile());
            return state;
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot read Nightbreak setup state", failure);
        }
    }

    void update(Consumer<YamlConfiguration> edit) {
        var state = read();
        edit.accept(state);
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(), "setup-", ".tmp");
            try {
                Files.writeString(temp, state.saveToString());
                try {
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot save Nightbreak setup state", failure);
        }
    }
}
