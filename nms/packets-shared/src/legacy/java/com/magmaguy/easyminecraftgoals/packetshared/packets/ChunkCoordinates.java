package com.magmaguy.easyminecraftgoals.packetshared.packets;

import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;

final class ChunkCoordinates {
    private ChunkCoordinates() {}

    static int x(ClientboundLevelChunkWithLightPacket chunk) { return chunk.getX(); }
    static int z(ClientboundLevelChunkWithLightPacket chunk) { return chunk.getZ(); }
}
