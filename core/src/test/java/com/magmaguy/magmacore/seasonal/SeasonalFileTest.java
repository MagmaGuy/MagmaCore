package com.magmaguy.magmacore.seasonal;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SeasonalFileTest {
    private static Map<String, String> registered() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("wooden_chest_christmas", "christmas");
        return map;
    }

    @Test
    void emptyFileGetsEveryDefaultAndReadsAsAuto() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        assertTrue(SeasonalFile.fillDefaults(yaml, "ResurrectionChest", registered()));
        String text = yaml.saveToString();
        assertTrue(text.contains("wooden_chest_christmas: AUTO"), text);
        assertTrue(text.contains("start: 12-01"), text);
        assertTrue(text.contains("end: 01-01"), text);

        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.loadFromString(text);
        assertFalse(SeasonalFile.fillDefaults(reloaded, "ResurrectionChest", registered()), "nothing to add the second time");
        List<String> warnings = new ArrayList<>();
        SeasonalSettings settings = SeasonalFile.read(reloaded, warnings);
        assertEquals(List.of(), warnings);
        assertEquals(SeasonMode.AUTO, settings.packageMode("wooden_chest_christmas"));
        assertNull(settings.testDate());
        assertEquals(Seasons.CHRISTMAS, settings.season("christmas"));
    }

    @Test
    void adminValuesAreReadAndNeverOverwritten() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                seasons:
                  christmas:
                    mode: never
                    start: 11-20
                    end: 01-06
                packages:
                  wooden_chest_christmas: ALWAYS
                testDate: 2027-03-01
                """);
        SeasonalFile.fillDefaults(yaml, "ResurrectionChest", registered());
        assertEquals("ALWAYS", yaml.getString("packages.wooden_chest_christmas"));
        assertEquals("never", yaml.getString("seasons.christmas.mode"));

        List<String> warnings = new ArrayList<>();
        SeasonalSettings settings = SeasonalFile.read(yaml, warnings);
        assertEquals(List.of(), warnings);
        assertEquals(SeasonMode.NEVER, settings.seasonMode("christmas"));
        assertEquals(MonthDay.of(11, 20), settings.season("christmas").start());
        assertEquals(MonthDay.of(1, 6), settings.season("christmas").end());
        assertEquals(LocalDate.of(2027, 3, 1), settings.testDate());
        assertTrue(settings.isPackageActive("wooden_chest_christmas", "christmas", LocalDate.of(2027, 7, 1)));
        assertFalse(settings.isPackageActive("angelic_chest_christmas", "christmas", LocalDate.of(2026, 12, 24)));
    }

    @Test
    void badValuesWarnAndFallBack() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                seasons:
                  christmas:
                    mode: sometimes
                    start: december
                packages:
                  wooden_chest_christmas: maybe
                testDate: tomorrow
                """);
        List<String> warnings = new ArrayList<>();
        SeasonalSettings settings = SeasonalFile.read(yaml, warnings);
        assertEquals(4, warnings.size(), warnings.toString());
        assertEquals(SeasonMode.AUTO, settings.seasonMode("christmas"));
        assertEquals(Seasons.CHRISTMAS.start(), settings.season("christmas").start());
        assertEquals(SeasonMode.AUTO, settings.packageMode("wooden_chest_christmas"));
        assertNull(settings.testDate());
    }

    @Test
    void menuLoreSaysWhy() {
        SeasonalSettings auto = SeasonalSettings.defaults();
        assertTrue(SeasonalMenuLore.lines(auto, "p", "christmas", LocalDate.of(2026, 12, 2)).get(1).contains("In season"));
        assertTrue(SeasonalMenuLore.lines(auto, "p", "christmas", LocalDate.of(2026, 3, 2)).get(1).contains("Out of season"));
        SeasonalSettings always = new SeasonalSettings(auto.seasons(), Map.of(), Map.of("p", SeasonMode.ALWAYS), null);
        assertTrue(SeasonalMenuLore.lines(always, "p", "christmas", LocalDate.of(2026, 3, 2)).get(1).contains("ALWAYS"));
        assertEquals("&bSeasonal: Christmas (Dec 1 - Jan 1)", SeasonalMenuLore.lines(auto, "p", "christmas", LocalDate.of(2026, 3, 2)).get(0));
        assertEquals(List.of(), SeasonalMenuLore.lines(auto, "p", "easter", LocalDate.of(2026, 3, 2)));
    }

    @Test
    void aFileThatDoesNotParseThrowsAndIsNeverOverwritten(@TempDir Path folder) throws Exception {
        File file = folder.resolve(SeasonalFile.FILE_NAME).toFile();
        // A tab indent: Bukkit's loadConfiguration would quietly return an empty configuration for this.
        String broken = "packages:\n\twooden_chest_christmas: ALWAYS\n";
        Files.writeString(file.toPath(), broken, StandardCharsets.UTF_8);
        assertThrows(InvalidConfigurationException.class, () -> SeasonalFile.load(file));
        assertEquals(SeasonalFile.WriteResult.UNREADABLE,
                SeasonalFile.writeMissingDefaults(file, "ResurrectionChest", registered()));
        assertEquals(broken, Files.readString(file.toPath(), StandardCharsets.UTF_8), "the admin's file is untouched");
    }

    @Test
    void aMissingFileIsWrittenOnceAndKeepsTheAdminsValuesAfterwards(@TempDir Path folder) throws Exception {
        File file = folder.resolve("sub").resolve(SeasonalFile.FILE_NAME).toFile();
        assertEquals(0, SeasonalFile.load(file).getKeys(false).size(), "a missing file reads as empty");
        assertEquals(SeasonalFile.WriteResult.WRITTEN,
                SeasonalFile.writeMissingDefaults(file, "ResurrectionChest", registered()));
        assertEquals(SeasonalFile.WriteResult.UNCHANGED,
                SeasonalFile.writeMissingDefaults(file, "ResurrectionChest", registered()));
        String edited = Files.readString(file.toPath(), StandardCharsets.UTF_8)
                .replace("wooden_chest_christmas: AUTO", "wooden_chest_christmas: ALWAYS");
        Files.writeString(file.toPath(), edited, StandardCharsets.UTF_8);
        Map<String, String> more = registered();
        more.put("angelic_chest_christmas", "christmas");
        assertEquals(SeasonalFile.WriteResult.WRITTEN, SeasonalFile.writeMissingDefaults(file, "ResurrectionChest", more));
        YamlConfiguration yaml = SeasonalFile.load(file);
        assertEquals("ALWAYS", yaml.getString("packages.wooden_chest_christmas"));
        assertEquals("AUTO", yaml.getString("packages.angelic_chest_christmas"));
    }

    @Test
    void aScalarSeasonIsReadAsItsModeAndLeftAlone() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                seasons:
                  christmas: ALWAYS
                """);
        List<String> warnings = new ArrayList<>();
        SeasonalSettings settings = SeasonalFile.read(yaml, warnings);
        assertEquals(List.of(), warnings);
        assertTrue(settings.isPackageActive("wooden_chest_christmas", "christmas", LocalDate.of(2027, 3, 1)),
                "christmas: ALWAYS keeps it on out of season");
        assertEquals(Seasons.CHRISTMAS, settings.season("christmas"), "the shorthand keeps the built-in dates");
        SeasonalFile.fillDefaults(yaml, "ResurrectionChest", registered());
        assertEquals("ALWAYS", yaml.getString("seasons.christmas"), "fillDefaults does not replace the shorthand");

        YamlConfiguration wrong = new YamlConfiguration();
        wrong.loadFromString("""
                seasons:
                  christmas: sometimes
                """);
        List<String> wrongWarnings = new ArrayList<>();
        SeasonalSettings fallback = SeasonalFile.read(wrong, wrongWarnings);
        assertEquals(1, wrongWarnings.size(), wrongWarnings.toString());
        assertFalse(fallback.isPackageActive("wooden_chest_christmas", "christmas", LocalDate.of(2027, 3, 1)));
        SeasonalFile.fillDefaults(wrong, "ResurrectionChest", registered());
        assertEquals("sometimes", wrong.getString("seasons.christmas"), "a wrong shorthand is warned about, not replaced");
    }

    @Test
    void aScalarAtSeasonsOrPackagesIsWarnedAboutAndLeftAlone() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                seasons: ALWAYS
                packages: ALWAYS
                """);
        List<String> warnings = new ArrayList<>();
        SeasonalSettings settings = SeasonalFile.read(yaml, warnings);
        assertEquals(2, warnings.size(), warnings.toString());
        assertFalse(settings.isPackageActive("wooden_chest_christmas", "christmas", LocalDate.of(2027, 3, 1)),
                "an unusable value falls back to AUTO");
        SeasonalFile.fillDefaults(yaml, "ResurrectionChest", registered());
        assertEquals("ALWAYS", yaml.getString("seasons"), "fillDefaults does not replace a scalar at seasons");
        assertEquals("ALWAYS", yaml.getString("packages"), "fillDefaults does not replace a scalar at packages");
    }
}
