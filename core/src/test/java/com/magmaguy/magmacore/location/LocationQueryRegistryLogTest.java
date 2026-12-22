package com.magmaguy.magmacore.location;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** A server without EliteMobs or a protection plugin is a normal server, so its console shows no warning. */
class LocationQueryRegistryLogTest {
    private final Logger logger = Logger.getAnonymousLogger();
    private final List<LogRecord> logged = new ArrayList<>();
    private final Location location = new Location(mock(World.class), 0, 64, 0);
    private PluginManager plugins;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void startServer() {
        LocationQueryRegistry.shutdown();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        plugins = mock(PluginManager.class);
        ServicesManager services = mock(ServicesManager.class);
        when(services.getRegistrations(any(Class.class))).thenReturn(List.of());
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        bukkit.when(Bukkit::getServicesManager).thenReturn(services);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
    }

    @AfterEach
    void stopServer() {
        LocationQueryRegistry.shutdown();
        bukkit.close();
    }

    private void enable(String name) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugins.getPlugin(name)).thenReturn(plugin);
    }

    private List<String> warnings() {
        return logged.stream().filter(record -> record.getLevel().intValue() >= Level.WARNING.intValue())
                .map(LogRecord::getMessage).toList();
    }

    @Test
    void aServerWithoutTheOptionalPluginsGetsNoWarning() {
        LocationQueryRegistry.initializeBuiltInProtectionProviders();
        assertFalse(LocationQueryRegistry.isInAnyDungeon(location));
        assertFalse(LocationQueryRegistry.isInAnyProtectedRegion(location));

        assertEquals(List.of(), warnings());
        assertTrue(logged.stream().noneMatch(record -> record.getMessage().contains("em.location")),
                "a plugin without Lua scripts must not mention their functions");
    }

    @Test
    void anEliteMobsThatNeverRegisteredItsDungeonsIsStillReportedOnce() {
        assertFalse(LocationQueryRegistry.isInAnyDungeon(location));
        enable("EliteMobs");
        assertFalse(LocationQueryRegistry.isInAnyDungeon(location));
        assertFalse(LocationQueryRegistry.isInAnyDungeon(location));

        assertEquals(1, warnings().size(), () -> warnings().toString());
        assertTrue(warnings().getFirst().contains("EliteMobs"));
    }
}
