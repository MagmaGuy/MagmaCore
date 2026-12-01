package com.magmaguy.magmacore.scripting;

import com.magmaguy.magmacore.MagmaCore;
import com.magmaguy.magmacore.command.AdvancedCommand;
import com.magmaguy.magmacore.command.CommandData;
import com.magmaguy.magmacore.command.ScriptPlayerDataCommands;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataHolder;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.Varargs;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ScriptPlayerDataTest {
    private static final long DAY = 86_400_000L;
    private static final NamespacedKey SPACE = new NamespacedKey("scriptdata", "script_player_data");
    private static final NamespacedKey CLEARS = new NamespacedKey("scriptdata", "script_player_data_clears");

    private ServerMock server;
    private PluginMock plugin;
    private WorldMock world;
    private long now = 1_800_000_000_000L;

    @BeforeEach
    void startServer() throws ReflectiveOperationException {
        resetMagmaCore();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        plugin = MockBukkit.createMockPlugin("ScriptData");
        MagmaCore.createInstance(plugin);
        ScriptPlayerData.clock = () -> now;
        ScriptPlayerData.setGeneration(1);
        ScriptPlayerData.enable(plugin);
    }

    @AfterEach
    void stopServer() throws ReflectiveOperationException {
        ScriptPlayerData.clock = System::currentTimeMillis;
        ScriptPlayerData.setGeneration(1);
        try {
            MagmaCore.shutdown(plugin);
        } catch (Throwable ignored) {
            // Teardown must reach unmock.
        }
        resetMagmaCore();
        if (MockBukkit.isMocked()) MockBukkit.unmock();
    }

    private static void resetMagmaCore() throws ReflectiveOperationException {
        Field instance = MagmaCore.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    /** Each call is a separate Lua instance, as each NPC script and boss power is. */
    private Varargs lua(String code) {
        Globals globals = LuaEnvironmentFactory.createGlobals();
        return globals.load(code).invoke();
    }

    private static String id(Player player) {
        return "'" + player.getUniqueId() + "'";
    }

    private static boolean hasSpace(PersistentDataHolder holder) {
        return holder.getPersistentDataContainer().has(SPACE, PersistentDataType.TAG_CONTAINER);
    }

    /** Stored entries, dead ones included: what the player's file would carry. */
    private static int storedEntries(Player player) {
        PersistentDataContainer space = player.getPersistentDataContainer().get(SPACE, PersistentDataType.TAG_CONTAINER);
        return space == null ? 0 : space.getKeys().size() - 1;
    }

    @Test
    void aValueSetByOneScriptIsReadByAnother() {
        PlayerMock alex = server.addPlayer("Alex");

        assertTrue(lua("return em.player_data.set(" + id(alex) + ", 'ag_xmas_culprit', 3)").arg1().toboolean());

        assertEquals(3, lua("return em.player_data.get({uuid = " + id(alex) + "}, 'ag_xmas_culprit')").arg1().toint());
        assertEquals("3", lua("return tostring(em.player_data.get(" + id(alex) + ", 'ag_xmas_culprit'))")
                .arg1().tojstring(), "a whole number reads back as one");
    }

    @Test
    void stringsBooleansAndFractionsKeepTheirType() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("em.player_data.set(" + id(alex) + ", 'name', 'Jingle')"
                + " em.player_data.set(" + id(alex) + ", 'solved', false)"
                + " em.player_data.set(" + id(alex) + ", 'ratio', 0.25)"
                + " em.player_data.set(" + id(alex) + ", 'digits', '12')");

        Varargs read = lua("local d, p = em.player_data, " + id(alex)
                + " return d.get(p, 'name'), d.get(p, 'solved'), d.get(p, 'ratio'), type(d.get(p, 'digits'))");
        assertEquals("Jingle", read.arg(1).tojstring());
        assertTrue(read.arg(2).isboolean());
        assertFalse(read.arg(2).toboolean());
        assertEquals(0.25, read.arg(3).todouble());
        assertEquals("string", read.arg(4).tojstring(), "a numeric string stays a string");
    }

    @Test
    void removeAndNilDelete() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("em.player_data.set(" + id(alex) + ", 'a', 1) em.player_data.set(" + id(alex) + ", 'b', 2)");

        assertTrue(lua("return em.player_data.remove(" + id(alex) + ", 'a')").arg1().toboolean());
        assertFalse(lua("return em.player_data.remove(" + id(alex) + ", 'a')").arg1().toboolean());
        assertTrue(lua("return em.player_data.set(" + id(alex) + ", 'b', nil)").arg1().toboolean());

        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'a')").arg1().isnil());
        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'b')").arg1().isnil());
        assertFalse(hasSpace(alex), "the last key takes the container with it");
    }

    @Test
    void anEntryExpiresAfterItsLifetimeAndLeavesNothingBehind() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("em.player_data.set(" + id(alex) + ", 'k', 'v', 10)");

        now += 9_999;
        assertEquals("v", lua("return em.player_data.get(" + id(alex) + ", 'k')").arg1().tojstring());
        now += 1;
        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'k')").arg1().isnil());
        assertFalse(hasSpace(alex));
    }

    @Test
    void theDefaultLifetimeIsAWeekAndTheCeilingAMonth() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("em.player_data.set(" + id(alex) + ", 'week', 1)"
                + " em.player_data.set(" + id(alex) + ", 'month', 1, 30 * 86400)");

        now += 7 * DAY - 1;
        assertEquals(1, lua("return em.player_data.get(" + id(alex) + ", 'week')").arg1().toint());
        now += 1;
        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'week')").arg1().isnil());
        now += 23 * DAY - 1;
        assertEquals(1, lua("return em.player_data.get(" + id(alex) + ", 'month')").arg1().toint());
        now += 1;
        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'month')").arg1().isnil());

        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + id(alex) + ", 'k', 1, 30 * 86400 + 1)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + id(alex) + ", 'k', 1, 0)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + id(alex) + ", 'k', 1, 0/0)"));
    }

    @Test
    void aWriteRestartsTheLifetimeAndAReadDoesNot() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("em.player_data.set(" + id(alex) + ", 'written', 1, 100) em.player_data.set(" + id(alex) + ", 'read', 1, 100)");

        now += 60_000;
        lua("em.player_data.set(" + id(alex) + ", 'written', 2, 100) em.player_data.get(" + id(alex) + ", 'read')");
        now += 60_000;

        assertEquals(2, lua("return em.player_data.get(" + id(alex) + ", 'written')").arg1().toint());
        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'read')").arg1().isnil());
    }

    @Test
    void aFullSpaceRefusesNewKeysOnly() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("for i = 1, 64 do assert(em.player_data.set(" + id(alex) + ", 'k' .. i, i, 100)) end");

        Varargs refused = lua("return em.player_data.set(" + id(alex) + ", 'one_more', 1)");
        assertFalse(refused.arg1().toboolean());
        assertEquals("full", refused.arg(2).tojstring());
        assertTrue(lua("return em.player_data.get(" + id(alex) + ", 'one_more')").arg1().isnil());
        assertEquals(64, storedEntries(alex));

        assertTrue(lua("return em.player_data.set(" + id(alex) + ", 'k7', 'changed', 100)").arg1().toboolean(),
                "an existing key can still be rewritten");
        lua("em.player_data.remove(" + id(alex) + ", 'k1')");
        assertTrue(lua("return em.player_data.set(" + id(alex) + ", 'one_more', 1)").arg1().toboolean());

        now += 100_000;
        assertTrue(lua("return em.player_data.set(" + id(alex) + ", 'after_expiry', 1)").arg1().toboolean(),
                "expired keys do not count");
        assertEquals(2, storedEntries(alex), "the write dropped the 63 expired entries");
    }

    @Test
    void scriptBugsRaiseALuaError() {
        PlayerMock alex = server.addPlayer("Alex");
        String p = id(alex);

        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", 'Upper', 1)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", 'with space', 1)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", 'meta/generation', 1)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", '', 1)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", string.rep('k', 65), 1)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", 'k', {})"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", 'k', 1/0)"));
        assertThrows(LuaError.class, () -> lua("em.player_data.set(" + p + ", 'k', string.rep('x', 257))"));
        assertThrows(LuaError.class, () -> lua("em.player_data.get(" + p + ", 'Upper')"));

        assertTrue(lua("return em.player_data.set(" + p + ", string.rep('k', 64), string.rep('x', 256))")
                .arg1().toboolean(), "the limits themselves are accepted");
        assertEquals(1, storedEntries(alex), "a refused write stores nothing");
    }

    @Test
    void anOfflinePlayerReadsNilAndRefusesWrites() {
        String stranger = "'" + UUID.randomUUID() + "'";

        assertTrue(lua("return em.player_data.get(" + stranger + ", 'k')").arg1().isnil());
        Varargs refused = lua("return em.player_data.set(" + stranger + ", 'k', 1)");
        assertFalse(refused.arg1().toboolean());
        assertEquals("offline", refused.arg(2).tojstring());
        assertFalse(lua("return em.player_data.remove(" + stranger + ", 'k')").arg1().toboolean());
        assertTrue(lua("return em.player_data.get('not a uuid', 'k')").arg1().isnil());
    }

    @Test
    void timeNowIsTheRealClockInSeconds() {
        assertEquals(now / 1000, lua("return em.time.now()").arg1().tolong());
    }

    @Test
    void aJoinDeletesTheDeadDataOfAScriptNobodyRunsAnyMore() {
        PlayerMock alex = server.addPlayer("Alex");
        lua("em.player_data.set(" + id(alex) + ", 'ag_xmas_culprit', 3)");
        now += 7 * DAY;
        assertTrue(hasSpace(alex), "nothing has touched the expired entry yet");

        server.getPluginManager().callEvent(new PlayerJoinEvent(alex, "joined"));

        assertFalse(hasSpace(alex));
    }

    @Test
    void clearingAKeyForEveryoneReachesAPlayerWhoWasOffline() {
        PlayerMock alex = server.addPlayer("Alex");
        // Never added to the server: an offline player whose file still carries the data.
        PlayerMock bea = new PlayerMock(server, "Bea");
        for (Player player : List.of(alex, bea)) {
            ScriptPlayerData.set(player, "ag_xmas_culprit", 3.0, 1000);
            ScriptPlayerData.set(player, "other", "kept", 1000);
        }

        now += 5_000;
        assertTrue(ScriptPlayerData.clearForEveryone("ag_xmas_culprit"));

        assertEquals(1, storedEntries(alex), "an online player loses it at once");
        assertEquals(2, storedEntries(bea));
        now += 60_000;
        server.getPluginManager().callEvent(new PlayerJoinEvent(bea, "joined"));
        assertEquals(1, storedEntries(bea));
        assertNull(ScriptPlayerData.get(bea, "ag_xmas_culprit"));
        assertEquals("kept", ScriptPlayerData.get(bea, "other"));

        assertEquals(ScriptPlayerData.WriteResult.STORED, ScriptPlayerData.set(bea, "ag_xmas_culprit", 4.0, 1000));
        assertEquals(4.0, ScriptPlayerData.get(bea, "ag_xmas_culprit"), "a value written after the clear lives");
    }

    @Test
    void aWriteInTheSameMillisecondAsAClearSurvivesIt() {
        PlayerMock alex = server.addPlayer("Alex");
        ScriptPlayerData.set(alex, "k", "old", 1000);

        ScriptPlayerData.clearForEveryone("k");
        ScriptPlayerData.set(alex, "k", "new", 1000);

        assertEquals("new", ScriptPlayerData.get(alex, "k"));
    }

    @Test
    void aWipeKillsEveryKeyOfEveryPlayer() {
        PlayerMock alex = server.addPlayer("Alex");
        PlayerMock bea = new PlayerMock(server, "Bea");
        for (Player player : List.of(alex, bea))
            for (int index = 0; index < 10; index++) ScriptPlayerData.set(player, "k" + index, index, 1000);

        now += 1;
        assertTrue(ScriptPlayerData.wipe());

        assertFalse(hasSpace(alex));
        assertEquals(0, ScriptPlayerData.sweep(bea));
        assertFalse(hasSpace(bea));
    }

    @Test
    void clearRecordsAreDroppedOnceNothingTheyCoverCanExist() {
        ScriptPlayerData.clearForEveryone("old_event");
        now += 29 * DAY;
        ScriptPlayerData.clearForEveryone("newer_event");
        PersistentDataContainer clears = world.getPersistentDataContainer().get(CLEARS, PersistentDataType.TAG_CONTAINER);
        assertEquals(2, clears.getKeys().size());

        now += DAY;
        ScriptPlayerData.clearForEveryone("newest_event");
        clears = world.getPersistentDataContainer().get(CLEARS, PersistentDataType.TAG_CONTAINER);
        assertEquals(2, clears.getKeys().size(), "the 30-day-old record is gone");
        assertFalse(clears.has(new NamespacedKey("scriptdata", "old_event"), PersistentDataType.LONG));

        now += 30 * DAY;
        ScriptPlayerData.shutdown();
        ScriptPlayerData.enable(plugin);
        assertFalse(world.getPersistentDataContainer().has(CLEARS, PersistentDataType.TAG_CONTAINER),
                "enabling prunes, and the last record takes the container with it");
    }

    @Test
    void aNewGenerationDiscardsEverythingOlder() {
        PlayerMock alex = server.addPlayer("Alex");
        ScriptPlayerData.set(alex, "k", "old", 1000);

        ScriptPlayerData.setGeneration(2);

        assertNull(ScriptPlayerData.get(alex, "k"));
        assertFalse(hasSpace(alex));
        ScriptPlayerData.set(alex, "k", "new", 1000);
        assertEquals("new", ScriptPlayerData.get(alex, "k"));
    }

    @Test
    void anEntryWithALifetimeBeyondTheCeilingIsDead() {
        PlayerMock alex = server.addPlayer("Alex");
        ScriptPlayerData.set(alex, "k", "v", ScriptPlayerData.MAX_TTL_SECONDS);
        PersistentDataContainer space = alex.getPersistentDataContainer().get(SPACE, PersistentDataType.TAG_CONTAINER);
        NamespacedKey entryKey = new NamespacedKey("scriptdata", "k");
        PersistentDataContainer entry = space.get(entryKey, PersistentDataType.TAG_CONTAINER);
        entry.set(new NamespacedKey("scriptdata", "e"), PersistentDataType.LONG, now + 400 * DAY);
        space.set(entryKey, PersistentDataType.TAG_CONTAINER, entry);
        alex.getPersistentDataContainer().set(SPACE, PersistentDataType.TAG_CONTAINER, space);

        assertNull(ScriptPlayerData.get(alex, "k"));
        assertFalse(hasSpace(alex));
    }

    @Test
    void commandsClearOneKeyOnePlayerOneKeyForAllAndTheWholeSpace() {
        PlayerMock alex = server.addPlayer("Alex");
        PlayerMock bea = server.addPlayer("Bea");
        List<AdvancedCommand> commands = ScriptPlayerDataCommands.create("em", "elitemobs.playerdata");
        AdvancedCommand clear = commands.get(0), clearAll = commands.get(1), wipe = commands.get(2);
        for (Player player : List.of(alex, bea))
            for (String key : List.of("a", "b", "c")) ScriptPlayerData.set(player, key, 1, 1000);
        now += 1;

        run(clear, "playerdata", "clear", "Alex", "a");
        assertNull(ScriptPlayerData.get(alex, "a"));
        assertEquals(1.0, ScriptPlayerData.get(bea, "a"));

        run(clearAll, "playerdata", "clearall", "b");
        assertNull(ScriptPlayerData.get(alex, "b"));
        assertNull(ScriptPlayerData.get(bea, "b"));
        assertEquals(1.0, ScriptPlayerData.get(bea, "c"));

        run(clear, "playerdata", "clear", "Bea");
        assertFalse(hasSpace(bea));
        assertEquals(1.0, ScriptPlayerData.get(alex, "c"));

        run(clear, "playerdata", "clear", "Nobody", "c");
        run(clear, "playerdata", "clear", "Alex", "Not A Key");
        assertEquals(1.0, ScriptPlayerData.get(alex, "c"), "a refused command changes nothing");

        run(wipe, "playerdata", "wipe");
        assertFalse(hasSpace(alex));
    }

    private void run(AdvancedCommand command, String... args) {
        command.execute(new CommandData(server.getConsoleSender(), args, command));
    }

    // Leaks

    @Test
    void randomUseNeverStoresMoreThanTheCapAndEndsEmpty() {
        Random random = new Random(20261201);
        List<PlayerMock> players = List.of(server.addPlayer("Alex"), server.addPlayer("Bea"),
                server.addPlayer("Cid"), server.addPlayer("Dee"), server.addPlayer("Eli"));
        int most = 0;
        for (int operation = 0; operation < 20_000; operation++) {
            Player player = players.get(random.nextInt(players.size()));
            String key = "key_" + random.nextInt(200);
            switch (random.nextInt(10)) {
                case 0 -> ScriptPlayerData.remove(player, key);
                case 1, 2 -> ScriptPlayerData.get(player, key);
                case 3 -> {
                    if (random.nextInt(400) == 0) ScriptPlayerData.clearForEveryone(key);
                }
                default -> ScriptPlayerData.set(player, key, "x".repeat(random.nextInt(257)),
                        1 + random.nextInt(600));
            }
            now += random.nextInt(400);
            most = Math.max(most, storedEntries(player));
            assertTrue(storedEntries(player) <= ScriptPlayerData.MAX_KEYS, "stored entries after " + operation);
        }
        assertEquals(ScriptPlayerData.MAX_KEYS, most, "the run reached the cap, so the cap was exercised");

        now += 31 * DAY;
        for (PlayerMock player : players) {
            server.getPluginManager().callEvent(new PlayerJoinEvent(player, "joined"));
            assertFalse(hasSpace(player), player.getName() + " keeps nothing once everything expired");
            assertTrue(player.getPersistentDataContainer().getKeys().stream()
                    .noneMatch(key -> key.getNamespace().equals("scriptdata")));
        }
        ScriptPlayerData.shutdown();
        ScriptPlayerData.enable(plugin);
        assertFalse(world.getPersistentDataContainer().has(CLEARS, PersistentDataType.TAG_CONTAINER),
                "no clear record outlives the longest lifetime");
    }

    @Test
    void theJoinSweepIsRegisteredOnceHoweverOftenThePluginEnablesAndGoesOnShutdown() {
        for (int reload = 0; reload < 5; reload++) ScriptPlayerData.enable(plugin);
        assertEquals(1, joinSweeps());

        ScriptPlayerData.shutdown();
        assertEquals(0, joinSweeps());
        ScriptPlayerData.enable(plugin);
        assertEquals(1, joinSweeps());
    }

    private static long joinSweeps() {
        return java.util.Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
                .filter(registered -> registered.getListener().getClass().getName().contains("ScriptPlayerData"))
                .count();
    }

    @Test
    void theStoreKeepsNoCollectionThatCouldHoldPlayers() {
        for (Field field : ScriptPlayerData.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) continue;
            assertFalse(Map.class.isAssignableFrom(field.getType()) || Collection.class.isAssignableFrom(field.getType())
                    || Player.class.isAssignableFrom(field.getType()), field.getName() + " would retain players");
        }
    }
}
