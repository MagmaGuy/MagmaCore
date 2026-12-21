package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonElement;
import com.magmaguy.magmacore.dialog.DialogClicks;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

final class SetupDialogClicks {
    private SetupDialogClicks() {}

    static boolean register(JavaPlugin plugin, Listener listener, DialogClicks.Handler<Boolean> handler) {
        return DialogClicks.register(plugin, listener, SetupPage.ACTION_PREFIX, Boolean.class,
                SetupDialogClicks::checkbox, handler);
    }

    static Boolean checkbox(JsonElement data, String key) {
        if (data == null || !data.isJsonObject()) return null;
        JsonElement value = data.getAsJsonObject().get(key);
        if (value == null || !value.isJsonPrimitive()) return null;
        var field = value.getAsJsonPrimitive();
        if (field.isBoolean()) return field.getAsBoolean();
        // CraftBukkit converts NBT bytes to JSON numbers.
        if (!field.isNumber()) return null;
        return switch (field.getAsString()) {
            case "1" -> true;
            case "0" -> false;
            default -> null;
        };
    }
}
