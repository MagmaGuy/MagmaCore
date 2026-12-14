package com.magmaguy.magmacore.config;

import com.magmaguy.magmacore.scripting.ScriptDefinition;
import com.magmaguy.magmacore.scripting.ScriptHook;
import com.magmaguy.magmacore.scripting.ScriptProvider;
import org.bukkit.Bukkit;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.function.Consumer;

/**
 * Preserves whole retired configuration files using the owning plugin's explicit format rules, and removes or
 * replaces single stale keys in place while they still hold a value the plugin shipped ({@code removeKey} and
 * {@code replaceKey} rules).
 */
public final class OutdatedConfigurationArchive {
    public static final String RULES_RESOURCE = "outdated-config-keys.yml";
    public static final String DIRECTORY = "outdated files";
    private static final int MAX_SOURCE_BYTES = 4 * 1024 * 1024;
    private static final Map<JavaPlugin, OutdatedConfigurationArchiveOwner> owners = new IdentityHashMap<>();

    private OutdatedConfigurationArchive() { }

    /** Register from the owner's MagmaCore during onLoad, before any importer can start. */
    public static void register(JavaPlugin plugin) {
        if (owners.containsKey(plugin)) return;
        var owner = new OutdatedConfigurationArchiveOwner(plugin);
        Bukkit.getServicesManager().register(Runnable.class, owner, plugin, ServicePriority.Normal);
        owners.put(plugin, owner);
    }

    public static void unregister(JavaPlugin plugin) {
        var owner = owners.remove(plugin);
        if (owner == null) return;
        owner.active = false;
        Bukkit.getServicesManager().unregister(Runnable.class, owner);
    }

    /**
     * Request archival through the target's shaded implementation. Only a JDK Runnable crosses
     * class loaders; the target's YAML, rule types and parser never leave their owning copy.
     * Runs synchronously on the caller's import worker, preserving pre/post-import ordering.
     */
    public static void archiveFor(JavaPlugin plugin) {
        Runnable selected = null;
        for (var service : Bukkit.getServicesManager().getRegistrations(Runnable.class)) {
            if (service.getPlugin() != plugin || !service.getProvider().getClass().getSimpleName()
                    .equals("OutdatedConfigurationArchiveOwner")) continue;
            if (selected != null)
                throw new IllegalStateException("Multiple configuration archive owners for " + plugin.getName());
            selected = service.getProvider();
        }
        if (selected != null) {
            selected.run();
            return;
        }
        // Presence is safe to check across versions; interpreting another plugin's policy is not.
        // Never silently overwrite retired files when an older target lacks the owner callback.
        try (InputStream resource = plugin.getResource(RULES_RESOURCE)) {
            if (resource != null)
                throw new IOException("Configuration archive owner is unavailable for " + plugin.getName()
                        + ". Update that plugin before importing content; its policy was not read.");
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot safely archive outdated " + plugin.getName() + " configuration", failure);
        }
    }

    /**
     * Stable service identity across relocation. Registration is tied to Bukkit's plugin object,
     * and retained callbacks are revoked at shutdown. Concurrent importers share the owner's lock.
     */
    private static final class OutdatedConfigurationArchiveOwner implements Runnable {
        private final JavaPlugin plugin;
        private volatile boolean active = true;

        private OutdatedConfigurationArchiveOwner(JavaPlugin plugin) { this.plugin = plugin; }

        @Override public synchronized void run() {
            if (!active || !plugin.isEnabled())
                throw new IllegalStateException("Configuration archive owner is disabled: " + plugin.getName());
            archive(plugin);
        }
    }

    /** Owner-local implementation. The resource is bundled in this plugin's JAR. */
    static void archive(JavaPlugin plugin) {
        try (InputStream resource = plugin.getResource(RULES_RESOURCE)) {
            if (resource == null) return;
            Map<String, Set<Rule>> rules = readRules(readBounded(resource));
            Path data = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
            Path storage = data.getParent().resolve("MagmaCore").resolve(DIRECTORY);
            List<Path> archived = archive(data, storage, rules, plugin.getLogger()::warning);
            if (!archived.isEmpty()) plugin.getLogger().warning("Archived " + archived.size()
                    + " outdated file(s) to " + storage.resolve(data.getFileName())
                    + " with their original contents unchanged. " + plugin.getName()
                    + " writes current copies of its built-in defaults. Files that came with downloaded content"
                    + " come back when you download that content again.");
            // After whole-file archival, so a file that was moved aside is never edited first.
            retireKeys(data, rules, plugin.getLogger()::warning).forEach(plugin.getLogger()::info);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot safely archive outdated " + plugin.getName() + " configuration", failure);
        }
    }

    sealed interface Rule permits KeyRule, ListEntryRule, ValueRule, LuaScriptRule, SourceRule, StaleKeyRule {
        boolean matches(String filename, Map<?, ?> yaml);

        default boolean appliesTo(String filename) { return true; }
    }

    /** A frozen script contract, not a runtime provider or a list of retired filenames. */
    record LuaScriptRule(Set<String> supportedHooks, Set<String> retiredHooks) implements Rule {
        LuaScriptRule {
            supportedHooks = Set.copyOf(supportedHooks);
            retiredHooks = Set.copyOf(retiredHooks);
        }

        @Override public boolean matches(String filename, Map<?, ?> yaml) { return false; }

        boolean matchesScript(Path path, byte[] source) {
            ScriptProvider contract = new ScriptProvider() {
                @Override public String getNamespace() { return "archive"; }
                @Override public Path getScriptDirectory() { return path.getParent(); }
                @Override public ScriptHook resolveHook(String key) {
                    return supportedHooks.contains(key) || retiredHooks.contains(key) ? new ScriptHook(key) : null;
                }
            };
            try {
                // Reuse the sandbox and execution budget used by normal script validation.
                // No handlers are called and this provider is never registered for dispatch.
                ScriptDefinition definition = ScriptDefinition.validate(path.getFileName().toString(), path.toFile(),
                        StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(source)).toString().replace("\r", ""), contract);
                return definition.getHooks().stream().anyMatch(hook -> retiredHooks.contains(hook.getKey()));
            } catch (RuntimeException | CharacterCodingException ambiguous) {
                // Syntax errors, unknown fields, bad handlers and evaluation/budget failures
                // are not evidence of a retired format. Leave them for the normal loader.
                return false;
            }
        }
    }

    /** An earlier bundled script or generated root YAML file, matched by its complete source. */
    record SourceRule(Set<String> files, Set<String> sha256) implements Rule {
        SourceRule {
            files = Set.copyOf(files);
            sha256 = Set.copyOf(sha256);
        }

        @Override public boolean matches(String filename, Map<?, ?> yaml) { return false; }

        @Override public boolean appliesTo(String filename) { return files.contains(filename); }

        boolean matchesSource(String filename, byte[] source) {
            if (!files.contains(filename)) return false;
            String text = new String(source, StandardCharsets.UTF_8);
            byte[] normalized = (filename.endsWith(".lua") ? text.replace("\r", "") : text.replace("\r\n", "\n"))
                    .getBytes(StandardCharsets.UTF_8);
            try {
                return sha256.contains(java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(normalized)));
            } catch (java.security.NoSuchAlgorithmException unavailable) {
                throw new IllegalStateException("SHA-256 is unavailable", unavailable);
            }
        }
    }

    record KeyRule(String key) implements Rule {
        @Override public boolean matches(String filename, Map<?, ?> yaml) {
            return yaml.containsKey(key);
        }
    }

    /** Exact string or string-list equality; list order and additional entries are significant. */
    record ValueRule(Set<String> files, List<String> path, Object value) implements Rule {
        ValueRule {
            files = Set.copyOf(files);
            path = List.copyOf(path);
        }

        @Override public boolean appliesTo(String filename) { return files.contains(filename); }

        @Override public boolean matches(String filename, Map<?, ?> yaml) {
            if (!files.contains(filename)) return false;
            Object current = yaml;
            for (String key : path) {
                if (!(current instanceof Map<?, ?> mapping)) return false;
                current = mapping.get(key);
            }
            // YAML may load the same whole number as an Integer or a Long.
            if (value instanceof Number expected)
                return current instanceof Number actual
                        && new java.math.BigDecimal(expected.toString()).compareTo(new java.math.BigDecimal(actual.toString())) == 0;
            return value.equals(current);
        }
    }

    /**
     * Edits one key in place instead of archiving the file: removes it, or with {@code newValue} replaces it,
     * only while it still holds one of the values a release shipped. Everything else in the file is kept, so
     * admins' other edits survive. Never selects a file for archival.
     */
    record StaleKeyRule(Set<String> files, String path, List<Object> shippedValues, Object newValue) implements Rule {
        StaleKeyRule {
            files = Set.copyOf(files);
            shippedValues = List.copyOf(shippedValues);
        }

        @Override public boolean matches(String filename, Map<?, ?> yaml) { return false; }

        @Override public boolean appliesTo(String filename) { return files.contains(filename); }

        boolean holdsShippedValue(org.bukkit.configuration.Configuration configuration) {
            if (!configuration.contains(path) || configuration.isConfigurationSection(path)) return false;
            Object current = configuration.get(path);
            return shippedValues.stream().anyMatch(expected -> sameValue(expected, current));
        }
    }

    /** Exact equality; whole numbers and decimals compare by numeric value, lists by order and every entry. */
    private static boolean sameValue(Object expected, Object current) {
        if (expected instanceof Number number)
            return current instanceof Number actual && !(current instanceof Double d && !Double.isFinite(d))
                    && new java.math.BigDecimal(number.toString()).compareTo(new java.math.BigDecimal(actual.toString())) == 0;
        return expected.equals(current);
    }

    record ListEntryRule(Set<String> files, String key, Set<String> names) implements Rule {
        ListEntryRule {
            files = Set.copyOf(files);
            names = Set.copyOf(names);
        }

        @Override public boolean appliesTo(String filename) { return files.contains(filename); }

        @Override public boolean matches(String filename, Map<?, ?> yaml) {
            if (!files.contains(filename) || !(yaml.get(key) instanceof List<?> entries)) return false;
            for (Object entry : entries) {
                if (!(entry instanceof String text)) continue;
                int comma = text.indexOf(',');
                if (comma < 0) continue;
                if (names.contains(text.substring(0, comma).toLowerCase(Locale.ROOT))) return true;
            }
            return false;
        }
    }

    static Map<String, Set<Rule>> readRules(byte[] bytes) throws IOException {
        Map<?, ?> yaml = readMapping(bytes);
        Map<String, Set<Rule>> result = new LinkedHashMap<>();
        for (var entry : yaml.entrySet()) {
            if (!(entry.getKey() instanceof String category)
                    || !category.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*|[A-Za-z0-9_-]+\\.ya?ml"))
                throw new IOException("An outdated configuration category must be a relative content directory or a root YAML filename");
            if (!(entry.getValue() instanceof List<?> rules) || rules.isEmpty())
                throw new IOException("An outdated configuration category requires nonempty rules: " + category);
            Set<Rule> selected = new LinkedHashSet<>();
            for (Object rule : rules) {
                if (rule instanceof String key && !key.isBlank()) selected.add(new KeyRule(key));
                else if (rule instanceof Map<?, ?> fields
                        && fields.keySet().equals(Set.of("files", "key", "listEntryNames"))
                        && fields.get("key") instanceof String key && !key.isBlank()) {
                    Set<String> files = readNames(fields.get("files"), "files", "[A-Za-z0-9_-]+\\.ya?ml");
                    Set<String> names = readNames(fields.get("listEntryNames"), "listEntryNames", "[a-z0-9_.:-]+");
                    selected.add(new ListEntryRule(files, key, names));
                } else if (rule instanceof Map<?, ?> fields
                        && fields.keySet().equals(Set.of("files", "key", "value"))
                        && fields.get("key") instanceof String key
                        && key.matches("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*")) {
                    Set<String> files = readNames(fields.get("files"), "files", "[A-Za-z0-9_-]+\\.ya?ml");
                    selected.add(new ValueRule(files, List.of(key.split("\\.")), readValue(fields.get("value"))));
                } else if (rule instanceof Map<?, ?> fields
                        && (fields.keySet().equals(Set.of("files", "removeKey", "shippedValues"))
                        || fields.keySet().equals(Set.of("files", "replaceKey", "shippedValues", "newValue")))) {
                    boolean replace = fields.containsKey("replaceKey");
                    if (!(fields.get(replace ? "replaceKey" : "removeKey") instanceof String key)
                            || !key.matches("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*"))
                        throw new IOException("A stale key rule requires a dotted key path in " + category);
                    if (!(fields.get("shippedValues") instanceof List<?> shipped) || shipped.isEmpty())
                        throw new IOException("A stale key rule requires nonempty shippedValues in " + category);
                    List<Object> values = new ArrayList<>(shipped.size());
                    for (Object value : shipped) values.add(readKeyValue(value));
                    Object replacement = replace ? readKeyValue(fields.get("newValue")) : null;
                    selected.add(new StaleKeyRule(readNames(fields.get("files"), "files", "[A-Za-z0-9_-]+\\.ya?ml"),
                            key, values, replacement));
                } else if (rule instanceof Map<?, ?> fields && fields.keySet().equals(Set.of("lua"))
                        && fields.get("lua") instanceof Map<?, ?> lua
                        && lua.keySet().equals(Set.of("supportedHooks", "retiredHooks"))) {
                    if (category.endsWith(".yml") || category.endsWith(".yaml"))
                        throw new IOException("A Lua retirement rule requires a script directory: " + category);
                    Set<String> supported = readNames(lua.get("supportedHooks"), "supportedHooks", "on_[a-z_]+");
                    Set<String> retired = readNames(lua.get("retiredHooks"), "retiredHooks", "on_[a-z_]+");
                    if (supported.stream().anyMatch(retired::contains))
                        throw new IOException("Supported and retired Lua hooks must not overlap: " + category);
                    selected.add(new LuaScriptRule(supported, retired));
                } else if (rule instanceof Map<?, ?> fields && fields.keySet().equals(Set.of("files", "sha256"))) {
                    String pattern = category.endsWith(".yml") || category.endsWith(".yaml")
                            ? java.util.regex.Pattern.quote(category.toLowerCase(Locale.ROOT)) : "[a-z0-9_-]+\\.lua";
                    selected.add(new SourceRule(readNames(fields.get("files"), "files", pattern),
                            readNames(fields.get("sha256"), "sha256", "[0-9a-f]{64}")));
                } else throw new IOException("Invalid outdated configuration rule in " + category);
            }
            result.put(category, Set.copyOf(selected));
        }
        return Map.copyOf(result);
    }

    private static Object readValue(Object value) throws IOException {
        if (value instanceof String text && !text.isBlank()) return text;
        if (value instanceof Integer || value instanceof Long) return value;
        // A decimal matches by numeric value, as whole numbers do: 0.2 matches 0.20, 2.0 matches 2.
        if (value instanceof Double decimal && Double.isFinite(decimal)) return value;
        if (value instanceof List<?> entries && !entries.isEmpty()) {
            List<String> values = new ArrayList<>(entries.size());
            for (Object entry : entries) {
                if (!(entry instanceof String text) || text.isBlank())
                    throw new IOException("An outdated configuration value list requires nonblank strings");
                values.add(text);
            }
            return List.copyOf(values);
        }
        throw new IOException("An outdated configuration value must be a nonblank string, a finite number or a nonempty string list");
    }

    /** A stale key's value as YAML loads it: a string, a boolean, a finite number or a string list. */
    private static Object readKeyValue(Object value) throws IOException {
        if (value instanceof Boolean) return value;
        return readValue(value);
    }

    private static Set<String> readNames(Object value, String field, String pattern) throws IOException {
        if (!(value instanceof List<?> entries) || entries.isEmpty())
            throw new IOException("An outdated configuration rule requires nonempty " + field);
        Set<String> names = new LinkedHashSet<>();
        for (Object entry : entries) {
            if (!(entry instanceof String name) || !name.matches(pattern))
                throw new IOException("Invalid outdated configuration " + field + " entry: " + entry);
            names.add(name);
        }
        return Set.copyOf(names);
    }

    /** Package-private filesystem seam also used by focused upgrade tests. */
    static List<Path> archive(Path dataDirectory, Path archiveDirectory,
                              Map<String, Set<Rule>> rules) throws IOException {
        return archive(dataDirectory, archiveDirectory, rules, warning -> { });
    }

    /**
     * Files are never archived through a link (symlink or junction). A linked content root, category, folder or file
     * is skipped with a warning and keeps its files where they are, as before these rules existed; servers do link
     * shared content folders in. A path that turns into a link between classification and its move still aborts.
     */
    static List<Path> archive(Path dataDirectory, Path archiveDirectory,
                              Map<String, Set<Rule>> rules, Consumer<String> warn) throws IOException {
        Path data = dataDirectory.toAbsolutePath().normalize();
        Path storage = archiveDirectory.toAbsolutePath().normalize();
        if (storage.startsWith(data)) throw new IOException("Archive storage must be outside the content root");
        if (!Files.exists(data, LinkOption.NOFOLLOW_LINKS) || rules.isEmpty()) return List.of();
        // Only reuse path checks within this classification pass. Before moving a
        // retired file, validate its path and contents again against the live filesystem.
        Set<Path> inspectedPaths = new HashSet<>();
        Path linkedRoot = linkedPath(data, inspectedPaths);
        if (linkedRoot != null) {
            warn.accept("Skipped the outdated file check for " + data + " because " + linkedRoot
                    + " is a link (symlink or junction). No file in it was archived or replaced.");
            return List.of();
        }
        Yaml parser = newParser();
        Map<Path, byte[]> matches = new LinkedHashMap<>();
        // Finish classification before any move. Invalid applicable YAML aborts the batch;
        // unclassifiable Lua stays in place for the script loader's normal diagnostics.
        for (var rule : rules.entrySet()) {
            // Stale key rules edit files in place afterwards and never select a file for archival.
            if (rule.getValue().stream().allMatch(StaleKeyRule.class::isInstance)) continue;
            Path category = data.resolve(rule.getKey()).normalize();
            if (!category.startsWith(data) || category.equals(data)) throw new IOException("Invalid content category");
            if (!Files.exists(category, LinkOption.NOFOLLOW_LINKS)) continue;
            if (skipLinked(category, inspectedPaths, warn)) continue;
            if ((rule.getKey().endsWith(".yml") || rule.getKey().endsWith(".yaml"))
                    && !Files.isRegularFile(category, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Not a regular YAML file: " + category);
            List<LuaScriptRule> luaRules = rule.getValue().stream().filter(LuaScriptRule.class::isInstance)
                    .map(LuaScriptRule.class::cast).toList();
            List<SourceRule> sourceRules = rule.getValue().stream().filter(SourceRule.class::isInstance)
                    .map(SourceRule.class::cast).toList();
            List<Rule> yamlRules = rule.getValue().stream()
                    .filter(selected -> !(selected instanceof LuaScriptRule) && !(selected instanceof StaleKeyRule)).toList();
            for (Path path : listFiles(category, inspectedPaths, warn)) {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean lua = name.endsWith(".lua")
                        && (!luaRules.isEmpty() || sourceRules.stream().anyMatch(selected -> selected.appliesTo(name)));
                boolean yaml = (name.endsWith(".yml") || name.endsWith(".yaml"))
                        && yamlRules.stream().anyMatch(selected -> selected.appliesTo(name));
                if (!lua && !yaml) continue;
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a regular configuration file: " + path);
                byte[] original;
                try (InputStream input = Files.newInputStream(path)) {
                    original = readBounded(input);
                } catch (IOException unreadable) {
                    if (lua) continue;
                    throw unreadable;
                }
                // Classify actual parsed definitions, never comments or text fragments.
                if (lua) {
                    if (sourceRules.stream().anyMatch(selected -> selected.matchesSource(name, original))
                            || luaRules.stream().anyMatch(selected -> selected.matchesScript(path, original)))
                        matches.put(path, original);
                } else if (matchesYaml(name, original, yamlRules, parser)) {
                    matches.put(path, original);
                }
            }
        }
        if (matches.isEmpty()) return List.of();
        Path linkedStorage = linkedPath(storage, new HashSet<>());
        if (linkedStorage != null) {
            warn.accept("Did not archive " + matches.size() + " outdated file(s) from " + data + " because the archive folder "
                    + linkedStorage + " is a link (symlink or junction). They were left in place.");
            return List.of();
        }
        requireNoLinks(storage);
        Files.createDirectories(storage);
        requireNoLinks(storage);
        Path owner = storage.resolve(data.getFileName());
        requireNoLinks(owner);
        Files.createDirectories(owner);
        Path batch = owner.resolve(Instant.now().toString().replace(':', '-') + "-" + UUID.randomUUID());
        Files.createDirectory(batch);
        List<Path> archived = new ArrayList<>();
        for (var entry : matches.entrySet()) {
            Path source = entry.getKey();
            requireNoLinks(source);
            byte[] current;
            try (InputStream input = Files.newInputStream(source)) { current = readBounded(input); }
            if (!Arrays.equals(entry.getValue(), current)) throw new IOException("Configuration changed during archival: " + source);
            Path destination = batch.resolve(data.relativize(source));
            requireNoLinks(destination);
            Files.createDirectories(destination.getParent());
            requireNoLinks(destination);
            // No REPLACE_EXISTING: earlier archives and collisions must never be overwritten.
            Files.move(source, destination);
            archived.add(destination);
        }
        return List.copyOf(archived);
    }

    /** Every regular file under a category, sorted. A symlink is never followed and a junction is not entered. */
    private static List<Path> listFiles(Path category, Set<Path> inspectedPaths, Consumer<String> warn) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(category, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                return skipLinked(directory, inspectedPaths, warn) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!skipLinked(file, inspectedPaths, warn)) files.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    /**
     * Removes or replaces stale keys in place while they hold a value a release shipped. A key with any other value,
     * and every other key, stays as it is. The file is loaded and saved the way the plugin's own config loaders do
     * (Bukkit YAML, comments kept), and written only when a key changed. A file that does not parse, is not UTF-8,
     * sits behind a link or changes while it is checked is left alone for the normal loader.
     *
     * @return one line per file changed, naming the file and its keys
     */
    static List<String> retireKeys(Path dataDirectory, Map<String, Set<Rule>> rules, Consumer<String> warn) throws IOException {
        Path data = dataDirectory.toAbsolutePath().normalize();
        if (!Files.exists(data, LinkOption.NOFOLLOW_LINKS) || linkedPath(data, new HashSet<>()) != null) return List.of();
        Set<Path> inspectedPaths = new HashSet<>();
        List<String> changes = new ArrayList<>();
        for (var rule : rules.entrySet()) {
            List<StaleKeyRule> keyRules = rule.getValue().stream().filter(StaleKeyRule.class::isInstance)
                    .map(StaleKeyRule.class::cast).toList();
            if (keyRules.isEmpty()) continue;
            Path category = data.resolve(rule.getKey()).normalize();
            if (!category.startsWith(data) || category.equals(data)) throw new IOException("Invalid content category");
            if (!Files.exists(category, LinkOption.NOFOLLOW_LINKS) || skipLinked(category, inspectedPaths, warn)) continue;
            for (Path path : listFiles(category, inspectedPaths, warn)) {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                List<StaleKeyRule> applicable = keyRules.stream().filter(selected -> selected.appliesTo(name)).toList();
                if (applicable.isEmpty() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    String change = retireKeys(data, path, applicable, warn);
                    if (change != null) changes.add(change);
                } catch (IOException | UncheckedIOException failure) {
                    // An unreadable or unwritable file keeps its stale keys; they are not read, so nothing breaks.
                    warn.accept("Could not remove unused default keys from " + path + ": " + failure.getMessage());
                }
            }
        }
        return List.copyOf(changes);
    }

    private static String retireKeys(Path data, Path path, List<StaleKeyRule> rules, Consumer<String> warn) throws IOException {
        byte[] original;
        try (InputStream input = Files.newInputStream(path)) {
            original = readBounded(input);
        }
        org.bukkit.configuration.file.YamlConfiguration configuration = new org.bukkit.configuration.file.YamlConfiguration();
        try {
            configuration.loadFromString(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(original)).toString());
        } catch (CharacterCodingException | org.bukkit.configuration.InvalidConfigurationException | RuntimeException unreadable) {
            return null;
        }
        List<String> removed = new ArrayList<>();
        List<String> replaced = new ArrayList<>();
        for (StaleKeyRule rule : rules) {
            if (!rule.holdsShippedValue(configuration)) continue;
            configuration.set(rule.path(), rule.newValue());
            (rule.newValue() == null ? removed : replaced).add(rule.path());
        }
        if (removed.isEmpty() && replaced.isEmpty()) return null;
        String contents = configuration.saveToString();
        byte[] current;
        try (InputStream input = Files.newInputStream(path)) {
            current = readBounded(input);
        }
        if (!Arrays.equals(original, current) || linkedPath(path, new HashSet<>()) != null) {
            warn.accept("Left " + path + " unchanged: it changed while its stale keys were checked.");
            return null;
        }
        ConfigurationEngine.fileSaverSerialized(contents, path.toFile());
        String file = data.relativize(path).toString().replace('\\', '/');
        removed.sort(null);
        replaced.sort(null);
        StringBuilder line = new StringBuilder();
        if (!removed.isEmpty()) line.append("Removed unused default key(s) ").append(String.join(", ", removed));
        if (!replaced.isEmpty()) line.append(removed.isEmpty() ? "Updated old default value(s) of " : "; updated old default value(s) of ")
                .append(String.join(", ", replaced));
        return line.append(" in ").append(file).append(". Edited values are never changed.").toString();
    }

    private static boolean matchesYaml(String name, byte[] source, List<Rule> rules, Yaml parser) throws IOException {
        Map<?, ?> yaml = readMapping(source, parser);
        return rules.stream().anyMatch(rule -> rule instanceof SourceRule exact
                ? exact.matchesSource(name, source) : rule.matches(name, yaml));
    }

    public static boolean isArchivePath(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        for (int index = 1; index < absolute.getNameCount(); index++)
            if (absolute.getName(index).toString().equalsIgnoreCase(DIRECTORY)
                    && absolute.getName(index - 1).toString().equalsIgnoreCase("MagmaCore")) return true;
        return false;
    }

    private static void requireNoLinks(Path path) throws IOException {
        requireNoLinks(path, new HashSet<>());
    }

    private static void requireNoLinks(Path path, Set<Path> inspectedPaths) throws IOException {
        Path linked = linkedPath(path, inspectedPaths);
        if (linked != null) throw new IOException("Refusing linked or redirected archive/content path: " + linked);
    }

    /** Warns about and reports a path that is, or sits under, a link. */
    private static boolean skipLinked(Path path, Set<Path> inspectedPaths, Consumer<String> warn) throws IOException {
        Path linked = linkedPath(path, inspectedPaths);
        if (linked == null) return false;
        warn.accept("Skipped " + linked + " while checking for outdated files: it is a link (symlink or junction), so "
                + "nothing in it is archived or replaced. Update files there by hand.");
        return true;
    }

    /** The path itself or the nearest ancestor that is a symlink or resolves elsewhere (a junction); null if none. */
    private static Path linkedPath(Path path, Set<Path> inspectedPaths) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        for (Path parent = absolute; parent != null; parent = parent.getParent()) {
            if (inspectedPaths.contains(parent)) break;
            if (Files.isSymbolicLink(parent)) return parent;
            if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)
                    && !parent.toRealPath().equals(parent))
                return parent;
            inspectedPaths.add(parent);
        }
        return null;
    }

    private static byte[] readBounded(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_SOURCE_BYTES + 1);
        if (bytes.length > MAX_SOURCE_BYTES) throw new IOException("Configuration exceeds the archival inspection limit");
        return bytes;
    }

    private static Map<?, ?> readMapping(byte[] bytes) throws IOException {
        return readMapping(bytes, newParser());
    }

    private static Yaml newParser() {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setCodePointLimit(MAX_SOURCE_BYTES);
        return new Yaml(new SafeConstructor(options));
    }

    private static Map<?, ?> readMapping(byte[] bytes, Yaml parser) throws IOException {
        try {
            Object value = parser.load(new String(bytes, StandardCharsets.UTF_8));
            if (value == null) return Map.of();
            if (!(value instanceof Map<?, ?> mapping)) throw new IOException("Configuration must be a YAML mapping");
            return mapping;
        } catch (RuntimeException failure) {
            throw new IOException("Cannot inspect YAML for retired keys", failure);
        }
    }
}
