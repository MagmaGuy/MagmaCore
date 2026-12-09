package com.magmaguy.magmacore.util;

import org.bukkit.Particle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ParticleNamesTest {
    @Test
    void aNameTheServerHasResolvesToItselfWithoutData() {
        assertEquals(new ParticleNames.Resolved(Particle.FLAME, null), ParticleNames.resolve("FLAME"));
        assertEquals(new ParticleNames.Resolved(Particle.FLAME, null), ParticleNames.resolve(" flame "), "case and padding");
    }

    @Test
    void anUnknownNameResolvesToNothing() {
        assertNull(ParticleNames.resolve("NOT_A_PARTICLE"));
        assertNull(ParticleNames.resolve(""));
        assertNull(ParticleNames.resolve(null));
    }

    @Test
    void theSnowballNameAlwaysResolves() {
        // This API still has the constant; a 26.4 server resolves the same name to the item particle.
        assertNotNull(ParticleNames.resolve("item_snowball"));
        assertNotNull(ParticleNames.snowball());
    }
}
