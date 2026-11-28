package com.magmaguy.easyminecraftgoals.internal;

import org.bukkit.Location;

/**
 * Packet entities refuse non-finite positions. A server refuses a NaN or infinite position for an entity (Paper logs
 * "New entity position is invalid!" each time) and leaves it where it was, so a packet entity that was never placed
 * stays at the world's origin while its viewers are told about it.
 */
public final class FinitePosition {
    private FinitePosition() {
    }

    /** True when the location is not null and its coordinates, yaw and pitch are all finite. */
    public static boolean isFinite(Location location) {
        return location != null
                && Double.isFinite(location.getX()) && Double.isFinite(location.getY()) && Double.isFinite(location.getZ())
                && Float.isFinite(location.getYaw()) && Float.isFinite(location.getPitch());
    }
}
