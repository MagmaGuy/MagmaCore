package com.magmaguy.easyminecraftgoals.v26.mind;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** LookControl is a class up to 26.3 and an interface from 26.4; the same calls must reach either. */
class NativeMindVersionLookControlTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void tickAndAimReachTheMobsLookControl() {
        Mob mob = mock(Mob.class);
        LookControl look = mock(LookControl.class);
        when(mob.getLookControl()).thenReturn(look);

        NativeMindVersion.tickLook(mob);
        NativeMindVersion.lookAt(mob, 1.5D, 64D, -3D);

        verify(look).tick();
        verify(look).setLookAt(1.5D, 64D, -3D);
    }
}
