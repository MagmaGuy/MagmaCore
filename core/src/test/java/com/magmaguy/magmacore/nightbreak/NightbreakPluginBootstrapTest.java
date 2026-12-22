package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.command.AdvancedCommand;
import com.magmaguy.magmacore.command.CommandManager;
import com.magmaguy.magmacore.initialization.PluginInitializationProgressBar;
import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NightbreakPluginBootstrapTest {
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void provideScheduler() {
        // Registering the content commands schedules the daily automatic content download.
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
    }

    @AfterEach
    void clearSharedPluginState() {
        try {
            CommandManager.shutdown();
        } finally {
            bukkit.close();
        }
    }

    @Test
    void coordinatedStartupStaysQuietButFullAndInPlaceReloadsShowProgress(@TempDir Path temp) {
        var plugin = plugin("FreeMinecraftModels");
        when(plugin.getDataFolder()).thenReturn(temp.resolve("FreeMinecraftModels").toFile());
        var viewer = mock(Player.class);
        when(viewer.hasPermission("test.admin")).thenReturn(true);
        var other = mock(Player.class);
        var bar = mock(BossBar.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
        bukkit.when(Bukkit::getServicesManager).thenReturn(mock(ServicesManager.class));
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(viewer, other));
        bukkit.when(() -> Bukkit.createBossBar(anyString(), any(BarColor.class), any(BarStyle.class)))
                .thenReturn(bar);
        try (var dialogs = mockStatic(SetupDialogClicks.class);
             var handlers = mockStatic(HandlerList.class)) {
            try {
                NightbreakSetup.start(plugin);
                assertTrue(NightbreakSetup.participating());
                PluginInitializationProgressBar.start(plugin, "Models", "test.admin", 2);
                verify(bar, never()).addPlayer(any());

                NightbreakPluginBootstrap.setPendingReloadSender(plugin, viewer);
                PluginInitializationProgressBar.start(plugin, "Models", "test.admin", 2);
                PluginInitializationProgressBar.step(plugin, "Loading");
                verify(bar).addPlayer(viewer);
                verify(bar).setProgress(0.5);
                PluginInitializationProgressBar.complete(plugin);
                NightbreakPluginStateRegistry.clearPendingReloadSender(plugin);

                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
                NightbreakSetup.ready(plugin, spec(true));
                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(viewer, other));
                PluginInitializationProgressBar.start(plugin, "Models", "test.admin", 2);
                verify(bar, times(2)).addPlayer(viewer);
                verify(bar, never()).addPlayer(other);
                PluginInitializationProgressBar.complete(plugin);
                verify(bar, times(2)).removeAll();
            } finally {
                PluginInitializationProgressBar.complete(plugin);
                NightbreakPluginStateRegistry.clear(plugin);
                NightbreakSetup.stop(plugin);
            }
        }
    }

    @Test
    void explicitFirstTimeSetupActionRegistersInitializeWithoutPresetModes() {
        JavaPlugin plugin = plugin("CannonRTP");
        CommandManager commandManager = new CommandManager(plugin, "wc");

        NightbreakPluginBootstrap.registerStandardCommands(
                plugin,
                commandManager,
                spec(false),
                player -> { },
                player -> { },
                List::of,
                sender -> { });

        assertTrue(commandManager.commands.stream()
                .map(AdvancedCommand::getAliases)
                .anyMatch(aliases -> aliases.contains("initialize")));
    }

    @Test
    void simplifiedRegistrationDoesNotInventAnInitializeActionForPresetPlugins() {
        JavaPlugin plugin = plugin("PresetPlugin");
        CommandManager commandManager = new CommandManager(plugin, "wc");

        NightbreakPluginBootstrap.registerStandardCommands(
                plugin,
                commandManager,
                spec(true),
                player -> { },
                sender -> { });

        assertTrue(commandManager.commands.stream()
                .map(AdvancedCommand::getAliases)
                .noneMatch(aliases -> aliases.contains("initialize")));
    }

    @Test
    void explicitFirstTimeSetupRegistrationRejectsAMissingAction() {
        JavaPlugin plugin = plugin("BrokenPlugin");
        CommandManager commandManager = new CommandManager(plugin, "wc");

        assertThrows(NullPointerException.class, () ->
                NightbreakPluginBootstrap.registerStandardCommands(
                        plugin,
                        commandManager,
                        spec(false),
                        player -> { },
                        null,
                        List::of,
                        sender -> { }));
    }

    private static NightbreakPluginSpec spec(boolean hasPresetModes) {
        return new NightbreakPluginSpec(
                "Test Plugin",
                "wc",
                "test.admin",
                "test.setup",
                "test.initialize",
                "https://nightbreak.io/plugin/test/",
                "Reloaded.",
                true,
                hasPresetModes,
                true);
    }

    private static JavaPlugin plugin(String name) {
        JavaPlugin plugin = mock(JavaPlugin.class);
        PluginCommand command = mock(PluginCommand.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.getCommand("wc")).thenReturn(command);
        return plugin;
    }
}
