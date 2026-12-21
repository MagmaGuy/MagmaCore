package com.magmaguy.easyminecraftgoals.internal;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Per-recipient collision blocks. Only the packet hook reads the index off the server thread. */
public final class PacketBarriers {
    public record Cell(int x, int y, int z) {
        private long chunk() { return key(x >> 4, z >> 4); }
    }

    private static final Map<UUID, View> VIEWS = new ConcurrentHashMap<>();

    private PacketBarriers() {}

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xffffffffL);
    }

    public static final class View {
        private final UUID world;
        // Only writers, serialized by VIEWS.compute, access the owner sets. Netty sees just the cell keys.
        private final Map<Long, Map<Cell, Set<Object>>> chunks = new ConcurrentHashMap<>();

        private View(UUID world) { this.world = world; }

        public boolean contains(int x, int y, int z) {
            var chunk = chunks.get(key(x >> 4, z >> 4));
            return chunk != null && chunk.containsKey(new Cell(x, y, z));
        }

        public Set<Cell> inChunk(int chunkX, int chunkZ) {
            var chunk = chunks.get(key(chunkX, chunkZ));
            return chunk == null ? Set.of() : Set.copyOf(chunk.keySet());
        }
    }

    public static View view(UUID viewer) { return VIEWS.get(viewer); }

    /** Use one stable token per prop so showing it twice or hiding an overlapping prop is harmless. */
    public static void show(UUID viewer, UUID world, Object owner, Collection<Cell> cells) {
        if (cells.isEmpty()) return;
        VIEWS.compute(viewer, (id, current) -> {
            View view = current != null && current.world.equals(world) ? current : new View(world);
            for (Cell cell : cells) {
                view.chunks.computeIfAbsent(cell.chunk(), ignored -> new ConcurrentHashMap<>())
                        .computeIfAbsent(cell, ignored -> new HashSet<>()).add(owner);
            }
            return view;
        });
    }

    public static void hide(UUID viewer, UUID world, Object owner, Collection<Cell> cells) {
        if (cells.isEmpty()) return;
        VIEWS.computeIfPresent(viewer, (id, view) -> {
            if (!view.world.equals(world)) return view;
            for (Cell cell : cells) {
                var chunk = view.chunks.get(cell.chunk());
                if (chunk == null) continue;
                var owners = chunk.get(cell);
                if (owners != null && owners.remove(owner) && owners.isEmpty()) chunk.remove(cell);
                if (chunk.isEmpty()) view.chunks.remove(cell.chunk());
            }
            return view.chunks.isEmpty() ? null : view;
        });
    }

    public static void clearViewer(UUID viewer) { VIEWS.remove(viewer); }
}
