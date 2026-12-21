package com.magmaguy.easyminecraftgoals.internal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PacketBarriersTest {
    private final UUID viewer = UUID.randomUUID(), other = UUID.randomUUID(), world = UUID.randomUUID();
    private final Object bench = new Object(), chair = new Object();
    private final PacketBarriers.Cell left = new PacketBarriers.Cell(-1, -32, 16);
    private final PacketBarriers.Cell middle = new PacketBarriers.Cell(0, -32, 16);
    private final PacketBarriers.Cell right = new PacketBarriers.Cell(1, -32, 16);
    private final List<PacketBarriers.Cell> footprint = List.of(left, middle, right);

    @AfterEach void cleanup() {
        PacketBarriers.clearViewer(viewer);
        PacketBarriers.clearViewer(other);
    }

    @Test void splitByChunkAndViewerIncludingNegativeCoordinates() {
        PacketBarriers.show(viewer, world, bench, footprint);
        var view = PacketBarriers.view(viewer);
        assertNull(PacketBarriers.view(other));
        assertEquals(Set.of(left), view.inChunk(-1, 1));
        assertEquals(Set.of(middle, right), view.inChunk(0, 1));
        assertTrue(view.inChunk(0, 0).isEmpty());
        assertTrue(view.contains(-1, -32, 16));
        assertFalse(view.contains(-1, -31, 16));
    }

    @Test void resyncIsIdempotentAndOnlyTheLastOwnerReleasesACell() {
        PacketBarriers.show(viewer, world, bench, footprint);
        PacketBarriers.show(viewer, world, bench, footprint);
        PacketBarriers.show(viewer, world, chair, List.of(middle));
        PacketBarriers.hide(viewer, world, bench, footprint);
        var view = PacketBarriers.view(viewer);
        assertTrue(view.inChunk(-1, 1).isEmpty());
        assertEquals(Set.of(middle), view.inChunk(0, 1));
        PacketBarriers.hide(viewer, world, chair, List.of(middle));
        assertNull(PacketBarriers.view(viewer));
    }

    @Test void leavingAWorldOrDisconnectingDropsOnlyThatView() {
        PacketBarriers.show(viewer, world, bench, footprint);
        PacketBarriers.show(other, world, bench, footprint);
        var first = PacketBarriers.view(viewer);
        PacketBarriers.show(viewer, UUID.randomUUID(), bench, List.of(left));
        PacketBarriers.hide(viewer, world, bench, footprint);
        var next = PacketBarriers.view(viewer);
        assertNotSame(first, next);
        assertTrue(next.contains(-1, -32, 16));
        assertFalse(next.contains(0, -32, 16));
        PacketBarriers.clearViewer(viewer);
        assertNull(PacketBarriers.view(viewer));
        assertTrue(PacketBarriers.view(other).contains(0, -32, 16));
    }
}
