package com.magmaguy.magmacore.command;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class NightbreakCommandUsageTest {
    @Test
    void theUsageNamesEverySubcommand() {
        var command = new NightbreakCommand(mock(JavaPlugin.class));
        for (String subcommand : new String[]{"setup", "later", "content", "updates", "new", "changelogs", "plugins", "settings",
                "notifications", "attention", "explore"}) {
            assertTrue(command.getUsage().matches(".*[\\[|]" + subcommand + "[\\]| ].*"), subcommand + " in " + command.getUsage());
            assertTrue(command.onTabComplete(new String[]{""}).contains(subcommand), subcommand + " in the completions");
        }
    }
}
