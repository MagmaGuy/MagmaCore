package com.magmaguy.magmacore.translations;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TranslationsTest {
    @TempDir
    Path folder;
    private final List<String> log = new ArrayList<>();

    private TranslationHost host() {
        return new TranslationHost(null, folder, "/test language", log::add, log::add);
    }

    @AfterEach
    void unload() {
        Translations.shutdown();
        Translations.initialize(host(), "english");
    }

    @Test
    void englishReturnsTheGivenTextAndWritesNothing() {
        Translations.initialize(host(), "english");
        String english = "[Eternal TD] You have $lives lives left!";
        assertSame(english, Translations.addRaw("messages", "lives", english));
        List<String> lines = List.of("&6One", "&fTwo");
        assertSame(lines, Translations.addRaw("lore", "x", lines));
        assertSame(english, Translations.addTextRaw("levels", "name", english));
        Translations.shutdown();
        assertFalse(Files.exists(folder.resolve("english.csv")));
    }

    @Test
    void customFileCollectsEveryKeyWithItsEnglish() throws IOException {
        assertTrue(TranslationLanguages.createCustomFile(host()));
        Translations.initialize(host(), "custom");
        assertEquals("Hello $player", Translations.addRaw("messages", "hello", "Hello $player"));
        assertEquals(List.of("&6A", "&fB, \"quoted\""), Translations.addRaw("lore", "item", List.of("&6A", "&fB, \"quoted\"")));
        assertEquals("Fork", Translations.addTextRaw("levels/fork.yml", "levelName", "Fork"));
        Translations.shutdown();

        TranslationCsvParser.TranslationData data = TranslationCsvParser.parse(folder.resolve("custom.csv"));
        assertEquals(List.of("en", "custom"), data.getLanguages());
        assertEquals("Hello $player", data.get("messages.hello", "en"));
        assertEquals("Hello $player", data.get("messages.hello", "custom"));
        assertEquals(List.of("&6A", "&fB, \"quoted\""), data.get("lore.item", "custom"));
        assertEquals("Fork", data.get("text." + Translations.textKey("Fork"), "custom"));
        assertTrue(Files.exists(folder.resolve("custom_data.csv")));
    }

    @Test
    void translatedCellsAreServedAndMissingOnesFallBack() throws IOException {
        Files.writeString(folder.resolve("french.csv"), """
                "key","en","fr"
                "messages.hello","Hello $player","Bonjour $player"
                "messages.blank","Plain","   "
                "messages.stale","Wave $wave","Vague $vague"
                "lore.item[0]","&6Cost: $cost","&6Prix : $cost"
                "lore.item[1]","&fBuy it","&fAchetez"
                "lore.item[2]","","&7Encore"
                """, StandardCharsets.UTF_8);
        Translations.initialize(host(), "french");
        assertEquals("fr", Translations.getFile().getLanguageCode());
        assertEquals("Bonjour $player", Translations.addRaw("messages", "hello", "Hello $player"));
        assertEquals("Plain", Translations.addRaw("messages", "blank", "Plain"));
        assertEquals("Wave $wave", Translations.addRaw("messages", "stale", "Wave $wave"), "unknown placeholder falls back");
        assertEquals("Not in the file", Translations.addRaw("messages", "missing", "Not in the file"));
        assertEquals(List.of("&6Prix : $cost", "&fAchetez", "&7Encore"),
                Translations.addRaw("lore", "item", List.of("&6Cost: $cost", "&fBuy it")));
        Translations.shutdown();

        TranslationCsvParser.TranslationData data = TranslationCsvParser.parse(folder.resolve("french.csv"));
        assertEquals("Not in the file", data.get("messages.missing", "fr"), "new keys start as English");
        assertEquals("Bonjour $player", data.get("messages.hello", "fr"), "the language column is never rewritten");
    }

    @Test
    void contentTextIsKeyedByItsEnglish() throws IOException {
        String hash = Translations.textKey("&aTowers of the Rising Sun");
        Files.writeString(folder.resolve("german.csv"),
                "\"key\",\"en\",\"de\"\n\"text." + hash + "\",\"&aTowers of the Rising Sun\",\"&aTürme der aufgehenden Sonne\"\n",
                StandardCharsets.UTF_8);
        Translations.initialize(host(), "german");
        assertEquals("&aTürme der aufgehenden Sonne", Translations.addTextRaw("a.yml", "name", "&aTowers of the Rising Sun"));
        assertEquals("&aTürme der aufgehenden Sonne", Translations.addTextRaw("b.yml", "other", "&aTowers of the Rising Sun"),
                "the same English in another file shares the translation");
        assertEquals("§aTürme der aufgehenden Sonne", Translations.addText(null, null, "&aTowers of the Rising Sun"));
        assertEquals("&6+", Translations.addTextRaw(null, null, "&6+"), "text without letters is not registered");
    }

    @Test
    void correctedEnglishRefreshesTheEnColumnOnly() throws IOException {
        Files.writeString(folder.resolve("french.csv"), """
                "key","en","fr"
                "messages.typo","Teh tower","La tour"
                """, StandardCharsets.UTF_8);
        Translations.initialize(host(), "french");
        Translations.addRaw("messages", "typo", "Teh tower");
        Translations.shutdown();
        Translations.initialize(host(), "french");
        assertEquals("La tour", Translations.addRaw("messages", "typo", "The tower"));
        Translations.shutdown();
        TranslationCsvParser.TranslationData data = TranslationCsvParser.parse(folder.resolve("french.csv"));
        assertEquals("The tower", data.get("messages.typo", "en"));
        assertEquals("La tour", data.get("messages.typo", "fr"));
    }

    @Test
    void unreadableFileIsLeftAloneAndEnglishIsShown() throws IOException {
        Path broken = folder.resolve("french.csv");
        Files.writeString(broken, "\"key\",\"en\",\"fr\"\n\"open quote,\n", StandardCharsets.UTF_8);
        Translations.initialize(host(), "french");
        assertEquals("Hello", Translations.addRaw("messages", "hello", "Hello"));
        Translations.shutdown();
        assertEquals("\"key\",\"en\",\"fr\"\n\"open quote,\n", Files.readString(broken, StandardCharsets.UTF_8));
    }

    @Test
    void csvRoundTripKeepsListsQuotesAndLineBreaks() throws IOException {
        TranslationCsvParser.TranslationData data = new TranslationCsvParser.TranslationData(List.of("en", "fr"));
        data.set("a.multi", "en", "line one\nline \"two\", with comma");
        data.set("a.multi", "fr", "ligne un\nligne \"deux\", avec virgule");
        data.set("a.list", "en", List.of("one", "two"));
        data.set("a.list", "fr", List.of("un", "deux", "trois"));
        Path path = folder.resolve("round.csv");
        TranslationCsvParser.write(data, path);
        TranslationCsvParser.TranslationData read = TranslationCsvParser.parse(path);
        assertEquals(data.get("a.multi", "fr"), read.get("a.multi", "fr"));
        assertEquals(data.get("a.multi", "en"), read.get("a.multi", "en"));
        assertEquals(List.of("un", "deux", "trois"), read.get("a.list", "fr"));
        assertEquals(List.of("one", "two", ""), read.get("a.list", "en"), "a shorter column is padded");
    }

    @Test
    void languageChoicesListFilesButNotSidecars() throws IOException {
        Files.writeString(folder.resolve("french.csv"), "\"key\",\"en\",\"fr\"\n");
        Files.writeString(folder.resolve("french_data.csv"), "\"key\",\"en\",\"fr\"\n");
        List<String> available = TranslationLanguages.available(folder, null);
        assertEquals(List.of("english", "custom", "french"), available);
        assertEquals("french", TranslationLanguages.match(available, "French.csv"));
        assertNull(TranslationLanguages.match(available, "klingon"));
    }
}
