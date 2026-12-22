package com.magmaguy.magmacore.scripting.tables;

import com.magmaguy.magmacore.MagmaCore;
import com.magmaguy.magmacore.util.ParticleNames;
import com.magmaguy.magmacore.util.TemporaryBlockManager;
import com.magmaguy.magmacore.visuals.terrain.TerrainImpactHandle;
import com.magmaguy.magmacore.visuals.terrain.TerrainImpactRequest;
import com.magmaguy.magmacore.visuals.terrain.TerrainImpacts;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;

import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.VarArgFunction;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

import static com.magmaguy.magmacore.scripting.tables.LuaTableSupport.memberName;

/**
 * Builds the Lua table exposed as {@code context.world} to Lua scripts.
 * Contains generic world operations using pure Bukkit API.
 */
public final class LuaWorldTable {

    private LuaWorldTable() {}

    private static final List<BiConsumer<LuaTable, World>> enrichers = new CopyOnWriteArrayList<>();

    /**
     * Registers a tier-2 enricher that adds plugin-specific methods to every context.world
     * table (e.g. EliteMobs adding spawn_custom_boss_at_location / generate_player_loot).
     * Mirrors {@link LuaEntityTable#registerEnricher}. The registry is local to this shaded
     * copy of Magmacore, so each consuming plugin registers against its own copy on enable.
     */
    public static void registerEnricher(BiConsumer<LuaTable, World> enricher) {
        if (enricher == null) return;
        enrichers.add(enricher);
    }

    /**
     * Plays either a registered Bukkit sound or a custom resource-pack sound.
     * Legacy enum-style names are resolved first; custom keys are normalized to
     * the lowercase namespaced format required by Minecraft resource locations.
     */
    public static void playSound(Location location, String soundName, float volume, float pitch) {
        if (location == null || location.getWorld() == null || soundName == null) return;
        String candidate = soundName.trim();
        if (candidate.isEmpty()) return;

        Sound sound = resolveRegisteredSound(candidate);
        if (sound != null) {
            location.getWorld().playSound(location, sound, volume, pitch);
            return;
        }

        String customSoundKey = normalizeCustomSoundKey(candidate);
        if (customSoundKey != null) {
            location.getWorld().playSound(location, customSoundKey, volume, pitch);
        }
    }

    public static Sound resolveRegisteredSound(String soundName) {
        if (soundName == null || soundName.isBlank()) return null;
        try {
            return Sound.valueOf(soundName.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static String normalizeCustomSoundKey(String soundName) {
        if (soundName == null) return null;
        String normalized = soundName.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) return null;
        try {
            NamespacedKey key = NamespacedKey.fromString(normalized);
            return key == null ? null : key.toString();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static LuaTable build(World world) {
        LuaTable table = new LuaTable();
        if (world == null) return table;
        table.set(memberName("get_entity"), method(table, args -> {
            Entity entity = Bukkit.getEntity(java.util.UUID.fromString(args.checkjstring(1)));
            if (entity == null || !entity.isValid() || !entity.getWorld().equals(world)) return LuaValue.NIL;
            return entity instanceof LivingEntity living ? LuaLivingEntityTable.build(living) : LuaEntityTable.build(entity);
        }));
        table.set(memberName("block_is_passable"), method(table, args -> {
            int x = args.checkint(1), y = args.checkint(2), z = args.checkint(3);
            if (!world.isChunkLoaded(x >> 4, z >> 4) || y < world.getMinHeight() || y >= world.getMaxHeight()) return LuaValue.NIL;
            return LuaValue.valueOf(world.getBlockAt(x, y, z).isPassable());
        }));
        table.set(memberName("location_is_protected"), method(table, args -> LuaValue.valueOf(
                com.magmaguy.magmacore.location.LocationQueryRegistry.isInAnyProtectedRegion(
                        LuaTableSupport.tableToLocation(args.checktable(1), world)))));
        table.set(memberName("spawn_dust"), method(table, args -> {
            Location at = LuaTableSupport.tableToLocation(args.checktable(1), world);
            if (!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return LuaValue.NIL;
            world.spawnParticle(Particle.DUST, at, args.checkint(2), .1, .1, .1, 1,
                    new Particle.DustOptions(Color.fromRGB(args.checkint(3), args.checkint(4), args.checkint(5)), 1));
            return LuaValue.NIL;
        }));
        table.set(memberName("name"), LuaValue.valueOf(world.getName()));

        // get_block_at(x, y, z) -> block material name (or "air" if the chunk is unloaded)
        table.set(memberName("get_block_at"), method(table, args -> {
            int x = args.checkint(1);
            int y = args.checkint(2);
            int z = args.checkint(3);
            // Avoid force-loading the chunk synchronously — see set_block_at for the storm this causes.
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return LuaValue.valueOf("air");
            return LuaValue.valueOf(world.getBlockAt(x, y, z).getType().name().toLowerCase(Locale.ROOT));
        }));

        // spawn_particle(particle, x, y, z, count, dx, dy, dz, speed)
        table.set(memberName("spawn_particle"), method(table, args -> {
            ParticleNames.Resolved particle = ParticleNames.resolve(args.checkjstring(1));
            if (particle == null) return LuaValue.NIL;
            double x = args.checkdouble(2);
            double y = args.checkdouble(3);
            double z = args.checkdouble(4);
            int count = args.optint(5, 1);
            double dx = args.optdouble(6, 0);
            double dy = args.optdouble(7, 0);
            double dz = args.optdouble(8, 0);
            double speed = args.optdouble(9, 0);
            world.spawnParticle(particle.particle(), x, y, z, count, dx, dy, dz, speed, particle.data());
            return LuaValue.NIL;
        }));

        // get_time() -> world time in ticks
        table.set(memberName("get_time"), method(table, args ->
                LuaValue.valueOf(world.getTime())));

        // set_time(ticks)
        table.set(memberName("set_time"), method(table, args -> {
            world.setTime(args.checklong(1));
            return LuaValue.NIL;
        }));

        // play_sound(sound, x, y, z, volume, pitch)
        table.set(memberName("play_sound"), method(table, args -> {
            double x = args.checkdouble(2);
            double y = args.checkdouble(3);
            double z = args.checkdouble(4);
            float volume = (float) args.optdouble(5, 1.0);
            float pitch = (float) args.optdouble(6, 1.0);
            playSound(new Location(world, x, y, z), args.checkjstring(1), volume, pitch);
            return LuaValue.NIL;
        }));

        // strike_lightning(x, y, z)
        table.set(memberName("strike_lightning"), method(table, args -> {
            double x = args.checkdouble(1);
            double y = args.checkdouble(2);
            double z = args.checkdouble(3);
            world.strikeLightning(new Location(world, x, y, z));
            return LuaValue.NIL;
        }));

        // get_nearby_entities(x, y, z, radius) -> array of entity tables
        table.set(memberName("get_nearby_entities"), method(table, args -> {
            double x = args.checkdouble(1);
            double y = args.checkdouble(2);
            double z = args.checkdouble(3);
            double radius = args.checkdouble(4);
            Location center = new Location(world, x, y, z);
            Collection<Entity> nearby = world.getNearbyEntities(center, radius, radius, radius);
            LuaTable result = new LuaTable();
            int index = 1;
            for (Entity entity : nearby) {
                if (entity instanceof LivingEntity livingEntity) {
                    result.set(index++, LuaLivingEntityTable.build(livingEntity));
                } else {
                    result.set(index++, LuaEntityTable.build(entity));
                }
            }
            return result;
        }));

        // spawn_entity(entity_type, x, y, z) -> entity table (vanilla entities only)
        table.set(memberName("spawn_entity"), method(table, args -> {
            String entityTypeName = args.checkjstring(1).toUpperCase(Locale.ROOT);
            EntityType entityType;
            try {
                entityType = EntityType.valueOf(entityTypeName);
            } catch (IllegalArgumentException e) {
                return LuaValue.NIL;
            }
            double x = args.checkdouble(2);
            double y = args.checkdouble(3);
            double z = args.checkdouble(4);
            Entity spawned = world.spawnEntity(new Location(world, x, y, z), entityType);
            if (spawned instanceof LivingEntity livingEntity) {
                return LuaLivingEntityTable.build(livingEntity);
            }
            return LuaEntityTable.build(spawned);
        }));

        // set_block_at(x, y, z, material) -> true/false
        table.set(memberName("set_block_at"), method(table, args -> {
            int x = args.checkint(1);
            int y = args.checkint(2);
            int z = args.checkint(3);
            String materialName = args.checkjstring(4);
            Material material = Material.matchMaterial(materialName);
            if (material == null) return LuaValue.FALSE;
            Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                // Skip if the target chunk is not loaded. Block.setType() on an unloaded
                // chunk triggers a synchronous chunk load via ServerChunkCache.syncLoad,
                // which fires ChunkLoadEvent. Scripts that call set_block_at from on_destroy
                // (e.g. light props cleaning up) would otherwise force the chunk back in
                // every tick the chunk tries to unload, creating a load/unload storm.
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
                world.getBlockAt(x, y, z).setType(material);
            });
            return LuaValue.TRUE;
        }));

        // get_highest_block_y(x, z) -> y coordinate of highest non-air block
        table.set(memberName("get_highest_block_y"), method(table, args -> {
            int x = args.checkint(1);
            int z = args.checkint(2);
            return LuaValue.valueOf(world.getHighestBlockYAt(x, z));
        }));

        // get_nearby_players(x, y, z, radius) -> array of player tables
        table.set(memberName("get_nearby_players"), method(table, args -> {
            double x = args.checkdouble(1);
            double y = args.checkdouble(2);
            double z = args.checkdouble(3);
            double radius = args.checkdouble(4);
            Location center = new Location(world, x, y, z);
            Collection<Entity> nearby = world.getNearbyEntities(center, radius, radius, radius);
            LuaTable result = new LuaTable();
            int index = 1;
            for (Entity entity : nearby) {
                if (entity instanceof Player) {
                    result.set(index++, LuaLivingEntityTable.build((LivingEntity) entity));
                }
            }
            return result;
        }));

        // raycast(from_x, from_y, from_z, dir_x, dir_y, dir_z, max_distance, fluid_mode?, blocks_only?, loaded_only?)
        table.set(memberName("raycast"), method(table, args -> {
            double fx = args.checkdouble(1);
            double fy = args.checkdouble(2);
            double fz = args.checkdouble(3);
            double dx = args.checkdouble(4);
            double dy = args.checkdouble(5);
            double dz = args.checkdouble(6);
            double maxDist = args.optdouble(7, 50);
            FluidCollisionMode fluid = FluidCollisionMode.valueOf(args.optjstring(8, "NEVER").toUpperCase(Locale.ROOT));
            boolean blocksOnly = args.optboolean(9, false);

            Location start = new Location(world, fx, fy, fz);
            Vector direction = new Vector(dx, dy, dz).normalize();

            // Supplied scripts opt into refusing rays that could synchronously load chunks.
            // Check every crossed chunk using the segment's bounding rectangle. This may refuse
            // a diagonal ray beside an unloaded chunk, but never invokes Bukkit's ray caster there.
            if (args.optboolean(10, false)) {
                if (!Double.isFinite(maxDist) || maxDist <= 0 || !Double.isFinite(direction.lengthSquared()))
                    return LuaValue.NIL;
                Location end = start.clone().add(direction.clone().multiply(maxDist));
                int minX = Math.min(start.getBlockX(), end.getBlockX()) >> 4;
                int maxX = Math.max(start.getBlockX(), end.getBlockX()) >> 4;
                int minZ = Math.min(start.getBlockZ(), end.getBlockZ()) >> 4;
                int maxZ = Math.max(start.getBlockZ(), end.getBlockZ()) >> 4;
                for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++)
                    if (!world.isChunkLoaded(x, z)) return LuaValue.NIL;
            }

            RayTraceResult result = blocksOnly ? world.rayTraceBlocks(start, direction, maxDist, fluid)
                    : world.rayTrace(start, direction, maxDist, fluid, fluid == FluidCollisionMode.NEVER, 0.5, null);

            LuaTable resultTable = new LuaTable();
            if (result == null) {
                resultTable.set("hit_entity", LuaValue.NIL);
                resultTable.set("hit_location", LuaValue.NIL);
                resultTable.set("hit_block", LuaValue.NIL);
                return resultTable;
            }

            if (result.getHitEntity() != null) {
                Entity hitEntity = result.getHitEntity();
                if (hitEntity instanceof LivingEntity le) {
                    resultTable.set("hit_entity", LuaLivingEntityTable.build(le));
                } else {
                    resultTable.set("hit_entity", LuaEntityTable.build(hitEntity));
                }
            } else {
                resultTable.set("hit_entity", LuaValue.NIL);
            }

            if (result.getHitPosition() != null) {
                Vector hitPos = result.getHitPosition();
                resultTable.set("hit_location", LuaTableSupport.locationToTable(
                        new Location(world, hitPos.getX(), hitPos.getY(), hitPos.getZ())));
            }

            if (result.getHitBlock() != null) {
                Block hitBlock = result.getHitBlock();
                LuaTable blockTable = new LuaTable();
                blockTable.set("x", hitBlock.getX());
                blockTable.set("y", hitBlock.getY());
                blockTable.set("z", hitBlock.getZ());
                blockTable.set("material", hitBlock.getType().name().toLowerCase(Locale.ROOT));
                resultTable.set("hit_block", blockTable);
            } else {
                resultTable.set("hit_block", LuaValue.NIL);
            }

            return resultTable;
        }));

        // place_temporary_block(x, y, z, material, ticks, require_air?)
        table.set(memberName("place_temporary_block"), method(table, args -> {
            int x = args.checkint(1);
            int y = args.checkint(2);
            int z = args.checkint(3);
            String materialName = args.checkjstring(4);
            int ticks = args.optint(5, 0);
            boolean requireAir = args.optboolean(6, false);
            Material material = Material.matchMaterial(materialName);
            if (material == null) return LuaValue.FALSE;
            // Skip if the target chunk isn't loaded — see set_block_at for why.
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return LuaValue.FALSE;
            Block block = world.getBlockAt(x, y, z);
            TemporaryBlockManager.addTemporaryBlock(block, ticks, material, requireAir);
            return LuaValue.TRUE;
        }));

        // drop_item(x, y, z, material, amount?) -> dropped item entity table or NIL
        table.set(memberName("drop_item"), method(table, args -> {
            double x = args.checkdouble(1);
            double y = args.checkdouble(2);
            double z = args.checkdouble(3);
            String materialName = args.checkjstring(4);
            int amount = args.optint(5, 1);
            Material material = Material.matchMaterial(materialName);
            if (material == null) return LuaValue.NIL;
            Location loc = new Location(world, x, y, z);
            Item dropped = world.dropItemNaturally(loc, new ItemStack(material, amount));
            return LuaEntityTable.build(dropped);
        }));

        // spawn_firework(x, y, z, colors_table, type, power)
        table.set(memberName("spawn_firework"), method(table, args -> {
            double x = args.checkdouble(1);
            double y = args.checkdouble(2);
            double z = args.checkdouble(3);
            LuaTable colorsTable = args.checktable(4);
            String typeName = args.optjstring(5, "BALL");
            int power = args.optint(6, 1);

            Location loc = new Location(world, x, y, z);

            Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                Firework firework = (Firework) world.spawnEntity(loc, EntityType.FIREWORK_ROCKET);
                FireworkMeta meta = firework.getFireworkMeta();

                List<Color> colors = new ArrayList<>();
                for (int i = 1; i <= colorsTable.length(); i++) {
                    String colorName = colorsTable.get(i).tojstring().toUpperCase(Locale.ROOT);
                    try {
                        java.lang.reflect.Field field = Color.class.getField(colorName);
                        colors.add((Color) field.get(null));
                    } catch (Exception e) {
                        // Skip invalid colors
                    }
                }
                if (colors.isEmpty()) colors.add(Color.WHITE);

                FireworkEffect.Type effectType;
                try {
                    effectType = FireworkEffect.Type.valueOf(typeName.toUpperCase(Locale.ROOT));
                } catch (Exception e) {
                    effectType = FireworkEffect.Type.BALL;
                }

                FireworkEffect effect = FireworkEffect.builder()
                        .withColor(colors)
                        .with(effectType)
                        .trail(true)
                        .build();

                meta.addEffect(effect);
                meta.setPower(power);
                firework.setFireworkMeta(meta);
            });

            return LuaValue.NIL;
        }));

        // ── Location-table overloads ("_at_location" shape) ──────────────────
        // Same operations as the coordinate methods above, taking a {x,y,z,world?}
        // location table. Both shapes are first-class (design decision: support both).
        table.set(memberName("strike_lightning_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            if (loc != null && loc.getWorld() != null) loc.getWorld().strikeLightning(loc);
            return LuaValue.NIL;
        }));
        table.set(memberName("play_sound_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            if (loc == null) return LuaValue.NIL;
            playSound(loc, args.checkjstring(2),
                    (float) args.optdouble(3, 1.0),
                    (float) args.optdouble(4, 1.0));
            return LuaValue.NIL;
        }));
        table.set(memberName("spawn_particle_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            if (loc == null) return LuaValue.NIL;
            ParticleNames.Resolved particle = ParticleNames.resolve(args.checkjstring(2));
            if (particle == null) return LuaValue.NIL;
            int count = args.optint(3, 1);
            world.spawnParticle(particle.particle(), loc, count,
                    args.optdouble(4, 0), args.optdouble(5, 0), args.optdouble(6, 0), args.optdouble(7, 0),
                    particle.data());
            return LuaValue.NIL;
        }));
        table.set(memberName("get_block_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            // Operate on the LOCATION's world (it may carry an explicit `world` field), not the
            // table-owner world — otherwise cross-world calls read/check the wrong world.
            if (loc == null || loc.getWorld() == null
                    || !loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4))
                return LuaValue.valueOf("air");
            return LuaValue.valueOf(loc.getBlock().getType().name().toLowerCase(Locale.ROOT));
        }));
        table.set(memberName("set_block_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            Material material = Material.matchMaterial(args.checkjstring(2));
            if (loc == null || loc.getWorld() == null || material == null) return LuaValue.FALSE;
            Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return;
                loc.getBlock().setType(material);
            });
            return LuaValue.TRUE;
        }));
        table.set(memberName("place_temporary_block_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            Material material = Material.matchMaterial(args.checkjstring(2));
            if (loc == null || loc.getWorld() == null || material == null) return LuaValue.FALSE;
            if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return LuaValue.FALSE;
            TemporaryBlockManager.addTemporaryBlock(loc.getBlock(), args.optint(3, 0), material, args.optboolean(4, false));
            return LuaValue.TRUE;
        }));
        table.set(memberName("get_highest_block_y_at_location"), method(table, args -> {
            Location loc = locArg(args, world);
            return loc == null || loc.getWorld() == null
                    ? LuaValue.NIL : LuaValue.valueOf(loc.getWorld().getHighestBlockYAt(loc));
        }));

        // terrain_impact_at_location(location [, options]) -> opaque removable handle
        table.set(memberName("terrain_impact_at_location"), method(table, args -> {
            Location location = locArg(args, world);
            return terrainImpact(location, args.arg(2));
        }));

        // terrain_impact(x, y, z [, options]) -> opaque removable handle
        table.set(memberName("terrain_impact"), method(table, args -> {
            if (args.narg() < 3) return LuaValue.NIL;
            try {
                Location location = new Location(
                        world, args.checkdouble(1), args.checkdouble(2), args.checkdouble(3));
                return terrainImpact(location, args.arg(4));
            } catch (RuntimeException ignored) {
                return LuaValue.NIL;
            }
        }));

        // ── Tier-2 plugin enrichers (e.g. EliteMobs domain world methods) ────
        for (BiConsumer<LuaTable, World> enricher : enrichers) {
            try {
                enricher.accept(table, world);
            } catch (Throwable ignored) {
                // An enricher failure must not poison the whole world table.
            }
        }

        return table;
    }

    // ── Lua method-call boilerplate ────────────────────────────────────

    /**
     * Extracts a Bukkit Location from a Lua location table ({x,y,z,world?}) passed as the
     * first method argument, defaulting to {@code world} when no world field is present.
     * Returns null when the argument is not a usable location table.
     */
    private static Location locArg(org.luaj.vm2.Varargs args, World world) {
        if (args.narg() < 1 || !args.arg(1).istable()) return null;
        try {
            return LuaTableSupport.tableToLocation(args.arg(1).checktable(), world);
        } catch (Exception e) {
            return null;
        }
    }

    private static LuaValue terrainImpact(Location location, LuaValue optionsValue) {
        if (location == null || location.getWorld() == null) return LuaValue.NIL;
        try {
            TerrainImpactHandle handle;
            if (optionsValue == null || optionsValue.isnil()) {
                handle = TerrainImpacts.crack(location);
            } else {
                if (!optionsValue.istable()) return LuaValue.NIL;
                TerrainImpactRequest defaults = new TerrainImpactRequest(location);
                LuaTable options = optionsValue.checktable();
                handle = TerrainImpacts.show(new TerrainImpactRequest(
                        location,
                        options.get("radius").optdouble(defaults.radius()),
                        options.get("intensity").optdouble(defaults.intensity()),
                        options.get("duration_ticks").optint(defaults.durationTicks()),
                        options.get("view_range").optdouble(defaults.viewRange()),
                        options.get("seed").optlong(defaults.seed())));
            }
            return active(handle) ? terrainImpactHandle(handle) : LuaValue.NIL;
        } catch (RuntimeException ignored) {
            return LuaValue.NIL;
        }
    }

    private static LuaTable terrainImpactHandle(TerrainImpactHandle handle) {
        LuaTable table = new LuaTable();
        table.set("id", handle.id().toString());
        table.set("is_active", method(table, args -> LuaValue.valueOf(active(handle))));
        table.set("remove", method(table, args -> {
            if (!active(handle)) return LuaValue.FALSE;
            try {
                handle.close();
                return LuaValue.TRUE;
            } catch (RuntimeException ignored) {
                return LuaValue.FALSE;
            }
        }));
        return table;
    }

    private static boolean active(TerrainImpactHandle handle) {
        if (handle == null) return false;
        try {
            return handle.active();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static VarArgFunction method(LuaTable owner, LuaTableSupport.LuaCallback callback) {
        return new VarArgFunction() {
            @Override
            public org.luaj.vm2.Varargs invoke(org.luaj.vm2.Varargs args) {
                return callback.invoke(LuaTableSupport.stripMethodSelf(args, owner));
            }
        };
    }
}
