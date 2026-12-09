package com.magmaguy.magmacore.linkage;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Initializes every class of one adapter module against the server on the class path.
 *
 * <p>{@link AdapterLinkageCheck} reads constant pools, so it cannot see a member an adapter reaches by
 * reflection. The adapters resolve those in static initializers: field scans, method handles and
 * constructor shapes that differ between servers. Initializing each class runs them. One that finds
 * nothing on this server fails here, during the build, and not on the first use on a live server.
 * Minecraft 26.4 changed a packet constructor that only such a lookup named.
 *
 * <p>The server's registries are bootstrapped first, as its own tests do. No server is started, so a
 * class whose initializer needs a running server ({@code Bukkit.getServer()}) fails this check; resolve
 * such a value lazily.
 *
 * <p>usage: {@code AdapterInitializationCheck <jar> <module>}, with the jar and the server on the class
 * path<br>
 * exit: 0 every class initialized, 1 at least one did not, 2 the check could not run.
 */
public final class AdapterInitializationCheck {

    private AdapterInitializationCheck() {
    }

    public static void main(String[] args) {
        // The server's bootstrap points System.out at its own logger.
        PrintStream out = System.out;
        int exit;
        try {
            exit = run(args, out);
        } catch (Throwable failure) {
            out.println("MagmaCore adapter initialization check could not run: " + chain(failure));
            exit = 2;
        }
        out.flush();
        // Server classes leave non-daemon threads behind.
        Runtime.getRuntime().halt(exit);
    }

    private static int run(String[] args, PrintStream out) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("usage: AdapterInitializationCheck <jar> <module>");
        String module = args[1];
        String folder = "easyminecraftgoals/" + module + "/";
        List<String> names = new ArrayList<>();
        try (ZipFile archive = new ZipFile(args[0])) {
            for (ZipEntry entry : Collections.list(archive.entries())) {
                String name = entry.getName();
                if (name.contains(folder) && name.endsWith(".class")) {
                    names.add(name.substring(0, name.length() - ".class".length()).replace('/', '.'));
                }
            }
        }
        if (names.isEmpty()) throw new IllegalStateException("the jar holds no class of adapter module " + module);
        Collections.sort(names);

        ClassLoader loader = AdapterInitializationCheck.class.getClassLoader();
        Class.forName("net.minecraft.SharedConstants", true, loader).getMethod("tryDetectVersion").invoke(null);
        Class.forName("net.minecraft.server.Bootstrap", true, loader).getMethod("bootStrap").invoke(null);
        Object version = Class.forName("net.minecraft.SharedConstants", true, loader).getMethod("getCurrentVersion").invoke(null);
        String server = String.valueOf(Class.forName("net.minecraft.WorldVersion", false, loader).getMethod("name").invoke(version));

        Map<String, String> failed = new TreeMap<>();
        for (String name : names) {
            try {
                Class.forName(name, true, loader);
            } catch (Throwable failure) {
                failed.put(name.substring(name.indexOf(module)), chain(failure));
            }
        }
        if (failed.isEmpty()) {
            out.println("Adapter initialization OK for " + module + " on Minecraft " + server + ": " + names.size() + " classes");
            return 0;
        }
        out.println("MagmaCore adapter initialization check FAILED for " + module + " on Minecraft " + server + ": "
                + failed.size() + " of " + names.size() + " classes do not initialize. A reflective lookup that finds"
                + " nothing on this server is the usual cause.");
        failed.forEach((name, why) -> out.println("  " + name + ": " + why));
        return 1;
    }

    private static String chain(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.lang.reflect.InvocationTargetException && cause.getCause() != null) continue;
            if (text.length() > 0) text.append(" <- ");
            text.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage());
            StackTraceElement[] trace = cause.getStackTrace();
            if (trace.length > 0) text.append(" at ").append(trace[0]);
        }
        return text.toString();
    }
}
