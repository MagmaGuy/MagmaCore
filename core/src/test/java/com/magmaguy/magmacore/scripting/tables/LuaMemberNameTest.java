package com.magmaguy.magmacore.scripting.tables;

import com.magmaguy.magmacore.scripting.LuaEnvironmentFactory;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Zombie;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A table filled with encoded member names is the table filled with plain ones, in everything a script can see. */
class LuaMemberNameTest {
    /** Reads a table every way a script can, changes it, and reads it again. */
    private static final String OBSERVE = """
            local t = ...
            local out = {}
            local function say(...)
              local parts = {}
              for i = 1, select('#', ...) do parts[i] = tostring((select(i, ...))) end
              out[#out + 1] = table.concat(parts, ' ')
            end
            local function walk(label)
              local n = 0
              for k, v in pairs(t) do n = n + 1; say(label, n, k, type(k), type(v), v) end
              say(label, 'count', n, 'length', #t)
            end
            walk('first')
            local keys = {}
            for k in pairs(t) do keys[#keys + 1] = k end
            for _, k in ipairs(keys) do say('next', k, (next(t, k)), rawequal(rawget(t, k), t[k])) end
            say('missing', t.nothing, rawget(t, 'nothing'), t[1], type(getmetatable(t)))
            say(pcall(function() t.nothing() end))
            say(pcall(function() t:nothing() end))
            say(pcall(function() return t.nothing.more end))
            say(pcall(t[keys[2]], t, 'colon'))
            say(pcall(t[keys[2]], 'dot'))
            t[keys[3]] = 'replaced'
            walk('replaced')
            for i = 1, #keys, 3 do t[keys[i]] = nil end
            walk('removed')
            for i = 1, 50 do t['added_' .. i] = i end
            for i = 1, 5 do t[i] = i end
            walk('added')
            for i = 1, 50, 2 do t['added_' .. i] = nil end
            rawset(t, keys[1], 'back')
            walk('back')
            while next(t) ~= nil do t[next(t)] = nil end
            walk('empty')
            return table.concat(out, '\\n')
            """;

    private interface Fill {
        void set(LuaTable table, String name, LuaValue value);
    }

    private static String observe(LuaTable table, List<String> names, Fill fill) {
        for (String name : names) fill.set(table, name, new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return LuaValue.valueOf(name + " got " + args.narg() + " " + args.arg(args.narg()));
            }
        });
        return LuaEnvironmentFactory.createGlobals().load(OBSERVE, "observe.lua").call(table).tojstring()
                .replaceAll("table: [0-9a-f]+", "table");
    }

    /** The members a real entity table has, then more, some of them set twice as the boss table does. */
    private static List<String> names(int extra) {
        List<String> names = new ArrayList<>();
        for (LuaValue key : LuaEntityTable.build(zombie()).keys()) names.add(key.tojstring());
        for (int i = 0; i < extra; i++) names.add("member_" + (i * 31 % 97) + "_of_" + i);
        for (int i = 0; i < extra; i += 7) names.add(names.get(i));
        return names;
    }

    private static Zombie zombie() {
        Zombie zombie = mock(Zombie.class);
        when(zombie.getUniqueId()).thenReturn(new UUID(1, 2));
        when(zombie.getType()).thenReturn(EntityType.ZOMBIE);
        return zombie;
    }

    @Test
    void scriptsSeeTheSameTable() {
        for (int extra : new int[]{0, 5, 40, 110, 300}) {
            List<String> names = names(extra);
            String plain = observe(new LuaTable(), names, (table, name, value) -> table.set(name, value));
            // Twice: the first time encodes each name, the second finds it.
            for (int round = 0; round < 2; round++)
                assertEquals(plain, observe(new LuaTable(), names,
                        (table, name, value) -> table.set(LuaTableSupport.memberName(name), value)));
        }
    }

    /** The comparison above has to notice a table that only iterates in another order. */
    @Test
    void theComparisonNoticesAnotherOrder() {
        List<String> names = names(110);
        Fill encoded = (table, name, value) -> table.set(LuaTableSupport.memberName(name), value);
        assertNotEquals(observe(new LuaTable(), names, encoded), observe(new LuaTable(0, 512), names, encoded));
    }

    @Test
    void aFullMapEncodesTheNameAsBefore() {
        Map<String, LuaString> known = new HashMap<>();
        LuaString first = LuaTableSupport.memberName(known, 2, "first");
        LuaTableSupport.memberName(known, 2, "second");
        LuaString third = LuaTableSupport.memberName(known, 2, "a_third_name_longer_than_the_short_strings_luaj_shares");
        assertEquals(LuaValue.valueOf("a_third_name_longer_than_the_short_strings_luaj_shares"), third);
        assertNotSame(third, LuaTableSupport.memberName(known, 2, "a_third_name_longer_than_the_short_strings_luaj_shares"));
        assertEquals(2, known.size());
        assertSame(first, LuaTableSupport.memberName(known, 2, "first"));
        LuaTable table = new LuaTable();
        table.set(third, LuaValue.TRUE);
        assertTrue(table.get("a_third_name_longer_than_the_short_strings_luaj_shares").toboolean());
    }

    @Test
    void everyTableHasItsOwnFunctions() {
        Zombie zombie = zombie();
        LuaTable first = LuaEntityTable.build(zombie), second = LuaEntityTable.build(zombie);
        int functions = 0;
        for (LuaValue key : first.keys()) {
            if (!first.get(key).isfunction()) continue;
            functions++;
            assertNotSame(first.get(key), second.get(key), key.tojstring());
        }
        assertTrue(functions > 10);
        first.set("remove", LuaValue.NIL);
        assertTrue(second.get("remove").isfunction());
    }

    /** The only thing builders keep between tables is names, so no table, entity or world can outlive its script. */
    @Test
    void onlyNamesAreKept() throws ReflectiveOperationException {
        LuaEntityTable.build(zombie());
        LuaTable table = new LuaTable();
        table.set(LuaTableSupport.memberName("kept"), LuaValue.userdataOf(zombie()));
        Field field = LuaTableSupport.class.getDeclaredField("MEMBER_NAMES");
        field.setAccessible(true);
        Map<?, ?> kept = (Map<?, ?>) field.get(null);
        assertTrue(kept.containsKey("kept") && kept.containsKey("uuid"));
        kept.forEach((name, encoded) -> {
            assertSame(String.class, name.getClass());
            assertSame(LuaString.class, encoded.getClass());
            assertEquals(name, ((LuaString) encoded).tojstring());
        });
    }
}
