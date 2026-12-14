package com.magmaguy.magmacore.scripting;

import java.nio.file.Path;

/**
 * Plugins implement this to tell the Lua engine where their scripts live.
 */
public interface ScriptProvider {
    String getNamespace();
    Path getScriptDirectory();
    ScriptHook resolveHook(String key);

    /** Optional in-memory translation of display literals before validation. Never changes the source file. */
    default String localizeSource(String source, String fileName) {
        return source;
    }
}
