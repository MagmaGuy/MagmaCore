package com.magmaguy.magmacore.scripting;

import com.magmaguy.magmacore.location.LocationQueryRegistry;
import com.magmaguy.magmacore.location.LuaLocations;
import com.magmaguy.magmacore.location.api.LocationOwnership;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

public final class LuaEnvironmentFactory {

    private LuaEnvironmentFactory() {
    }

    /**
     * Drops a leading UTF-8 byte order mark. Windows editors such as Notepad can save one, and LuaJ reads it as
     * an unexpected symbol on line 1, so an otherwise valid script would fail to load.
     */
    static String withoutByteOrderMark(String source) {
        return !source.isEmpty() && source.charAt(0) == 0xFEFF ? source.substring(1) : source;
    }

    public static Globals createGlobals() {
        Globals globals = JsePlatform.standardGlobals();
        lockStringMetatable(globals);
        globals.load(LuaExecutionBudget.debugLibrary());
        // LuaJ runs every coroutine on its own Java thread, where the execution budget cannot see it, so a loop
        // inside one would hang the server thread. context.scheduler is the way to spread work over time.
        globals.set("coroutine", LuaValue.NIL);
        globals.set("debug", LuaValue.NIL);
        globals.set("dofile", LuaValue.NIL);
        globals.set("io", LuaValue.NIL);
        globals.set("load", LuaValue.NIL);
        globals.set("loadfile", LuaValue.NIL);
        globals.set("luajava", LuaValue.NIL);
        globals.set("module", LuaValue.NIL);
        globals.set("os", LuaValue.NIL);
        globals.set("package", LuaValue.NIL);
        globals.set("require", LuaValue.NIL);

        LuaTable em = new LuaTable();
        em.set("create_location", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                LuaTable table = createLocationTable(args.checkdouble(1), args.checkdouble(2), args.checkdouble(3));
                if (args.narg() >= 4 && args.arg(4).isstring()) {
                    table.set("world", args.arg(4));
                }
                if (args.narg() >= 5 && args.arg(5).isnumber()) {
                    table.set("yaw", args.arg(5));
                }
                if (args.narg() >= 6 && args.arg(6).isnumber()) {
                    table.set("pitch", args.arg(6));
                }
                return table;
            }
        });
        em.set("create_vector", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                LuaTable table = new LuaTable();
                table.set("x", args.checkdouble(1));
                table.set("y", args.checkdouble(2));
                table.set("z", args.checkdouble(3));
                return table;
            }
        });

        LuaTable zone = new LuaTable();
        zone.set("create_sphere_zone", zoneBuilder("sphere", "set_center", null, "radius"));
        zone.set("create_dome_zone", zoneBuilder("dome", "set_center", null, "radius"));
        zone.set("create_cylinder_zone", zoneBuilder("cylinder", "set_center", null, "radius", "height"));
        zone.set("create_cuboid_zone", zoneBuilder("cuboid", "set_center", null, "x", "y", "z"));
        zone.set("create_cone_zone", zoneBuilder("cone", "set_origin", "set_destination", "length", "radius"));
        zone.set("create_static_ray_zone", zoneBuilder("static_ray", "set_origin", "set_destination", "length", "thickness"));
        zone.set("create_rotating_ray_zone", zoneBuilder("rotating_ray", "set_origin", "set_destination", "length", "point_radius", "animation_duration"));
        zone.set("create_translating_ray_zone", zoneBuilder("translating_ray", "set_origin", "set_destination", "length", "point_radius", "animation_duration"));
        em.set("zone", zone);

        LuaTable location = new LuaTable();
        location.set("is_in_dungeon", locationPredicate(LocationQueryRegistry::isInAnyDungeon));
        location.set("is_protected", locationPredicate(LocationQueryRegistry::isInAnyProtectedRegion));
        location.set("can_build", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                // The same per-player question as FMM prop placement: claim trust, region membership and
                // bypass. An unknown player or location fails closed.
                Location loc = LuaLocations.tableToLocation(args.arg(2));
                if (loc == null) return LuaValue.FALSE;
                Player player = onlinePlayer(args.arg1());
                if (player == null) return LuaValue.FALSE;
                return LuaValue.valueOf(LocationQueryRegistry.canBuild(player, loc));
            }
        });
        location.set("owned_by", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                Location loc = LuaLocations.tableToLocation(args.arg1());
                String namespace = args.arg(2).optjstring(null);
                if (loc == null || namespace == null) return LuaValue.FALSE;
                return LuaValue.valueOf(LocationOwnership.ownedBy(loc, namespace));
            }
        });
        location.set("owners", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                Location loc = LuaLocations.tableToLocation(args.arg1());
                if (loc == null) return new LuaTable();
                return toLuaArray(LocationOwnership.ownersAt(loc));
            }
        });
        location.set("kinds_at", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                Location loc = LuaLocations.tableToLocation(args.arg1());
                if (loc == null) return new LuaTable();
                return toLuaArray(LocationOwnership.kindsAt(loc));
            }
        });
        location.set("has_kind", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                Location loc = LuaLocations.tableToLocation(args.arg1());
                String kind = args.arg(2).optjstring(null);
                if (loc == null || kind == null) return LuaValue.FALSE;
                return LuaValue.valueOf(LocationOwnership.hasKind(loc, kind));
            }
        });
        em.set("location", location);
        em.set("player_data", playerDataTable());

        LuaTable time = new LuaTable();
        time.set("now", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return LuaValue.valueOf((double) ScriptPlayerData.nowSeconds());
            }
        });
        em.set("time", time);

        globals.set("em", em);
        LuaMindLibrary.install(globals);
        return globals;
    }

    /**
     * LuaJ gives every string one metatable for the whole JVM, and makes the first globals' string library its
     * {@code __index}, so whichever script reached that table could change string methods such as
     * {@code ("a"):upper()} for every other script. This replaces it, once, with a metatable whose {@code __index}
     * is a private copy of a fresh string library and whose {@code __metatable} hides it: {@code getmetatable("")}
     * returns false. Running again finds the field and changes nothing.
     */
    private static synchronized void lockStringMetatable(Globals fresh) {
        LuaValue shared = LuaString.s_metatable;
        if (shared != null && !shared.rawget(LuaValue.METATABLE).isnil()) return;
        LuaTable library = new LuaTable();
        LuaTable source = fresh.get("string").checktable();
        LuaValue key = LuaValue.NIL;
        while (true) {
            Varargs next = source.next(key);
            key = next.arg1();
            if (key.isnil()) break;
            library.rawset(key, next.arg(2));
        }
        LuaString.s_metatable = LuaValue.tableOf(new LuaValue[]{
                LuaValue.INDEX, library,
                LuaValue.METATABLE, LuaValue.FALSE});
    }

    private static LuaTable toLuaArray(Set<String> values) {
        LuaTable table = new LuaTable();
        int index = 1;
        for (String value : values) {
            table.set(index++, LuaValue.valueOf(value));
        }
        return table;
    }

    /** The online player a Lua player table (its {@code uuid}) or a UUID string names, or null. */
    static Player onlinePlayer(LuaValue value) {
        LuaValue id = value.istable() ? value.get("uuid") : value;
        if (!id.isstring()) return null;
        try {
            return Bukkit.getPlayer(UUID.fromString(id.tojstring()));
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    /**
     * {@code em.player_data}: values a script keeps on a player, shared by every script of this plugin. A script
     * bug (a bad key, a table as value, a lifetime out of range) raises a Lua error; an offline player or a full
     * space is an ordinary outcome and returns false with a reason.
     */
    private static LuaTable playerDataTable() {
        LuaTable table = new LuaTable();
        table.set("get", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                String key = args.checkjstring(2);
                return playerData(() -> {
                    Player player = onlinePlayer(args.arg1());
                    Object value = player == null ? null : ScriptPlayerData.get(player, key);
                    if (value instanceof String text) return LuaValue.valueOf(text);
                    if (value instanceof Double number) return LuaValue.valueOf(number);
                    if (value instanceof Boolean flag) return LuaValue.valueOf(flag);
                    return LuaValue.NIL;
                });
            }
        });
        table.set("set", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                String key = args.checkjstring(2);
                LuaValue given = args.arg(3);
                // isnumber() and isstring() also accept each other's values, so the type decides.
                Object value = switch (given.type()) {
                    case LuaValue.TNIL -> null;
                    case LuaValue.TBOOLEAN -> given.toboolean();
                    case LuaValue.TNUMBER -> given.todouble();
                    case LuaValue.TSTRING -> given.tojstring();
                    default -> throw new LuaError("em.player_data.set stores a string, a number or a boolean, got a "
                            + given.typename());
                };
                double ttl = args.optdouble(4, ScriptPlayerData.DEFAULT_TTL_SECONDS);
                if (!(ttl >= 1 && ttl <= ScriptPlayerData.MAX_TTL_SECONDS))
                    throw new LuaError("em.player_data.set lifetime must be between 1 and "
                            + ScriptPlayerData.MAX_TTL_SECONDS + " seconds, got " + ttl);
                return playerData(() -> {
                    Player player = onlinePlayer(args.arg1());
                    if (player == null) return LuaValue.varargsOf(LuaValue.FALSE, LuaValue.valueOf("offline"));
                    if (value == null) {
                        ScriptPlayerData.remove(player, key);
                        return LuaValue.TRUE;
                    }
                    return ScriptPlayerData.set(player, key, value, (long) Math.ceil(ttl))
                            == ScriptPlayerData.WriteResult.STORED
                            ? LuaValue.TRUE : LuaValue.varargsOf(LuaValue.FALSE, LuaValue.valueOf("full"));
                });
            }
        });
        table.set("remove", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                String key = args.checkjstring(2);
                return playerData(() -> {
                    Player player = onlinePlayer(args.arg1());
                    return LuaValue.valueOf(player != null && ScriptPlayerData.remove(player, key));
                });
            }
        });
        return table;
    }

    /** Reports the store's refusals as Lua errors, which carry the script's name and line. */
    private static Varargs playerData(java.util.function.Supplier<Varargs> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException | IllegalStateException refusal) {
            throw new LuaError(refusal.getMessage());
        }
    }

    private static VarArgFunction locationPredicate(Predicate<Location> predicate) {
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                Location loc = LuaLocations.tableToLocation(args.arg1());
                if (loc == null) return LuaValue.FALSE;
                return LuaValue.valueOf(predicate.test(loc));
            }
        };
    }

    private static LuaValue zoneBuilder(String kind, String originMethod, String destinationMethod, String... numericFields) {
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                LuaTable table = new LuaTable();
                table.set("kind", kind);
                for (int index = 0; index < numericFields.length; index++) {
                    table.set(numericFields[index], args.checkdouble(index + 1));
                }
                table.set(originMethod, tableMethod(table, methodArgs -> {
                    table.set("origin", methodArgs.arg1());
                    return table;
                }));
                if (destinationMethod != null) {
                    table.set(destinationMethod, tableMethod(table, methodArgs -> {
                        table.set("destination", methodArgs.arg1());
                        return table;
                    }));
                }
                return table;
            }
        };
    }

    private static LuaTable createLocationTable(double x, double y, double z) {
        LuaTable table = new LuaTable();
        table.set("x", x);
        table.set("y", y);
        table.set("z", z);
        table.set("add", tableMethod(table, args -> {
            table.set("x", LuaValue.valueOf(table.get("x").optdouble(0) + args.optdouble(1, 0)));
            table.set("y", LuaValue.valueOf(table.get("y").optdouble(0) + args.optdouble(2, 0)));
            table.set("z", LuaValue.valueOf(table.get("z").optdouble(0) + args.optdouble(3, 0)));
            return table;
        }));
        return table;
    }

    private static LuaValue tableMethod(LuaTable owner, LuaCallback callback) {
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callback.invoke(stripMethodSelf(args, owner));
            }
        };
    }

    private static Varargs stripMethodSelf(Varargs args, LuaTable owner) {
        if (args.narg() == 0 || !args.arg1().raweq(owner)) {
            return args;
        }
        LuaValue[] stripped = new LuaValue[Math.max(0, args.narg() - 1)];
        for (int index = 2; index <= args.narg(); index++) {
            stripped[index - 2] = args.arg(index);
        }
        return LuaValue.varargsOf(stripped);
    }

    @FunctionalInterface
    private interface LuaCallback {
        Varargs invoke(Varargs args);
    }
}
