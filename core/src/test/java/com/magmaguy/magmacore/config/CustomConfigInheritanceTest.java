package com.magmaguy.magmacore.config;

import com.magmaguy.magmacore.MagmaCore;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class CustomConfigInheritanceTest {
    /** Like EliteMobs' NPC fields, whose setEnabled is an owner's choice and saves the file. */
    public static class SavingFields extends CustomConfigFields {
        public SavingFields(String filename, boolean isEnabled) {
            super(filename, isEnabled);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            getWritableFileConfiguration().set("isEnabled", enabled);
            ConfigurationEngine.fileSaverCustomValues(getWritableFileConfiguration(), file);
        }

        @Override
        public void processConfigFields() {
            isEnabled = fileConfiguration.getBoolean("isEnabled", true);
        }
    }

    private static CustomConfigFields load(Path data, String filename) {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getName()).thenReturn("Test");
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        MagmaCore core = mock(MagmaCore.class);
        when(core.getRequestingPlugin()).thenReturn(plugin);
        try (var bukkit = mockStatic(Bukkit.class); var magmaCore = mockStatic(MagmaCore.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(java.util.logging.Logger.getLogger("CustomConfigInheritanceTest"));
            magmaCore.when(MagmaCore::getInstance).thenReturn(core);
            return new CustomConfig("npcs", "com.magmaguy.magmacore.config.nopremades", SavingFields.class,
                    CustomConfigInheritancePolicy.excludingRoots(Set.of())).getCustomConfigFieldsHashMap().get(filename);
        }
    }

    @Test
    void aMissingBaseFileDisablesTheConfigurationOnlyUntilTheBaseIsBack(@TempDir Path data) throws IOException {
        Path folder = Files.createDirectories(data.resolve("npcs"));
        String contents = "extends: base.yml\nisEnabled: true\n";
        Path npc = Files.writeString(folder.resolve("guide.yml"), contents);

        CustomConfigFields broken = load(data, "guide.yml");
        assertFalse(broken.isEnabled(), "it cannot run without its base");
        assertEquals(contents, Files.readString(npc), "but the owner's file is not switched off");

        Files.writeString(folder.resolve("base.yml"), "isEnabled: true\n");
        assertTrue(load(data, "guide.yml").isEnabled());
    }
}
