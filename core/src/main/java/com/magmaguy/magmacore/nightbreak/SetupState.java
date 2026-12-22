package com.magmaguy.magmacore.nightbreak;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.function.Consumer;

/** Read the shared file at the start of each transaction so a new presenter sees the last choices. */
final class SetupState {
    private final JavaPlugin owner;
    private final Path file;

    SetupState(JavaPlugin owner) {
        this.owner = owner;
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
        } catch (InvalidConfigurationException broken) {
            setAside(broken);
            return new YamlConfiguration();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read Nightbreak setup state from " + file, failure);
        }
    }

    /** Keeps a file with a YAML error beside the new one, so it can be repaired and nothing is saved over it. */
    private void setAside(InvalidConfigurationException broken) {
        Path kept = file.resolveSibling(file.getFileName() + ".broken");
        try {
            Files.move(file, kept, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new IllegalStateException(file + " is not valid YAML and could not be moved aside", failure);
        }
        owner.getLogger().warning(file + " is not valid YAML, so Nightbreak setup starts with its default choices. The old file is now "
                + kept.getFileName() + ". To restore it, fix it and rename it back. " + broken.getMessage());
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
