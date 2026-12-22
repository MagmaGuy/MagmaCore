package com.magmaguy.magmacore.scripting;

import com.magmaguy.magmacore.MagmaCore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.OneArgFunction;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** Zone hooks may create and remove zones while the instance is still going through its zones. */
class ScriptInstanceZoneHookTest {
    private final World world = mock(World.class);
    private final Map<Player, Location> players = new HashMap<>();
    private final List<String> reports = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<MagmaCore> magmaCore;

    @BeforeEach
    void startServer() {
        bukkit = mockStatic(Bukkit.class);
        magmaCore = mockStatic(MagmaCore.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        BukkitTask task = mock(BukkitTask.class);
        when(scheduler.runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong())).thenReturn(task);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(Bukkit::getLogger).thenReturn(java.util.logging.Logger.getLogger("ScriptInstanceZoneHookTest"));
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getName()).thenReturn("ZoneTest");
        MagmaCore core = mock(MagmaCore.class);
        when(core.getRequestingPlugin()).thenReturn(plugin);
        magmaCore.when(MagmaCore::getInstance).thenReturn(core);
        when(world.getPlayers()).thenAnswer(ignored -> new ArrayList<>(players.keySet()));
    }

    @AfterEach
    void stopServer() {
        magmaCore.close();
        bukkit.close();
    }

    private Player playerAt(double x) {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getLocation()).thenAnswer(ignored -> players.get(player).clone());
        bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
        players.put(player, new Location(world, x, 64, 0));
        return player;
    }

    private ScriptInstance started(String hooks) {
        String source = """
                local first, second
                return {
                  api_version = 1,
                  on_spawn = function(context)
                    first = context.zones:create_sphere(0, 64, 0, 5)
                    second = context.zones:create_sphere(0, 64, 0, 5)
                    context.zones:watch(first, function() end, function() end)
                    context.zones:watch(second, function() end, function() end)
                  end,
                  %s
                }
                """.formatted(hooks);
        ScriptInstance instance = new ScriptInstance(new ScriptDefinition("zones.lua", null, source, 0,
                Set.of(ScriptHook.ON_SPAWN, ScriptHook.ON_ZONE_ENTER, ScriptHook.ON_ZONE_LEAVE)), new Owner());
        instance.handleEvent(ScriptHook.ON_SPAWN, null, null, null);
        return instance;
    }

    @Test
    void anEnterHookMayCreateAZone() {
        ScriptInstance instance = started("""
                on_zone_enter = function(context)
                    context.owner.report('enter')
                    context.zones:create_sphere(100, 64, 100, 5)
                  end""");
        playerAt(0);

        instance.onTick();
        assertEquals(List.of("enter", "enter"), reports, "both zones report the player on the same tick");
        instance.onTick();
        assertEquals(2, reports.size());
        assertFalse(instance.isClosed());
    }

    @Test
    void anEnterHookMayRemoveAnotherZone() {
        ScriptInstance instance = started("""
                on_zone_enter = function(context)
                    context.owner.report('enter')
                    context.zones:unwatch(second)
                  end""");
        playerAt(0);

        instance.onTick();
        assertEquals(List.of("enter"), reports, "a removed zone reports nobody");
        instance.onTick();
        assertEquals(1, reports.size());
    }

    @Test
    void aLeaveHookMayRemoveItsOwnZone() {
        ScriptInstance instance = started("""
                on_zone_leave = function(context)
                    context.owner.report('leave')
                    context.zones:unwatch(first)
                    context.zones:unwatch(second)
                  end""");
        playerAt(0);
        playerAt(1);
        instance.onTick();
        players.replaceAll((player, ignored) -> new Location(world, 50, 64, 0));

        instance.onTick();
        assertEquals(List.of("leave"), reports, "a removed zone reports nobody else");
        assertFalse(instance.isClosed());
    }

    @Test
    void cuboidSizesReachThatFarFromTheCentreInEveryDirection() {
        ScriptInstance instance = new ScriptInstance(new ScriptDefinition("cuboid.lua", null, """
                return {
                  api_version = 1,
                  on_spawn = function(context)
                    context.zones:watch(context.zones:create_cuboid(0, 64, 0, 2, 3, 0), function() end)
                  end,
                  on_zone_enter = function(context) context.owner.report('enter') end
                }
                """, 0, Set.of(ScriptHook.ON_SPAWN, ScriptHook.ON_ZONE_ENTER)), new Owner());
        instance.handleEvent(ScriptHook.ON_SPAWN, null, null, null);
        Player player = playerAt(50);

        double[][] inside = {{2, 64, 0}, {-2, 64, 0}, {0, 67, 0}, {0, 61, 0}, {0, 64, 2}, {0, 64, -2}};
        double[][] outside = {{2.1, 64, 0}, {-2.1, 64, 0}, {0, 67.1, 0}, {0, 60.9, 0}, {0, 64, 2.1}, {0, 64, -2.1}};
        for (int index = 0; index < inside.length; index++) {
            players.put(player, new Location(world, outside[index][0], outside[index][1], outside[index][2]));
            instance.onTick();
            assertEquals(index, reports.size(), "outside " + index);
            players.put(player, new Location(world, inside[index][0], inside[index][1], inside[index][2]));
            instance.onTick();
            assertEquals(index + 1, reports.size(), "inside " + index);
        }
    }

    private final class Owner extends ScriptableEntity {
        @Override
        public LuaTable buildContextTable(ScriptInstance instance) {
            LuaTable table = new LuaTable();
            table.set("report", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue value) {
                    reports.add(value.tojstring());
                    return NIL;
                }
            });
            return table;
        }

        @Override
        public String getContextKey() {
            return "owner";
        }

        @Override
        public Set<ScriptHook> getSupportedHooks() {
            return Set.of(ScriptHook.ON_SPAWN, ScriptHook.ON_ZONE_ENTER, ScriptHook.ON_ZONE_LEAVE);
        }

        @Override
        public Entity getBukkitEntity() {
            return null;
        }

        @Override
        public Location getLocation() {
            return new Location(world, 0, 64, 0);
        }

        @Override
        public boolean isScriptOwnerActive() {
            return true;
        }
    }
}
