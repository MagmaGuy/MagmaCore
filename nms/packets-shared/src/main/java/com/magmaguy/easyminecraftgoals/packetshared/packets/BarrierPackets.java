package com.magmaguy.easyminecraftgoals.packetshared.packets;

import com.magmaguy.easyminecraftgoals.internal.PacketBarriers;
import it.unimi.dsi.fastutil.shorts.ShortLinkedOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Preserve client-only barriers in vanilla updates without changing the packet other players receive. */
final class BarrierPackets {
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private BarrierPackets() {}

    static Packet<?> apply(UUID viewer, Packet<?> packet) {
        if (!(packet instanceof ClientboundBlockUpdatePacket || packet instanceof ClientboundSectionBlocksUpdatePacket
                || packet instanceof ClientboundLevelChunkWithLightPacket || packet instanceof ClientboundBundlePacket))
            return packet;
        var view = PacketBarriers.view(viewer);
        if (view == null) return packet;
        try {
            return apply(view, packet);
        } catch (RuntimeException | LinkageError incompatible) {
            // A server fork with different packet internals must still deliver its original world data.
            if (WARNED.compareAndSet(false, true))
                Logger.getLogger("MagmaCore").log(Level.WARNING, "Could not preserve client barriers in a block update", incompatible);
            return packet;
        }
    }

    private static Packet<?> apply(PacketBarriers.View view, Packet<?> packet) {
        if (!(packet instanceof ClientboundBundlePacket bundle)) return change(view, packet);

        List<Packet<? super ClientGamePacketListener>> copy = null;
        int index = 0;
        for (var child : bundle.subPackets()) {
            Packet<?> result = change(view, child);
            if (result != child && copy == null) {
                copy = new ArrayList<>();
                for (var previous : bundle.subPackets()) {
                    if (copy.size() == index) break;
                    copy.add(previous);
                }
            }
            if (copy != null) {
                if (result instanceof ClientboundBundlePacket expanded) expanded.subPackets().forEach(copy::add);
                else copy.add(clientPacket(result));
            }
            index++;
        }
        return copy == null ? packet : new ClientboundBundlePacket(copy);
    }

    @SuppressWarnings("unchecked")
    private static Packet<? super ClientGamePacketListener> clientPacket(Packet<?> packet) {
        return (Packet<? super ClientGamePacketListener>) packet;
    }

    private static Packet<?> change(PacketBarriers.View view, Packet<?> packet) {
        if (packet instanceof ClientboundBlockUpdatePacket update) {
            var pos = update.getPos();
            if (covered(view, pos, update.getBlockState()))
                return new ClientboundBlockUpdatePacket(pos, Blocks.BARRIER.defaultBlockState());
        } else if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
            // runUpdates reuses a mutable position. Only copy a section if at least one cell changes.
            boolean[] changed = {false};
            section.runUpdates((pos, state) -> {
                if (!changed[0]) changed[0] = covered(view, pos, state);
            });
            if (!changed[0]) return packet;
            var positions = new ShortLinkedOpenHashSet();
            List<BlockState> states = new ArrayList<>();
            SectionPos[] origin = new SectionPos[1];
            section.runUpdates((pos, state) -> {
                if (origin[0] == null) origin[0] = SectionPos.of(pos);
                positions.add(SectionPos.sectionRelativePos(pos));
                states.add(covered(view, pos, state) ? Blocks.BARRIER.defaultBlockState() : state);
            });
            return new ClientboundSectionBlocksUpdatePacket(origin[0], positions, states.toArray(BlockState[]::new));
        } else if (packet instanceof ClientboundLevelChunkWithLightPacket chunk) {
            var cells = view.inChunk(ChunkCoordinates.x(chunk), ChunkCoordinates.z(chunk));
            if (cells.isEmpty()) return packet;
            // Deliver the chunk and its collision in one client tick. Group by section to bound bundle size.
            var sections = new HashMap<SectionPos, ShortLinkedOpenHashSet>();
            for (var cell : cells) {
                var pos = new BlockPos(cell.x(), cell.y(), cell.z());
                sections.computeIfAbsent(SectionPos.of(pos), ignored -> new ShortLinkedOpenHashSet())
                        .add(SectionPos.sectionRelativePos(pos));
            }
            List<Packet<? super ClientGamePacketListener>> parts = new ArrayList<>();
            parts.add(chunk);
            sections.forEach((origin, positions) -> {
                BlockState[] states = new BlockState[positions.size()];
                Arrays.fill(states, Blocks.BARRIER.defaultBlockState());
                parts.add(new ClientboundSectionBlocksUpdatePacket(origin, positions, states));
            });
            return new ClientboundBundlePacket(parts);
        }
        return packet;
    }

    private static boolean covered(PacketBarriers.View view, BlockPos pos, BlockState state) {
        return state != Blocks.BARRIER.defaultBlockState() && view.contains(pos.getX(), pos.getY(), pos.getZ());
    }
}
