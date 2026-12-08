package com.magmaguy.magmacore.translations;

import com.magmaguy.magmacore.util.ChatColorConverter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The plugin's translations: EliteMobs' {@code TranslationsConfig} as a shared engine.
 * <p>
 * A server picks a language by name. {@code english} (the default) bypasses the CSV and every call returns the English
 * it was given, unchanged. {@code custom} is an English to English file the server owner edits. Any other name reads
 * {@code translations/<name>.csv}. Each plugin shades and relocates MagmaCore, so this state belongs to one plugin.
 * <p>
 * Every lookup takes the English: it registers the key in the language file and returns the translation, or the English
 * when the translation is missing, blank, or names a {@code $placeholder} the English no longer has.
 */
public final class Translations {

    private static final String TEXT = "text";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$prefix|\\$[A-Za-z][A-Za-z0-9_]*");
    // Colour and hex codes, so that a fragment like "&r " is not offered to translators as a line of its own.
    private static final Pattern FORMATTING = Pattern.compile("[&§](#[0-9A-Fa-f]{6}|[0-9A-Fa-fK-Ok-oRrXx])");
    private static final Set<String> reportedStalePlaceholders = ConcurrentHashMap.newKeySet();
    private static final Map<String, Object> textKeys = new ConcurrentHashMap<>();
    private static volatile TranslationFile file;
    private static volatile TranslationHost host;
    private static volatile String language = "english";

    private Translations() {
    }

    /**
     * Loads {@code language}, replacing whatever was loaded before. Call it on every start and reload, once the plugin
     * has read its language setting.
     */
    public static synchronized void initialize(TranslationHost translationHost, String languageName) {
        shutdown();
        textKeys.clear();
        reportedStalePlaceholders.clear();
        host = translationHost;
        language = languageName == null ? "english" : TranslationLanguages.normalize(languageName);
        if (isEnglish()) {
            file = null;
            translationHost.info().accept("Language set to English - using plugin defaults");
        } else {
            file = new TranslationFile(translationHost, language);
        }
    }

    /** The configured language name, {@code english} by default. */
    public static String getLanguage() {
        return language;
    }

    /** The loaded language file, or null while the language is English. It changes on every reload. */
    public static TranslationFile getFile() {
        return file;
    }

    public static boolean isEnglish() {
        String lang = language;
        if (lang == null) return true;
        lang = lang.toLowerCase(java.util.Locale.ROOT);
        return lang.equals("english") || lang.equals("en");
    }

    /** {@link #addRaw} with the colours converted, as {@code TranslationsConfig.add} in EliteMobs. */
    public static String add(String group, String key, String value) {
        TranslationFile current = file;
        if (isEnglish() || current == null) return ChatColorConverter.convert(value);
        current.add(group, key, value);
        if (!(current.get(group, key) instanceof String translated)) return ChatColorConverter.convert(value);
        if (usesUnknownPlaceholders(group, key, translated, value)) return ChatColorConverter.convert(value);
        return translated;
    }

    /**
     * Registers {@code <group>.<key>} with its English and returns the translation raw, for the caller to fill in
     * placeholders and convert colours as it does for English. Returns {@code value} itself while the language is
     * English, so English output is exactly what the caller built before.
     */
    public static String addRaw(String group, String key, String value) {
        TranslationFile current = file;
        if (value == null || isEnglish() || current == null) return value;
        current.add(group, key, value);
        if (!(current.getRaw(group, key) instanceof String translated) || translated.isBlank()) return value;
        return usesUnknownPlaceholders(group, key, translated, value) ? value : translated;
    }

    /** List form of {@link #addRaw}: the whole list is one key, and a translation may have a different line count. */
    @SuppressWarnings("unchecked")
    public static List<String> addRaw(String group, String key, List<String> value) {
        TranslationFile current = file;
        if (value == null || isEnglish() || current == null) return value;
        current.add(group, key, value);
        if (!(current.getRaw(group, key) instanceof List<?> translated)) return value;
        if (usesUnknownPlaceholders(group, key, String.join("\n", (List<String>) translated), String.join("\n", value)))
            return value;
        return (List<String>) translated;
    }

    /**
     * Content text (names, descriptions and messages from content files) keyed by its English, {@code text.<hash>},
     * returned raw. Returns {@code english} itself while the language is English.
     *
     * @param group the content file, used only to move an older field-keyed row, may be null
     * @param key   the field in that file, may be null
     */
    public static String addTextRaw(String group, String key, String english) {
        if (english == null || isEnglish() || file == null) return english;
        return lookUpText(group, key, english) instanceof String translated ? translated : english;
    }

    /** List form of {@link #addTextRaw(String, String, String)}. */
    @SuppressWarnings("unchecked")
    public static List<String> addTextRaw(String group, String key, List<String> english) {
        if (english == null || isEnglish() || file == null) return english;
        return lookUpText(group, key, english) instanceof List<?> translated ? (List<String>) translated : english;
    }

    /** {@link #addTextRaw(String, String, String)} with the colours converted. */
    public static String addText(String group, String key, String english) {
        return ChatColorConverter.convert(addTextRaw(group, key, english));
    }

    /** Free text keyed by its English, returned raw, as {@code TranslationsConfig.translateText} in EliteMobs. */
    public static String translateText(String english) {
        return addTextRaw(null, null, english);
    }

    @SuppressWarnings("unchecked")
    private static Object lookUpText(String group, String key, Object english) {
        TranslationFile current = file;
        if (current == null) return null;
        Object normalized = english instanceof List<?> list
                ? list.stream().map(line -> String.valueOf(line).replace('§', '&')).toList()
                : ((String) english).replace('§', '&');
        String text = normalized instanceof List<?> list ? String.join("\n", (List<String>) list) : (String) normalized;
        if (FORMATTING.matcher(text).replaceAll("").chars().noneMatch(Character::isLetter)) return null;
        String hash = textKey(normalized);
        Object claimed = textKeys.putIfAbsent(hash, normalized);
        if (claimed != null && !claimed.equals(normalized)) return null;
        current.addText(hash, group, key, normalized);
        Object translated = current.getRaw(TEXT, hash);
        if (translated == null || (translated instanceof List) != (normalized instanceof List)) return null;
        if (translated instanceof String s && s.isBlank()) return null;
        String translatedText = translated instanceof List<?> list ? String.join("\n", (List<String>) list) : (String) translated;
        return usesUnknownPlaceholders(TEXT, hash, translatedText, text) ? null : translated;
    }

    /** A list hashes with a leading NUL, which no configured text contains, so it never shares a key with a string. */
    @SuppressWarnings("unchecked")
    static String textKey(Object text) {
        String input = text instanceof List<?> list ? "\0" + String.join("\0", (List<String>) list) : (String) text;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * A translation naming a placeholder the current English no longer has was written for older text; the English is
     * shown for that key until the translation is updated. The CSV is left untouched.
     */
    private static boolean usesUnknownPlaceholders(String group, String key, String translated, String english) {
        Set<String> unknown = placeholders(translated);
        unknown.removeAll(placeholders(english));
        if (unknown.isEmpty()) return false;
        TranslationHost current = host;
        if (reportedStalePlaceholders.add(group + "." + key) && reportedStalePlaceholders.size() == 1 && current != null)
            current.info().accept("Translation for " + group.replace(".yml", "") + "." + key + " uses " + String.join(", ", unknown)
                    + ", which the current English text no longer has, so the English text is shown instead. Other lines from "
                    + "an outdated translation file are handled the same way without further messages.");
        return true;
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new TreeSet<>();
        if (text == null) return found;
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) found.add(matcher.group());
        return found;
    }

    /** Writes pending changes and unloads the language file. Call it before the plugin's tasks are cancelled. */
    public static synchronized void shutdown() {
        TranslationFile current = file;
        if (current != null) current.shutdown();
    }
}
