package com.magmaguy.magmacore.dlc;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** Loose Blockbench models dropped into FreeMinecraftModels' imports folder. */
class ConfigurationImporterBbmodelTest {
    private static final String MODEL = """
            {"meta":{"format_version":"4.10"},"resolution":{"width":16,"height":16},"elements":[],"outliner":[],
             "textures":[{"source":"data:image/png;base64,","id":"0","name":"texture.png"}],"animations":[]}
            """;

    @TempDir
    Path temporaryDirectory;
    private Path fmm;
    private Path imports;

    @BeforeEach
    void createImports() throws IOException {
        fmm = temporaryDirectory.resolve("plugins/FreeMinecraftModels");
        imports = Files.createDirectories(fmm.resolve("imports"));
    }

    private void runImporter() {
        JavaPlugin owner = mock(JavaPlugin.class);
        when(owner.getName()).thenReturn("FreeMinecraftModels");
        when(owner.getDataFolder()).thenReturn(fmm.toFile());
        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getPlugins()).thenReturn(new Plugin[]{owner});
        ServicesManager servicesManager = mock(ServicesManager.class);
        when(servicesManager.getRegistrations(Runnable.class)).thenReturn(List.of());
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            bukkit.when(Bukkit::getServicesManager).thenReturn(servicesManager);
            bukkit.when(Bukkit::getLogger).thenReturn(java.util.logging.Logger.getLogger(getClass().getName()));
            new ConfigurationImporter(owner);
        }
    }

    @Test
    void aDamagedModelIsKeptAndDoesNotStopTheImport() throws IOException {
        Path cutOff = Files.writeString(imports.resolve("a_cut_off.bbmodel"), MODEL.substring(0, 60));
        Path empty = Files.writeString(imports.resolve("b_empty.bbmodel"), "");
        Path noTextures = Files.writeString(imports.resolve("c_no_textures.bbmodel"), "{\"outliner\":[]}");
        Files.writeString(imports.resolve("d_good.bbmodel"), MODEL);

        assertDoesNotThrow(this::runImporter);

        for (Path damaged : List.of(cutOff, empty, noTextures))
            assertTrue(Files.isRegularFile(damaged), damaged + " stays where the owner can find it");
        assertEquals(List.of("d_good.fmmodel"), names(fmm.resolve("models")));
    }

    @Test
    void aModelWithoutTexturesIsImported() throws IOException {
        Files.writeString(imports.resolve("untextured.bbmodel"),
                "{\"meta\":{\"format_version\":\"4.10\"},\"elements\":[],\"outliner\":[]}");

        runImporter();

        assertEquals(List.of("untextured.fmmodel"), names(fmm.resolve("models")));
    }

    @Test
    void anImportedModelLeavesTheImportsFolderButItsSourceIsKept() throws IOException {
        Path model = Files.writeString(imports.resolve("chair.bbmodel"), MODEL);

        runImporter();

        assertTrue(Files.isRegularFile(fmm.resolve("models/chair.fmmodel")));
        assertFalse(Files.exists(model), "a model left here counts as a pending import and blocks menu downloads");
        assertEquals(MODEL, Files.readString(imports.resolve("imported/chair.bbmodel")));

        Files.delete(fmm.resolve("models/chair.fmmodel"));
        runImporter();
        assertFalse(Files.exists(fmm.resolve("models/chair.fmmodel")), "a kept source is not imported again");
    }

    @Test
    void aSecondModelWithTheSameNameDoesNotReplaceTheKeptSource() throws IOException {
        String second = MODEL.replace("texture.png", "other.png");
        Files.writeString(imports.resolve("chair.bbmodel"), MODEL);
        runImporter();
        Files.writeString(imports.resolve("chair.bbmodel"), second);
        runImporter();
        Files.writeString(imports.resolve("chair.bbmodel"), second);
        runImporter();

        assertEquals(List.of("chair.bbmodel", "chair_2.bbmodel"), names(imports.resolve("imported")));
        assertEquals(MODEL, Files.readString(imports.resolve("imported/chair.bbmodel")));
        assertEquals(second, Files.readString(imports.resolve("imported/chair_2.bbmodel")));
    }

    @Test
    void modelsGoToTheFolderFreeMinecraftModelsReads() throws IOException {
        Files.createDirectories(fmm.resolve("models"));
        // A second folder on a case-sensitive file system, the same one elsewhere.
        Files.createDirectories(fmm.resolve("Models"));
        Files.writeString(imports.resolve("chair.bbmodel"), MODEL);

        runImporter();

        assertEquals("models", resolvedFolder());
        assertEquals(List.of("chair.fmmodel"), names(fmm.resolve("models")));
    }

    @Test
    void anOldInstallWithOnlyTheCapitalizedFolderKeepsIt() throws IOException {
        Files.createDirectories(fmm.resolve("Models"));
        boolean caseSensitive = !Files.exists(fmm.resolve("models"));
        assertEquals(caseSensitive ? "Models" : "models", resolvedFolder());
    }

    private String resolvedFolder() {
        ConfigurationImporter importer = mock(ConfigurationImporter.class);
        when(importer.getFreeMinecraftModelsPath()).thenReturn(fmm);
        return ConfigurationImportRegistry.resolveFmmModelsFolder(importer).getFileName().toString();
    }

    private static List<String> names(Path folder) throws IOException {
        try (var files = Files.list(folder)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
