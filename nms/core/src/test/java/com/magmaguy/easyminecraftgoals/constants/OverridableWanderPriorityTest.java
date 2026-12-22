package com.magmaguy.easyminecraftgoals.constants;

import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class OverridableWanderPriorityTest {
    @Test
    void everyMobCanBeLeashed() {
        for (EntityType type : EntityType.values()) {
            if (type.getEntityClass() == null || !Mob.class.isAssignableFrom(type.getEntityClass())) continue;
            assertNotNull(OverridableWanderPriority.forLeash(type), type.name());
        }
    }

    @Test
    void aListedMobKeepsItsOwnPriority() {
        assertSame(OverridableWanderPriority.WOLF, OverridableWanderPriority.forLeash(EntityType.WOLF));
        assertSame(OverridableWanderPriority.PIGLIN, OverridableWanderPriority.forLeash(EntityType.PIGLIN));
    }

    /** Every mob ticks its goals. Only some have a brain that runs behaviors. */
    @Test
    void anUnlistedMobIsLeashedWithAGoal() {
        assertFalse(OverridableWanderPriority.forLeash(EntityType.ZOMBIE_VILLAGER).brain);
        assertFalse(OverridableWanderPriority.forLeash(EntityType.GIANT).brain);
        assertFalse(OverridableWanderPriority.forLeash(EntityType.BAT).brain);
        assertFalse(OverridableWanderPriority.forLeash(EntityType.CREAKING).brain);
    }
}
