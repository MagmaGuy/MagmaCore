package com.magmaguy.magmacore.nightbreak;

import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.Plugin;

import java.util.Map;

/**
 * An explicit Back button can cross a command dispatch into another plugin's shaded copy.
 * Pass only JDK values, only for the synchronous open. A later typed command starts fresh.
 */
public record SetupNavigation(String label, boolean inventory, int depth, Runnable back, Runnable beforeLink) {
    private static final String KEY = "nightbreak.setup.navigation";
    private static final Runnable NO_OP = () -> {};

    public static SetupNavigation current(Player player) {
        for (var value : player.getMetadata(KEY)) {
            if (value.getOwningPlugin() == null || !value.getOwningPlugin().isEnabled()) continue;
            if (value.value() instanceof Map<?, ?> data && data.get("back") instanceof Runnable action
                    && data.get("label") instanceof String label && data.get("depth") instanceof Integer depth)
                return new SetupNavigation(label, Boolean.TRUE.equals(data.get("inventory")), depth, action,
                        data.get("beforeLink") instanceof Runnable save ? save : NO_OP);
        }
        return null;
    }

    public static SetupNavigation child(SetupNavigation parent, String label, boolean inventory, Runnable back) {
        return child(parent, label, inventory, back, NO_OP);
    }

    public static SetupNavigation child(SetupNavigation parent, String label, boolean inventory, Runnable back, Runnable beforeLink) {
        // A -> recommendations -> B -> recommendations -> A can repeat indefinitely.
        if (parent != null && parent.depth >= 12) return parent;
        return new SetupNavigation(label, inventory, parent == null ? 1 : parent.depth + 1, back, beforeLink);
    }

    public static void open(Plugin owner, Player player, SetupNavigation parent, Runnable open) {
        if (parent == null) {
            open.run();
            return;
        }
        var marker = new FixedMetadataValue(owner, Map.of("label", parent.label, "inventory", parent.inventory,
                "depth", parent.depth, "back", parent.back, "beforeLink", parent.beforeLink));
        player.setMetadata(KEY, marker);
        try {
            open.run();
        } finally {
            player.removeMetadata(KEY, owner);
        }
    }
}
