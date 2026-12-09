package com.magmaguy.easyminecraftgoals.v26;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ConsumableCopyTest {
    @Test
    void changesOnlyTheDurationOfTheRecordShapeUpTo263() {
        DirectSound original = new DirectSound(1.6F, "eat", "generic.eat", true, List.of("effect"));
        DirectSound copy = (DirectSound) ConsumableCopy.resolve(DirectSound.class).copy(original, 0.4F);
        assertEquals(new DirectSound(0.4F, "eat", "generic.eat", true, List.of("effect")), copy);
        assertSame(original.onConsumeEffects(), copy.onConsumeEffects());
    }

    @Test
    void changesOnlyTheDurationOfTheRecordShapeFrom264() {
        OptionalSound silent = new OptionalSound(1.6F, "drink", Optional.empty(), false, List.of());
        OptionalSound copy = (OptionalSound) ConsumableCopy.resolve(OptionalSound.class).copy(silent, 3F);
        assertEquals(new OptionalSound(3F, "drink", Optional.empty(), false, List.of()), copy);
    }

    @Test
    void currentNativeRecordResolvesWithoutStartingAServer() {
        assertNotNull(ConsumableCopy.resolve(net.minecraft.world.item.component.Consumable.class));
    }

    @Test
    void aTypeWithoutAFloatDurationFailsExplicitly() {
        assertThrows(IllegalStateException.class, () -> ConsumableCopy.resolve(String.class));
        assertThrows(IllegalStateException.class, () -> ConsumableCopy.resolve(IntegerSeconds.class));
    }

    public record DirectSound(float consumeSeconds, String animation, String sound,
                              boolean hasConsumeParticles, List<String> onConsumeEffects) { }

    public record OptionalSound(float consumeSeconds, String animation, Optional<String> sound,
                                boolean hasConsumeParticles, List<String> onConsumeEffects) { }

    public record IntegerSeconds(int consumeSeconds) { }
}
