package com.magmaguy.magmacore.translations;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The language choices a plugin's language command offers, the way {@code /em language} offers them: {@code english},
 * {@code custom}, then every {@code <name>.csv} in the translations folder except the {@code _data.csv} sidecars.
 */
public final class TranslationLanguages {
    public static final String ENGLISH = "english";
    public static final String CUSTOM = "custom";
    public static final List<String> OFFICIAL = List.of(
            "french", "german", "spanish", "italian", "portuguese", "portugueseBrazilian",
            "russian", "chineseSimplified", "chineseTraditional", "japanese", "korean",
            "polish", "dutch", "czech", "hungarian", "romanian", "turkish", "vietnamese", "indonesian");

    private TranslationLanguages() {
    }

    /** A language name without a {@code .csv} or {@code .yml} ending and surrounding spaces. */
    public static String normalize(String language) {
        String name = language.trim();
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".csv") || lower.endsWith(".yml")) name = name.substring(0, name.length() - 4);
        return name;
    }

    /** english, custom and the language files present in {@code folder}. */
    public static List<String> available(Path folder, Iterable<String> extra) {
        Set<String> languages = new LinkedHashSet<>();
        languages.add(ENGLISH);
        languages.add(CUSTOM);
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.csv")) {
                for (Path path : files) {
                    String filename = path.getFileName().toString();
                    if (filename.endsWith(TranslationFile.TRANSLATIONS_DATA_SUFFIX)) continue;
                    languages.add(filename.substring(0, filename.length() - 4));
                }
            } catch (IOException ignored) {
                // An unreadable folder offers the built-in choices only.
            }
        }
        // A server's own file may use different capitalization on a case-sensitive filesystem.
        if (extra != null) for (String name : extra)
            if (languages.stream().noneMatch(name::equalsIgnoreCase)) languages.add(name);
        return new ArrayList<>(languages);
    }

    /** The listed spelling of {@code requested}, matched without regard to case, or null when it is not listed. */
    public static String match(List<String> available, String requested) {
        String name = normalize(requested);
        return available.stream().filter(name::equalsIgnoreCase).findFirst().orElse(null);
    }

    /**
     * Creates {@code custom.csv} with only its header when it does not exist yet. The plugin fills in every key with its
     * English as the text registers. Returns false when the file could not be written.
     */
    public static boolean createCustomFile(TranslationHost host) {
        Path target = host.folder().resolve(CUSTOM + ".csv");
        if (Files.exists(target)) return true;
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, "﻿\"key\",\"en\",\"custom\"\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW);
        } catch (IOException exception) {
            host.warn().accept("Error generating custom.csv: " + exception.getMessage());
            return false;
        }
        TranslationFile.discardBaseline(host.folder(), CUSTOM, host);
        return true;
    }
}
