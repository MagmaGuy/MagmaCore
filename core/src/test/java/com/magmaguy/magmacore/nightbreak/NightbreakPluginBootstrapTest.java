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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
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
    void startupUsesNightbreakAndFullAndInPlaceReloadsKeepTheirOwnBars(@TempDir Path temp) {
        var plugin = plugin("FreeMinecraftModels");
        when(plugin.getDataFolder()).thenReturn(temp.resolve("FreeMinecraftModels").toFile());
        var viewer = mock(Player.class);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.hasPermission("test.admin")).thenReturn(true);
        var other = mock(Player.class);
        var bar = mock(BossBar.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
        when(Bukkit.getPluginManager().getPlugins()).thenReturn(new Plugin[]{plugin});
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
                PluginInitializationProgressBar.step(plugin, "Building models");
                verify(bar).addPlayer(viewer);
                verify(bar).setTitle(contains("Nightbreak"));
                verify(bar).setProgress(1.0 / 3);
                PluginInitializationProgressBar.complete(plugin);

                NightbreakPluginBootstrap.setPendingReloadSender(plugin, viewer);
                PluginInitializationProgressBar.start(plugin, "Models", "test.admin", 2);
                PluginInitializationProgressBar.step(plugin, "Loading");
                verify(bar, times(2)).addPlayer(viewer);
                verify(bar).setProgress(0.5);
                PluginInitializationProgressBar.complete(plugin);
                NightbreakPluginStateRegistry.clearPendingReloadSender(plugin);

                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
                NightbreakSetup.ready(plugin, spec(true));
                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(viewer, other));
                PluginInitializationProgressBar.start(plugin, "Models", "test.admin", 2);
                verify(bar, times(3)).addPlayer(viewer);
                verify(bar, never()).addPlayer(other);
                PluginInitializationProgressBar.complete(plugin);
                verify(bar, times(3)).removeAll();
            } finally {
                PluginInitializationProgressBar.complete(plugin);
                NightbreakPluginStateRegistry.clear(plugin);
                NightbreakSetup.stop(plugin);
            }
        }
    }

    @Test
    void loadingPeersShareOneBarAcrossJoinsAndPresenterShutdown(@TempDir Path temp) {
        var models = plugin("FreeMinecraftModels");
        when(models.isEnabled()).thenReturn(true);
        when(models.getDataFolder()).thenReturn(temp.resolve("FreeMinecraftModels").toFile());
        var services = mock(ServicesManager.class);
        bukkit.when(Bukkit::getServicesManager).thenReturn(services);
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
        when(Bukkit.getPluginManager().getPlugins()).thenReturn(new Plugin[]{models});
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
        var admin = mock(Player.class);
        when(admin.getUniqueId()).thenReturn(UUID.randomUUID());
        when(admin.isOp()).thenReturn(true);
        when(admin.hasPermission("models.admin")).thenReturn(true);
        var limited = mock(Player.class);
        when(limited.getUniqueId()).thenReturn(UUID.randomUUID());
        when(limited.hasPermission("models.admin")).thenReturn(true);
        var adminBar = mock(BossBar.class);
        var limitedBar = mock(BossBar.class);
        var reconnectBar = mock(BossBar.class);
        bukkit.when(() -> Bukkit.createBossBar(anyString(), any(BarColor.class), any(BarStyle.class)))
                .thenReturn(adminBar, limitedBar, reconnectBar);
        try (var dialogs = mockStatic(SetupDialogClicks.class);
             var handlers = mockStatic(HandlerList.class)) {
            var packs = new NightbreakStartupProgress("resourcepackmanager");
            try {
                NightbreakSetup.start(models);
                var registered = ArgumentCaptor.forClass(NightbreakSetup.class);
                verify(services).register(eq(NightbreakSetup.class), registered.capture(), eq(models), eq(ServicePriority.Normal));
                var provider = new RegisteredServiceProvider<>(NightbreakSetup.class, registered.getValue(), ServicePriority.Normal, models);
                when(services.getRegistrations(models)).thenReturn(List.of(provider));
                PluginInitializationProgressBar.start(models, "Models", "models.admin", 3);
                PluginInitializationProgressBar.step(models, "Read models");
                packs.start("Packs", null, 1);
                packs.update("Waiting for Models", 0);
                var first = NightbreakSetup.startupProgress(models);
                assertSame(first.presenter(), packs.presenter());
                assertTrue(NightbreakSetup.peers().isEmpty());

                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(admin, limited));
                var join = mock(PlayerJoinEvent.class);
                when(join.getPlayer()).thenReturn(admin);
                registered.getValue().join(join);
                packs.join(admin);
                packs.join(limited);
                first.join(limited);
                verify(adminBar).addPlayer(admin);
                verify(limitedBar).addPlayer(limited);
                verify(adminBar).setProgress(0.125);
                verify(limitedBar).setProgress(0.25);
                PluginInitializationProgressBar.status(models, "Bake models");
                verify(adminBar).setTitle(contains("0/2 ▸ §eModels §7· §fBake models"));
                verify(limitedBar).setTitle(contains("0/1 ▸ §eModels §7· §fBake models"));

                var quit = mock(PlayerQuitEvent.class);
                when(quit.getPlayer()).thenReturn(admin);
                registered.getValue().quit(quit);
                packs.quit(admin);
                verify(adminBar).removeAll();
                registered.getValue().join(join);
                verify(reconnectBar).addPlayer(admin);
                verify(reconnectBar).setProgress(0.125);
                NightbreakSetup.stop(models);
                PluginInitializationProgressBar.complete(models);
                assertNull(first.presenter());
                verify(limitedBar).removeAll();
                verify(reconnectBar).setProgress(0.5);
                verify(reconnectBar).setTitle(contains("1/2 ▸ §ePacks"));
                packs.update("Sending pack", 2);
                verify(reconnectBar).setProgress(0.75);
                verify(reconnectBar, never()).removeAll();
                packs.complete();
                verify(reconnectBar).removeAll();
                assertNull(packs.presenter());
                bukkit.verify(() -> Bukkit.createBossBar(anyString(), any(BarColor.class), any(BarStyle.class)), times(3));
            } finally {
                packs.complete();
                PluginInitializationProgressBar.complete(models);
                NightbreakSetup.stop(models);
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
