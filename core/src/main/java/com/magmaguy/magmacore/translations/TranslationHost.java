package com.magmaguy.magmacore.translations;

import com.magmaguy.magmacore.util.Logger;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * What the translation engine needs from the plugin that uses it.
 *
 * @param plugin          schedules the debounced CSV writes; null writes only on {@link Translations#shutdown()}, which
 *                        is how tests run the engine without a server
 * @param folder          the plugin's {@code translations} folder
 * @param languageCommand the command server owners run to pick a language, such as {@code /etd language}, named in the
 *                        console advice
 * @param info            console information
 * @param warn            console warnings
 */
public record TranslationHost(Plugin plugin, Path folder, String languageCommand,
                              Consumer<String> info, Consumer<String> warn) {

    /** The usual host: {@code <data folder>/translations}, with MagmaCore's console logger. */
    public static TranslationHost of(Plugin plugin, String languageCommand) {
        return new TranslationHost(plugin, plugin.getDataFolder().toPath().resolve("translations"), languageCommand,
                Logger::info, Logger::warn);
    }
}
