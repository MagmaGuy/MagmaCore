package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.util.SpigotMessage;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.StringJoiner;

/** The optional login line. Each shortcut opens its own existing menu. */
final class SetupAlerts {
    private record Shortcut(String color, String label, String verb, String hint) {}

    private SetupAlerts() {}

    static void send(Player player, int issues, int packs, boolean changelogs) {
        var shortcuts = new ArrayList<Shortcut>(3);
        if (issues > 0) shortcuts.add(new Shortcut("§e", issues + (issues == 1 ? " setup issue" : " setup issues"),
                "attention", "Review your server configuration"));
        if (packs > 0) shortcuts.add(new Shortcut("§b", packs + (packs == 1 ? " new pack" : " new packs"),
                "new", "Explore new content"));
        if (changelogs) shortcuts.add(new Shortcut("§b", "Changelogs",
                "changelogs", "Read changelogs or turn off reminders permanently"));
        if (shortcuts.isEmpty()) return;

        if (SetupPage.inventoryClient(player)) {
            // Touch clients cannot run chat links. The hub exposes all three destinations.
            var labels = new StringJoiner(" §8· ");
            for (var shortcut : shortcuts) labels.add(shortcut.color + shortcut.label);
            String command = shortcuts.size() == 1 ? "/nb " + shortcuts.getFirst().verb : "/nb";
            player.sendMessage("§6Nightbreak §8· " + labels + " §a" + command);
            return;
        }

        var line = SpigotMessage.simpleMessage("§6Nightbreak §8·");
        for (var shortcut : shortcuts) {
            line.addExtra(" ");
            line.addExtra(SpigotMessage.commandHoverMessage(shortcut.color + "[" + shortcut.label + "]",
                    "§7" + shortcut.hint, "/nightbreak " + shortcut.verb));
        }
        player.spigot().sendMessage(line);
    }
}
