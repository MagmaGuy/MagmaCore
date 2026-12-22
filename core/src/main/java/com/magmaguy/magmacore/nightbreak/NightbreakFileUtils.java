package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.util.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class NightbreakFileUtils {
    /** Beside the content folders, so no plugin loads what is kept in it. */
    private static final String REPLACED_FOLDER = "replaced_content";

    private NightbreakFileUtils() {
    }

    public static List<File> collectRootEntries(File rootFolder, String folderName, List<String> filePrefixes) {
        if (!isUsableDirectory(rootFolder)) return List.of();

        Set<File> matches = new LinkedHashSet<>();
        if (folderName != null && !folderName.isEmpty()) {
            File packageFolder = new File(rootFolder, folderName);
            if (packageFolder.exists()) {
                matches.add(packageFolder);
            }
        }

        File[] children = rootFolder.listFiles();
        if (children == null) return new ArrayList<>(matches);
        for (File child : children) {
            if (matchesPrefix(child, filePrefixes)) {
                matches.add(child);
            }
        }
        return new ArrayList<>(matches);
    }

    public static List<File> collectRecursiveFiles(File rootFolder, List<String> filePrefixes) {
        if (!isUsableDirectory(rootFolder)) return List.of();
        Set<File> matches = new LinkedHashSet<>();
        collectRecursiveFiles(rootFolder, filePrefixes, matches);
        return new ArrayList<>(matches);
    }

    /** Moves each entry into the target folder. A different one already there is kept in {@code replaced_content}. */
    public static void moveEntriesFlat(List<File> sources, File targetRoot) {
        if (sources == null || sources.isEmpty()) return;
        if (!targetRoot.exists()) targetRoot.mkdirs();
        for (File source : sources) {
            File target = new File(targetRoot, source.getName());
            try {
                moveKeepingReplaced(source.toPath(), target.toPath(), targetRoot.toPath());
            } catch (IOException e) {
                throw new RuntimeException("Failed to move content from " + source + " to " + target, e);
            }
        }
    }

    /** As {@link #moveEntriesFlat}, keeping each entry's folders below the source root. */
    public static void moveEntriesPreservingRelativePaths(List<File> sources, File sourceRoot, File targetRoot) {
        if (sources == null || sources.isEmpty()) return;
        for (File source : sources) {
            Path relativePath = sourceRoot.toPath().relativize(source.toPath());
            File target = targetRoot.toPath().resolve(relativePath).toFile();
            try {
                Files.createDirectories(target.toPath().getParent());
                moveKeepingReplaced(source.toPath(), target.toPath(), targetRoot.toPath());
                pruneEmptyDirectories(source.getParentFile(), sourceRoot);
            } catch (IOException e) {
                throw new RuntimeException("Failed to move content from " + source + " to " + target, e);
            }
        }
    }

    /** An administrator may have edited either copy, so what the move would replace is set aside unless it is the same file. */
    private static void moveKeepingReplaced(Path source, Path target, Path targetRoot) throws IOException {
        if (!Files.exists(target) || Files.isRegularFile(source) && Files.isRegularFile(target)
                && Files.mismatch(source, target) == -1) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        Path root = targetRoot.toAbsolutePath().normalize();
        Path kept = root.resolveSibling(REPLACED_FOLDER).resolve(String.valueOf(System.currentTimeMillis()))
                .resolve(root.getFileName()).resolve(root.relativize(target.toAbsolutePath().normalize()));
        Files.createDirectories(kept.getParent());
        Files.move(target, kept);
        try {
            Files.move(source, target);
        } catch (IOException failure) {
            Files.move(kept, target);
            throw failure;
        }
        Logger.info("Replaced " + target + ". The previous version is now " + kept + ".");
    }

    private static void collectRecursiveFiles(File currentFolder, List<String> filePrefixes, Set<File> matches) {
        File[] children = currentFolder.listFiles();
        if (children == null) return;

        for (File child : children) {
            if (child.isDirectory()) {
                collectRecursiveFiles(child, filePrefixes, matches);
                continue;
            }
            if (matchesPrefix(child, filePrefixes)) {
                matches.add(child);
            }
        }
    }

    private static boolean matchesPrefix(File file, List<String> filePrefixes) {
        if (filePrefixes == null || filePrefixes.isEmpty()) return false;
        String name = file.getName().toLowerCase(Locale.ROOT);
        for (String prefix : filePrefixes) {
            if (prefix == null || prefix.isEmpty()) continue;
            if (name.startsWith(prefix.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean isUsableDirectory(File folder) {
        return folder != null && folder.exists() && folder.isDirectory();
    }

    private static void pruneEmptyDirectories(File current, File root) {
        while (current != null && !current.equals(root)) {
            File[] children = current.listFiles();
            if (children != null && children.length == 0) {
                current.delete();
                current = current.getParentFile();
            } else {
                return;
            }
        }
    }
}
