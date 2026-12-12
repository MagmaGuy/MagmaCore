package com.magmaguy.magmacore.translations;

import com.magmaguy.magmacore.util.ChatColorConverter;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One language's CSV, {@code translations/<language>.csv}, with columns {@code "key","en","<lang_code>"}.
 * <p>
 * This is EliteMobs' {@code TranslationsConfigFields} made independent of EliteMobs, with the same file format and the
 * same rules, so a server owner who translated EliteMobs translates any other plugin the same way:
 * <ul>
 *     <li>Every key the plugin registers is written to the file with its English in the {@code en} column and, for a new
 *     key, the English again in the language column as the translator's starting point.</li>
 *     <li>The {@code en} column belongs to the plugin, the language column to people. When the plugin ships corrected
 *     English, the {@code en} cell is refreshed only while it still holds what was last shipped, and the language cell is
 *     never written. The record of what was last shipped lives in the sidecar {@code <language>_data.csv}.</li>
 *     <li>Content text is keyed by its English, {@code text.<hash>}, so a translation follows the text and not the field
 *     it sits in.</li>
 *     <li>A blank language cell shows the English.</li>
 * </ul>
 * Plugins can opt in to official downloads through {@link TranslationDownloads}.
 */
public class TranslationFile {

    static final String TRANSLATIONS_DATA_SUFFIX = "_data.csv";
    static final String TEXT_KEY_PREFIX = "text.";
    static final String ENGLISH_COLUMN = "en";
    private static final int REPORTED_KEY_SAMPLE_SIZE = 5;
    private static final int MAX_FLUSH_DEFERRALS = 20;

    private final TranslationHost host;
    private final String languageName;
    private final String languageCode;
    private final List<String> refreshedSample = new ArrayList<>();
    private final List<String> staleSample = new ArrayList<>();
    private final List<String> handWrittenSample = new ArrayList<>();
    private final List<String> customizedSample = new ArrayList<>();
    private final List<String> conflictingSample = new ArrayList<>();
    private int movedTranslationCount = 0;
    private int conflictingTranslationCount = 0;
    private TranslationCsvParser.TranslationData translationData;
    private TranslationCsvParser.TranslationData baselineData;
    private Path translationsPath;
    private Path baselinePath;
    private boolean saving = false;
    private boolean dirty = false;
    private boolean baselineDirty = false;
    /** Cleared when the CSV on disk could not be read, so a file that failed to parse is never replaced. */
    private boolean writable = true;
    private int addedKeyCount = 0;
    private int adoptedKeyCount = 0;
    private int refreshedKeyCount = 0;
    private int staleTranslationCount = 0;
    private int handWrittenTranslationCount = 0;
    private int customizedEnglishCount = 0;
    private boolean reported = false;
    private int changeGeneration = 0;
    private final Object writeLock = new Object();
    private volatile boolean stopped;
    private BukkitTask pendingFlush;
    private int writeFailures;
    private int shapeConflictCount;

    public TranslationFile(TranslationHost host, String languageName) {
        this.host = host;
        this.languageName = TranslationLanguages.normalize(languageName);
        this.languageCode = languageCode(this.languageName.toLowerCase(java.util.Locale.ROOT));
        initialize();
    }

    /**
     * Reconciles one key against the English default the plugin currently ships. See the class javadoc; this is
     * EliteMobs' decision table unchanged.
     */
    static ReconciliationOutcome reconcile(TranslationCsvParser.TranslationData live,
                                           TranslationCsvParser.TranslationData baseline,
                                           String key,
                                           Object shippedDefault,
                                           String languageCode) {
        Object liveEnglish = live.get(key, ENGLISH_COLUMN);
        for (String language : live.getLanguages()) {
            Object translated = live.get(key, language);
            if (!ENGLISH_COLUMN.equals(language) && translated != null
                    && (translated instanceof List) != (shippedDefault instanceof List))
                return ReconciliationOutcome.SHAPE_CONFLICT;
        }

        if (liveEnglish == null) {
            live.set(key, ENGLISH_COLUMN, shippedDefault);
            if (!ENGLISH_COLUMN.equals(languageCode) && live.get(key, languageCode) == null)
                live.set(key, languageCode, shippedDefault);
            baseline.set(key, ENGLISH_COLUMN, shippedDefault);
            recordTranslationBaseline(live, baseline, key, languageCode);
            return ReconciliationOutcome.ADDED;
        }

        Object baselineEnglish = baseline.get(key, ENGLISH_COLUMN);
        boolean adopting = baselineEnglish == null;
        if (adopting) {
            //A file with no recorded history: the row as it stands becomes the reference point, and nothing a human
            //wrote is rewritten.
            baselineEnglish = liveEnglish;
            baseline.set(key, ENGLISH_COLUMN, liveEnglish);
            recordTranslationBaseline(live, baseline, key, languageCode);
        }

        int paddingWidth = Math.max(otherLanguageWidth(live, key), otherLanguageWidth(baseline, key));
        if (csvValuesEqual(shippedDefault, baselineEnglish, paddingWidth))
            return adopting ? ReconciliationOutcome.BASELINE_ADOPTED : ReconciliationOutcome.UNCHANGED;

        if (!csvValuesEqual(liveEnglish, baselineEnglish, paddingWidth))
            //Someone edited the en cell since it was last reconciled: left alone and reported.
            return ReconciliationOutcome.ENGLISH_CUSTOMIZED;

        live.set(key, ENGLISH_COLUMN, shippedDefault);
        baseline.set(key, ENGLISH_COLUMN, shippedDefault);
        return ReconciliationOutcome.ENGLISH_REFRESHED;
    }

    private static int otherLanguageWidth(TranslationCsvParser.TranslationData data, String key) {
        int width = 0;
        for (String language : data.getLanguages()) {
            if (ENGLISH_COLUMN.equals(language)) continue;
            List<String> values = data.getList(key, language);
            if (values != null) width = Math.max(width, values.size());
        }
        return width;
    }

    /** The rectangular CSV pads a shorter column; compare in that same representation. */
    private static boolean csvValuesEqual(Object first, Object second, int paddingWidth) {
        if (Objects.equals(first, second)) return true;
        if (!(first instanceof List<?> a) || !(second instanceof List<?> b)) return false;
        int length = Math.max(a.size(), b.size());
        if (length > paddingWidth) return false;
        for (int i = 0; i < length; i++)
            if (!Objects.equals(i < a.size() ? a.get(i) : "", i < b.size() ? b.get(i) : "")) return false;
        return true;
    }

    /**
     * Drops the recorded baselines for a language. Call it whenever {@code <language>.csv} is replaced from outside the
     * plugin, such as a regenerated {@code custom.csv}: the sidecar describes the file it was derived from.
     */
    public static void discardBaseline(Path translationsFolder, String languageName, TranslationHost host) {
        try {
            Files.deleteIfExists(translationsFolder.resolve(languageName + TRANSLATIONS_DATA_SUFFIX));
        } catch (IOException e) {
            host.warn().accept("Could not remove the stale translation baselines for " + languageName + ": " + e.getMessage());
        }
    }

    private static void recordTranslationBaseline(TranslationCsvParser.TranslationData live,
                                                  TranslationCsvParser.TranslationData baseline,
                                                  String key,
                                                  String languageCode) {
        if (ENGLISH_COLUMN.equals(languageCode)) return;
        Object translation = live.get(key, languageCode);
        if (translation == null) return;
        baseline.set(key, languageCode, translation);
    }

    /** Language names to the column codes EliteMobs uses, so language files can be shared between plugins. */
    static String languageCode(String languageName) {
        return switch (languageName) {
            case "english" -> ENGLISH_COLUMN;
            case "custom" -> "custom";
            case "french" -> "fr";
            case "german" -> "de";
            case "spanish" -> "es";
            case "italian" -> "it";
            case "brazilianportuguese", "portuguesebrazilian" -> "pt_br";
            case "portuguese" -> "pt";
            case "russian" -> "ru";
            case "chinese", "chinesesimplified" -> "zh_cn";
            case "chinesetraditional" -> "zh_tw";
            case "japanese" -> "ja";
            case "korean" -> "ko";
            case "polish" -> "pl";
            case "dutch" -> "nl";
            case "czech" -> "cs";
            case "hungarian" -> "hu";
            case "romanian" -> "ro";
            case "turkish" -> "tr";
            case "vietnamese" -> "vi";
            case "indonesian" -> "id";
            default -> languageName;
        };
    }

    private void initialize() {
        Path folder = host.folder();
        String csvFilename = languageName + ".csv";
        translationsPath = folder.resolve(csvFilename);
        baselinePath = folder.resolve(languageName + TRANSLATIONS_DATA_SUFFIX);
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            host.warn().accept("Failed to create the translations folder: " + e.getMessage());
        }
        translationData = loadTranslations(csvFilename);
        translationData.addLanguage(ENGLISH_COLUMN);
        translationData.addLanguage(languageCode);
        baselineData = loadBaseline();
        baselineData.addLanguage(ENGLISH_COLUMN);
        baselineData.addLanguage(languageCode);
    }

    private TranslationCsvParser.TranslationData loadTranslations(String csvFilename) {
        if (Files.exists(translationsPath)) {
            try {
                TranslationCsvParser.TranslationData parsed = TranslationCsvParser.parse(translationsPath);
                host.info().accept("Loaded translations from " + csvFilename);
                return parsed;
            } catch (IOException e) {
                writable = false;
                host.warn().accept("Could not read translations/" + csvFilename + " (" + e.getMessage()
                        + "). Falling back to English text without modifying the file. Fix or delete it and run '"
                        + host.languageCommand() + " " + languageName + "' to restore translations.");
                return new TranslationCsvParser.TranslationData(List.of(ENGLISH_COLUMN, languageCode));
            }
        }
        if (host.plugin() != null) {
            try (InputStream in = host.plugin().getResource("translations/" + csvFilename)) {
                if (in != null) {
                    Files.copy(in, translationsPath);
                    TranslationCsvParser.TranslationData parsed = TranslationCsvParser.parse(translationsPath);
                    host.info().accept("Copied bundled translation: " + csvFilename);
                    return parsed;
                }
            } catch (IOException e) {
                host.warn().accept("Failed to install the bundled translation " + csvFilename + ": " + e.getMessage());
            }
        }
        host.info().accept("Created new empty translations for: " + languageName);
        return new TranslationCsvParser.TranslationData(List.of(ENGLISH_COLUMN, languageCode));
    }

    private TranslationCsvParser.TranslationData loadBaseline() {
        if (!Files.exists(baselinePath))
            return new TranslationCsvParser.TranslationData(List.of(ENGLISH_COLUMN, languageCode));
        try {
            return TranslationCsvParser.parse(baselinePath);
        } catch (IOException e) {
            host.warn().accept("Could not read translations/" + languageName + TRANSLATIONS_DATA_SUFFIX + " (" + e.getMessage()
                    + "); rebuilding it from the current translations.");
            return new TranslationCsvParser.TranslationData(List.of(ENGLISH_COLUMN, languageCode));
        }
    }

    /**
     * Called before the first registration. A downloaded file seeds the sidecar with every shipped row, including
     * packs the server has never enabled. Unrecognized translations may be hand-written, even on an unused map.
     * Commit both snapshots before consuming the update. Retrying after an interrupted write is safe.
     */
    void mergePublished(TranslationCsvParser.TranslationData published) throws IOException {
        var merged = translationData.snapshot();
        var baseline = baselineData.snapshot();
        int changed = 0;
        int kept = 0;
        for (String key : published.getKeys()) {
            Object english = published.get(key, ENGLISH_COLUMN);
            Object next = published.get(key, languageCode);
            Object local = merged.get(key, languageCode);
            Object localEnglish = merged.get(key, ENGLISH_COLUMN);
            Object previous = baseline.get(key, languageCode);
            Object previousEnglish = baseline.get(key, ENGLISH_COLUMN);
            if (isMissingTranslation(next)) continue;
            boolean incompatible = merged.getLanguages().stream().map(lang -> merged.get(key, lang))
                    .anyMatch(cell -> cell != null && (cell instanceof List) != (next instanceof List));
            if (incompatible) {
                kept++;
                continue;
            }
            boolean untouched = previous != null ? Objects.equals(local, previous)
                    : isMissingTranslation(local) || Objects.equals(local, localEnglish);
            if (!Objects.equals(local, next)) {
                if (!untouched) {
                    kept++;
                    continue;
                }
                merged.set(key, languageCode, next);
                changed++;
            }
            if (localEnglish == null || Objects.equals(localEnglish, previousEnglish)) {
                merged.set(key, ENGLISH_COLUMN, english);
                baseline.set(key, ENGLISH_COLUMN, english);
            }
            baseline.set(key, languageCode, next);
        }
        if (changed > 0) Files.copy(translationsPath, host.folder().resolve(languageName + ".csv.before-update"),
                StandardCopyOption.REPLACE_EXISTING);
        TranslationCsvParser.write(merged, translationsPath);
        translationData = merged;
        TranslationCsvParser.write(baseline, baselinePath);
        baselineData = baseline;
        host.info().accept("Applied " + languageName + " translations: " + changed + " changed, " + kept + " customized or incompatible entries kept.");
    }

    /** Registers {@code <group>.<key>} with the English the plugin currently ships. */
    public synchronized void add(String group, String key, Object value) {
        value = withAmpersandCodes(value);
        if (value == null || stopped) return;
        register(group.replace(".yml", "") + "." + key, value);
    }

    /**
     * Registers text under the key made from its English, {@code text.<hash>}. A row stored under the field key
     * ({@code <group>.<key>}) for this same English moves over, as in EliteMobs.
     *
     * @param legacyGroup the content file, or null for text that never had a field key
     */
    public synchronized void addText(String hash, String legacyGroup, String legacyKey, Object value) {
        value = withAmpersandCodes(value);
        if (value == null || stopped) return;
        String textKey = TEXT_KEY_PREFIX + hash;
        if (legacyGroup != null && legacyKey != null
                && moveLegacyRow(legacyGroup.replace(".yml", "") + "." + legacyKey, textKey, value)) {
            dirty = true;
            baselineDirty = true;
            changeGeneration++;
            scheduleSave();
        }
        register(textKey, value);
    }

    private boolean moveLegacyRow(String legacyKey, String textKey, Object english) {
        if (!translationData.hasKey(legacyKey)) return false;
        int width = Math.max(otherLanguageWidth(translationData, legacyKey), otherLanguageWidth(baselineData, legacyKey));
        if (!csvValuesEqual(translationData.get(legacyKey, ENGLISH_COLUMN), english, width)) return false;
        Object legacy = translationData.get(legacyKey, languageCode);
        if (!ENGLISH_COLUMN.equals(languageCode) && !isMissingTranslation(legacy) && !csvValuesEqual(legacy, english, width)) {
            Object current = translationData.get(textKey, languageCode);
            if (isMissingTranslation(current) || csvValuesEqual(current, english, width)) {
                translationData.set(textKey, languageCode, legacy);
                Object recordedLegacy = baselineData.get(legacyKey, languageCode);
                if (baselineData.hasKey(textKey) && (recordedLegacy == null || csvValuesEqual(recordedLegacy, legacy, width)))
                    baselineData.set(textKey, languageCode, legacy);
                movedTranslationCount++;
            } else if (!Objects.equals(current, legacy)) {
                conflictingTranslationCount++;
                recordSample(conflictingSample, legacyKey);
                return false;
            }
        }
        translationData.remove(legacyKey);
        baselineData.remove(legacyKey);
        return true;
    }

    private void register(String realKey, Object value) {
        ReconciliationOutcome outcome = reconcile(translationData, baselineData, realKey, value, languageCode);
        switch (outcome) {
            case UNCHANGED -> {
                return;
            }
            case ADDED -> {
                addedKeyCount++;
                dirty = true;
                baselineDirty = true;
            }
            case BASELINE_ADOPTED -> {
                adoptedKeyCount++;
                baselineDirty = true;
            }
            case ENGLISH_REFRESHED -> {
                refreshedKeyCount++;
                recordSample(refreshedSample, realKey);
                recordTranslationStaleness(realKey, value);
                dirty = true;
                baselineDirty = true;
            }
            case ENGLISH_CUSTOMIZED -> {
                customizedEnglishCount++;
                recordSample(customizedSample, realKey);
            }
            case SHAPE_CONFLICT -> shapeConflictCount++;
        }
        changeGeneration++;
        scheduleSave();
    }

    private void recordTranslationStaleness(String realKey, Object refreshedEnglish) {
        if (ENGLISH_COLUMN.equals(languageCode)) return;
        Object translated = translationData.get(realKey, languageCode);
        if (isMissingTranslation(translated)) return;
        if (Objects.equals(translated, refreshedEnglish)) return;
        if (Objects.equals(translated, baselineData.get(realKey, languageCode))) {
            staleTranslationCount++;
            recordSample(staleSample, realKey);
        } else {
            handWrittenTranslationCount++;
            recordSample(handWrittenSample, realKey);
        }
    }

    private void recordSample(List<String> sample, String realKey) {
        if (sample.size() < REPORTED_KEY_SAMPLE_SIZE) sample.add(realKey);
    }

    /** The translated value for a key, colour-converted, falling back to English. */
    public synchronized Object get(String group, String key) {
        Object value = getRaw(group, key);
        if (value instanceof String s) return ChatColorConverter.convert(s);
        if (value instanceof List<?> list) return ChatColorConverter.convert(list);
        return value;
    }

    /** {@link #get(String, String)} without the colour conversion. */
    public synchronized Object getRaw(String group, String key) {
        String realKey = group.replace(".yml", "") + "." + key;
        Object value = null;
        if (!ENGLISH_COLUMN.equals(languageCode)) {
            value = translationData.get(realKey, languageCode);
            if (isMissingTranslation(value)) value = null;
        }
        if (value == null) value = translationData.get(realKey, ENGLISH_COLUMN);
        return value;
    }

    private boolean isMissingTranslation(Object value) {
        if (value == null) return true;
        if (value instanceof String string) return string.isBlank();
        if (value instanceof List<?> list)
            return list.isEmpty() || list.stream().allMatch(item -> item == null || item.toString().isBlank());
        return false;
    }

    /** Writes are held until registrations have been quiet for five seconds, as in EliteMobs. */
    private void scheduleSave() {
        if (saving || stopped || host.plugin() == null) return;
        saving = true;
        scheduleFlush(0);
    }

    private void scheduleFlush(int attempt) {
        int generation = changeGeneration;
        pendingFlush = Bukkit.getScheduler().runTaskLater(host.plugin(), () -> {
            synchronized (this) {
                if (stopped) return;
                pendingFlush = null;
                if (changeGeneration != generation && attempt < MAX_FLUSH_DEFERRALS) {
                    scheduleFlush(attempt + 1);
                    return;
                }
                startFlush();
            }
        }, 100L);
    }

    private void startFlush() {
        if (!writable || (!dirty && !baselineDirty)) {
            saving = false;
            report();
            return;
        }
        SaveSnapshot snapshot = snapshot();
        Bukkit.getScheduler().runTaskAsynchronously(host.plugin(), () -> {
            boolean success;
            synchronized (writeLock) {
                if (stopped) return;
                success = persist(snapshot);
            }
            synchronized (this) {
                if (stopped) return;
                acknowledge(snapshot, success);
                saving = false;
                if ((dirty || baselineDirty) && (success || ++writeFailures < 2)) scheduleSave();
            }
        });
    }

    private SaveSnapshot snapshot() {
        return new SaveSnapshot(changeGeneration, dirty ? translationData.snapshot() : null,
                baselineDirty ? baselineData.snapshot() : null);
    }

    private boolean persist(SaveSnapshot snapshot) {
        try {
            if (snapshot.live != null) TranslationCsvParser.write(snapshot.live, translationsPath);
            if (snapshot.baseline != null) TranslationCsvParser.write(snapshot.baseline, baselinePath);
            return true;
        } catch (IOException | RuntimeException failure) {
            host.warn().accept("Could not save translations/" + languageName
                    + ".csv and its baselines; unsaved changes are retained: " + failure.getMessage());
            return false;
        }
    }

    private void acknowledge(SaveSnapshot snapshot, boolean success) {
        if (!success || snapshot.generation != changeGeneration) return;
        if (snapshot.live != null) dirty = false;
        if (snapshot.baseline != null) baselineDirty = false;
        writeFailures = 0;
        report();
    }

    private record SaveSnapshot(int generation, TranslationCsvParser.TranslationData live,
                                TranslationCsvParser.TranslationData baseline) {
    }

    /** One console line for what changed, plus a warning only when something needs a human. */
    private void report() {
        if (reported || !writable) return;
        reported = true;
        if (shapeConflictCount > 0)
            host.warn().accept(shapeConflictCount + " translation keys in " + languageName
                    + ".csv changed between text and lists. Their existing rows were preserved; update their shapes manually.");
        if (movedTranslationCount > 0)
            host.info().accept("Moved " + movedTranslationCount + " content translations in " + languageName
                    + ".csv to keys made from their English (text.<hash>).");
        if (conflictingTranslationCount > 0 && movedTranslationCount > 0)
            host.warn().accept(conflictingTranslationCount + " content lines in " + languageName
                    + ".csv were translated differently in two places (e.g. " + String.join(", ", conflictingSample)
                    + "). The first translation is used everywhere; the other rows were kept for you to compare.");

        if (adoptedKeyCount > 0 && refreshedKeyCount == 0 && customizedEnglishCount == 0 && addedKeyCount == 0) {
            host.info().accept("Recorded translation baselines for " + adoptedKeyCount + " keys in "
                    + languageName + ".csv - future corrections to the English defaults will now be applied automatically.");
            return;
        }
        if (addedKeyCount == 0 && refreshedKeyCount == 0 && customizedEnglishCount == 0) return;

        host.info().accept(languageName + ".csv: " + addedKeyCount + " new keys, "
                + refreshedKeyCount + " English defaults corrected, "
                + customizedEnglishCount + " left alone because the English column was edited by hand"
                + (refreshedSample.isEmpty() ? "" : " (e.g. " + String.join(", ", refreshedSample) + ")"));
        if (staleTranslationCount > 0)
            host.warn().accept(staleTranslationCount + " translations in " + languageName
                    + ".csv now describe English text that has been corrected"
                    + (staleSample.isEmpty() ? "" : " (e.g. " + String.join(", ", staleSample) + ")")
                    + ". Nothing was overwritten; compare them with the en column and update them.");
        if (handWrittenTranslationCount > 0)
            host.warn().accept(handWrittenTranslationCount + " translations you edited yourself in " + languageName
                    + ".csv now describe English text that has been corrected"
                    + (handWrittenSample.isEmpty() ? "" : " (e.g. " + String.join(", ", handWrittenSample) + ")")
                    + ". They were left exactly as you wrote them and need reviewing by hand.");
        if (customizedEnglishCount > 0 && !customizedSample.isEmpty())
            host.warn().accept("Hand-edited English cells in " + languageName + ".csv were not refreshed (e.g. "
                    + String.join(", ", customizedSample) + "). Clear those cells to let the plugin manage them again.");
    }

    @SuppressWarnings("unchecked")
    private Object withAmpersandCodes(Object value) {
        if (value instanceof String string) {
            String fixed = string.replace("§", "&");
            return fixed.isEmpty() ? null : fixed;
        }
        if (value instanceof List<?> list) {
            List<String> fixed = ((List<String>) list).stream().map(line -> line == null ? null : line.replace("§", "&")).toList();
            return fixed.isEmpty() ? null : fixed;
        }
        return value;
    }

    public String getLanguageName() {
        return languageName;
    }

    public String getLanguageCode() {
        return languageCode;
    }

    public boolean isWritable() {
        return writable;
    }

    /** Stops the file and writes whatever is pending now. */
    public void shutdown() {
        SaveSnapshot snapshot;
        synchronized (this) {
            if (stopped) return;
            stopped = true;
            if (pendingFlush != null) pendingFlush.cancel();
            pendingFlush = null;
            if (!writable) return;
            snapshot = snapshot();
        }
        boolean success;
        synchronized (writeLock) {
            success = persist(snapshot);
        }
        synchronized (this) {
            acknowledge(snapshot, success);
        }
    }

    enum ReconciliationOutcome {
        UNCHANGED, ADDED, BASELINE_ADOPTED, ENGLISH_REFRESHED, ENGLISH_CUSTOMIZED, SHAPE_CONFLICT
    }
}
