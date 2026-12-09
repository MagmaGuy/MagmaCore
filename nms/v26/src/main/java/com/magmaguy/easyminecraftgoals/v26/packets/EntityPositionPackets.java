package com.magmaguy.easyminecraftgoals.v26.packets;

import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.phys.Vec3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Builds absolute packet-entity teleports on every 26.x server. The packet's constructor changed
 * twice: 26.3 replaced the position record with a position path, and 26.4 added the head yaw.
 */
final class EntityPositionPackets {
    private static final MethodHandle CREATE = resolveConstructor();

    private EntityPositionPackets() { }

    /** @param headYaw sent by 26.4 and newer; older servers send it in a head rotation packet instead */
    static ClientboundEntityPositionSyncPacket create(int id, Vec3 position, float yaw, float pitch, float headYaw) {
        try {
            return (ClientboundEntityPositionSyncPacket) CREATE.invokeExact(id, position, yaw, pitch, headYaw, true);
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to create the entity position packet", failure);
        }
    }

    /** Resolves to (int id, Vec3 position, float yaw, float pitch, float headYaw, boolean onGround). */
    private static MethodHandle resolveConstructor() {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Class<?> packet = ClientboundEntityPositionSyncPacket.class;
        try {
            try {
                // 26.1 and 26.2
                MethodHandle constructor = lookup.findConstructor(packet,
                        MethodType.methodType(void.class, int.class, PositionMoveRotation.class, boolean.class));
                MethodHandle position = lookup.findConstructor(PositionMoveRotation.class,
                        MethodType.methodType(void.class, Vec3.class, Vec3.class, float.class, float.class));
                position = MethodHandles.insertArguments(position, 1, Vec3.ZERO);
                return withoutHeadYaw(MethodHandles.collectArguments(constructor, 1, position));
            } catch (NoSuchMethodException positionRecordAbsent) {
                Class<?> positionPath = Class.forName("net.minecraft.world.entity.PositionPath");
                MethodHandle path = lookup.findStatic(positionPath, "of", MethodType.methodType(positionPath, Vec3.class));
                try {
                    // 26.4 and newer
                    MethodHandle constructor = lookup.findConstructor(packet, MethodType.methodType(void.class,
                            int.class, positionPath, float.class, float.class, float.class, boolean.class));
                    return MethodHandles.filterArguments(constructor, 1, path);
                } catch (NoSuchMethodException headYawAbsent) {
                    // 26.3
                    MethodHandle constructor = lookup.findConstructor(packet, MethodType.methodType(void.class,
                            int.class, positionPath, float.class, float.class, boolean.class));
                    return withoutHeadYaw(MethodHandles.filterArguments(constructor, 1, path));
                }
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to resolve the entity position packet constructor", failure);
        }
    }

    private static MethodHandle withoutHeadYaw(MethodHandle create) {
        return MethodHandles.dropArguments(create, 4, float.class);
    }
}
