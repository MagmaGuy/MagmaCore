package com.magmaguy.easyminecraftgoals.v26.packets;

import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityPositionPacketsTest {
    @Test
    void buildsTheCurrentNativePacketWithoutStartingAServer() {
        Vec3 position = new Vec3(12.5, 64, -3.25);

        ClientboundEntityPositionSyncPacket packet = EntityPositionPackets.create(41, position, 90F, -15F, 120F);

        assertEquals(41, packet.id());
        assertEquals(position, packet.position().endPosition());
        assertEquals(90F, packet.yRot());
        assertEquals(-15F, packet.xRot());
        assertEquals(120F, packet.yHeadRot());
        assertTrue(packet.onGround());
    }
}
