package com.magmaguy.easyminecraftgoals.v26.packets;

import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** The chunk packet became a record in 26.3. All 26.x servers share this adapter. */
final class ChunkCoordinates {
    private static final MethodHandle X = getter("getX", "x");
    private static final MethodHandle Z = getter("getZ", "z");

    private ChunkCoordinates() {}

    private static MethodHandle getter(String legacy, String component) {
        var type = ClientboundLevelChunkWithLightPacket.class;
        try {
            return MethodHandles.publicLookup().findVirtual(type, type.isRecord() ? component : legacy,
                    MethodType.methodType(int.class));
        } catch (ReflectiveOperationException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    static int x(ClientboundLevelChunkWithLightPacket chunk) { return read(X, chunk); }
    static int z(ClientboundLevelChunkWithLightPacket chunk) { return read(Z, chunk); }

    private static int read(MethodHandle getter, ClientboundLevelChunkWithLightPacket chunk) {
        try {
            return (int) getter.invokeExact(chunk);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new IllegalStateException("Cannot read chunk coordinates", failure);
        }
    }
}
