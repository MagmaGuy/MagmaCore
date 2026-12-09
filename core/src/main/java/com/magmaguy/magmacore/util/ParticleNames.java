package com.magmaguy.magmacore.util;

import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/**
 * Resolves particle names written in scripts and configs, including a name the server no longer has.
 *
 * <p>Minecraft 26.4 removed the snowball particle, {@code ITEM_SNOWBALL}. It was the item particle of a
 * snowball under its own name, so on those servers the name resolves to {@link Particle#ITEM} carrying a
 * snowball. Scripts and content packs that name it keep their effect on every supported server.
 */
public final class ParticleNames {
    private static final String SNOWBALL = "ITEM_SNOWBALL";

    private ParticleNames() {
    }

    /**
     * A particle and the data the name itself implies.
     *
     * @param data pass it as the data argument of {@code spawnParticle}; null when the name implies none,
     *             which is also what a particle without data takes
     */
    public record Resolved(Particle particle, Object data) {
    }

    /** The particle a name stands for on this server, or null when it names none. Case is ignored. */
    public static Resolved resolve(String name) {
        if (name == null) return null;
        String key = name.trim().toUpperCase(Locale.ROOT);
        try {
            return new Resolved(Particle.valueOf(key), null);
        } catch (IllegalArgumentException absent) {
            return key.equals(SNOWBALL) ? new Resolved(Particle.ITEM, new ItemStack(Material.SNOWBALL)) : null;
        }
    }

    /** Snowball fragments on every supported server. */
    public static Resolved snowball() {
        return resolve(SNOWBALL);
    }
}
