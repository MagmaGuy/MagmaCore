package com.magmaguy.magmacore.util;

import com.magmaguy.magmacore.location.LocationQueryRegistry;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Optional collision preflight for authored pulls, with claim protection for non-player entities.
 * Player entry restrictions remain enforced by native movement listeners.
 * Does not move an entity or load chunks.
 */
public final class EntityMovementPath {
    public enum Status { CLEAR, BLOCKED, PROTECTED, UNAVAILABLE }
    private EntityMovementPath() { }

    public static boolean isClear(Entity entity, Location destination) {
        return inspect(entity, destination) == Status.CLEAR;
    }

    /**
     * Collision check alone, without the claim guard. For a caller that moves an entity within the terrain
     * it already stands in, such as a block regrowing under it, where nothing is pulled out of a protected area.
     */
    public static boolean isClearIgnoringProtection(Entity entity, Location destination) {
        return inspect(entity, destination, false) == Status.CLEAR;
    }

    /**
     * Whether the entity's body would overlap no solid block at the destination. Inspects no path to it and
     * no protection, so a caller uses it only where the entity already belongs in that column.
     */
    public static boolean fitsAt(Entity entity, Location destination) {
        if (entity == null || !entity.isValid() || entity.isDead() || destination == null) return false;
        World world = entity.getWorld();
        if (!world.equals(destination.getWorld())) return false;
        Vector offset = destination.toVector().subtract(entity.getLocation().toVector());
        if (!Double.isFinite(offset.length())) return false;
        BoundingBox end = entity.getBoundingBox().shift(offset);
        if (end.getMinY() < world.getMinHeight() || end.getMaxY() > world.getMaxHeight()
                || !world.getWorldBorder().isInside(destination)) return false;
        return inspectVolume(world, end.expand(-1.0E-5D), null) == Status.CLEAR;
    }

    public static Status inspect(Entity entity, Location destination) {
        return inspect(entity, destination, true);
    }

    private static Status inspect(Entity entity, Location destination, boolean guardProtection) {
        if (entity == null || !entity.isValid() || entity.isDead() || destination == null) return Status.UNAVAILABLE;
        World world = entity.getWorld();
        if (!world.equals(destination.getWorld())) return Status.UNAVAILABLE;
        Vector offset = destination.toVector().subtract(entity.getLocation().toVector());
        double distance = offset.length();
        if (!Double.isFinite(distance)) return Status.UNAVAILABLE;
        BoundingBox source = entity.getBoundingBox();
        BoundingBox end = source.clone().shift(offset);
        if (Math.min(source.getMinY(), end.getMinY()) < world.getMinHeight()
                || Math.max(source.getMaxY(), end.getMaxY()) > world.getMaxHeight()
                || !world.getWorldBorder().isInside(destination)) return Status.UNAVAILABLE;

        // Quarter-block steps keep the per-step swept volume small even on diagonal pulls.
        // Each segment tests a swept box, so thin blocks cannot fall between sample points.
        int steps = Math.max(1, (int) Math.ceil(distance * 4));
        Vector step = offset.clone().multiply(1D / steps);
        // Build protection does not forbid player travel, including grappling inside dungeons.
        // Keep the claim guard for pulls that could remove mobs from protected areas.
        boolean checkProtection = guardProtection && !(entity instanceof Player);
        // Consecutive swept boxes overlap, so the same cell comes up in several steps. A cell that was
        // protected ends the inspection, so every cell seen again is one already found unprotected.
        java.util.Set<Long> unprotected = checkProtection ? new java.util.HashSet<>() : null;
        BoundingBox previous = source;
        for (int i = 1; i <= steps; i++) {
            BoundingBox next = source.clone().shift(step.clone().multiply(i));
            BoundingBox swept = previous.clone().union(next).expand(-1.0E-5D);
            Status status = inspectVolume(world, swept, unprotected);
            if (status != Status.CLEAR) return status;
            previous = next;
        }
        return Status.CLEAR;
    }

    private static Status inspectVolume(World world, BoundingBox volume, java.util.Set<Long> unprotected) {
        int minX = (int) Math.floor(volume.getMinX()), maxX = (int) Math.floor(volume.getMaxX());
        int minY = (int) Math.floor(volume.getMinY()), maxY = (int) Math.floor(volume.getMaxY());
        int minZ = (int) Math.floor(volume.getMinZ()), maxZ = (int) Math.floor(volume.getMaxZ());
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return Status.UNAVAILABLE;
            // Fences/walls can extend above the block cell immediately below the entity.
            for (int y = Math.max(world.getMinHeight(), minY - 1); y <= maxY; y++) {
                var block = world.getBlockAt(x, y, z);
                if (unprotected != null && y >= minY && !unprotected.contains(cell(x, y, z))) {
                    if (LocationQueryRegistry.isInAnyProtectedRegion(block.getLocation())) return Status.PROTECTED;
                    unprotected.add(cell(x, y, z));
                }
                // Bukkit's enclosing collision box is conservative around stairs and fences.
                // Refusing a narrow route is preferable to pulling through an obstruction.
                if (!block.isPassable() && block.getBoundingBox().overlaps(volume)) return Status.BLOCKED;
            }
        }
        return Status.CLEAR;
    }

    private static long cell(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }
}
