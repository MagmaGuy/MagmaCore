package com.magmaguy.magmacore.translations;

import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/** One plugin's language downloads, scoped to one enable/reload cycle. */
public final class TranslationDownloads implements AutoCloseable {
    private static final long MINUTE = 20L * 60;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private final TranslationHost host;
    private final URI base;
    private volatile boolean closed;
    private BukkitTask checks;
    private boolean installing;

    public TranslationDownloads(TranslationHost host, URI base) {
        this.host = host;
        this.base = base;
    }

    /** Only files installed by this downloader have an ETag sidecar, even when the server sent no ETag. */
    public void start(TranslationFile active) {
        if (active == null || !active.isWritable()) return;
        String name = active.getLanguageName();
        if (!TranslationLanguages.OFFICIAL.contains(name) || !Files.isRegularFile(path(name, ""))
                || !Files.isRegularFile(path(name, ".etag"))) return;
        Path pending = path(name, ".update");
        if (Files.exists(pending)) {
            try {
                active.mergePublished(validate(name, pending));
                Files.delete(pending);
            } catch (IOException failure) {
                host.warn().accept("Could not apply " + name + " translations: " + failure.getMessage());
            }
        }
        checks = Bukkit.getScheduler().runTaskTimerAsynchronously(host.plugin(), () -> fetch(name, null),
                MINUTE, 24 * 60 * MINUTE);
    }

    /** Starts a first install. Completion runs on the main thread unless a reload has superseded this request. */
    public void install(String name, Consumer<Boolean> completion) {
        if (!TranslationLanguages.OFFICIAL.contains(name)) throw new IllegalArgumentException("Unknown language");
        if (closed || installing) throw new IllegalStateException("Language downloads unavailable");
        installing = true;
        try {
            Bukkit.getScheduler().runTaskAsynchronously(host.plugin(), () -> fetch(name, completion));
        } catch (RuntimeException failure) {
            installing = false;
            host.warn().accept("Could not start language download: " + failure.getMessage());
            completion.accept(false);
        }
    }

    public boolean installing() {
        return installing;
    }

    private Path path(String name, String suffix) {
        return host.folder().resolve(name + ".csv" + suffix);
    }

    private void fetch(String name, Consumer<Boolean> completion) {
        boolean first = completion != null;
        boolean installed = false;
        Path temp = null;
        try {
            if (closed) return;
            Files.createDirectories(host.folder());
            Path etag = path(name, ".etag");
            String known = first ? "" : Files.readString(etag).trim();
            temp = Files.createTempFile(host.folder(), name, ".download");
            String tag = download(name, known, temp);
            if (closed || tag == null) return;
            var data = validate(name, temp);
            synchronized (this) {
                if (closed) return;
                if (first) {
                    // Never replace a file a server owner added while the download was running.
                    Files.move(temp, path(name, ""));
                    Files.deleteIfExists(path(name, ".update"));
                    TranslationCsvParser.write(data, host.folder().resolve(name + TranslationFile.TRANSLATIONS_DATA_SUFFIX));
                    installed = true;
                } else {
                    if (!Files.isRegularFile(path(name, ""))) return;
                    Files.move(temp, path(name, ".update"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    host.info().accept("Downloaded updated " + name + " translations. They apply on the next reload or restart.");
                }
                Files.writeString(etag, tag);
            }
        } catch (IOException | RuntimeException failure) {
            if (!closed) host.warn().accept("Could not download " + name + " translations: " + failure.getMessage());
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException failure) {
                    host.warn().accept("Could not remove " + temp.getFileName() + ": " + failure.getMessage());
                }
            }
            if (first) complete(completion, installed);
        }
    }

    private synchronized void complete(Consumer<Boolean> completion, boolean success) {
        if (closed || !host.plugin().isEnabled()) return;
        Bukkit.getScheduler().runTask(host.plugin(), () -> {
            installing = false;
            if (!closed) completion.accept(success);
        });
    }

    private String download(String name, String known, Path target) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) base.resolve(name + ".csv").toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(30_000);
            if (!known.isEmpty()) connection.setRequestProperty("If-None-Match", known);
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_MODIFIED && !known.isEmpty()) return null;
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + status);
            long expected = connection.getContentLengthLong();
            if (expected > MAX_BYTES) throw new IOException("Translation file too large");
            int total = 0;
            try (var in = connection.getInputStream(); var out = Files.newOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int count;
                while (!closed && (count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_BYTES) throw new IOException("Translation file too large");
                    out.write(buffer, 0, count);
                }
            }
            if (closed) return null;
            if (expected >= 0 && total != expected) throw new IOException("Truncated translation file");
            return Objects.toString(connection.getHeaderField("ETag"), "");
        } finally {
            connection.disconnect();
        }
    }

    private static TranslationCsvParser.TranslationData validate(String name, Path file) throws IOException {
        var data = TranslationCsvParser.parse(file);
        String code = TranslationFile.languageCode(name.toLowerCase(Locale.ROOT));
        if (!data.getLanguages().equals(List.of("en", code)) || data.getKeys().isEmpty())
            throw new IOException("Expected a nonempty key,en," + code + " file");
        for (String key : data.getKeys()) {
            if (data.get(key, "en") == null || data.get(key, code) == null)
                throw new IOException("Missing translation column for " + key);
        }
        return data;
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (checks != null) checks.cancel();
    }
}
