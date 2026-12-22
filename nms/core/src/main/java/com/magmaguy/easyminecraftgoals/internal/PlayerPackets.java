package com.magmaguy.easyminecraftgoals.internal;

import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;

/**
 * One bundle's packets sorted by the player they go to, each player's in the order they were added.
 *
 * <p>A model tick adds a packet or two per bone, and one model's bones go to the same viewers in the same order. The
 * players of the last packet are therefore kept by their place in its viewer list, and only a place that now holds
 * another player looks that player up. Not thread-safe: one bundle sorts its packets on one thread.</p>
 *
 * @param <P> the packet type of the server version
 */
public final class PlayerPackets<P> {

    /** Takes one player's packets; {@code poses} says whether any of them was added as a pose. */
    @FunctionalInterface
    public interface Recipient<P> {
        void accept(Player player, List<P> packets, boolean poses);
    }

    private static final class Batch<P> {
        private final Player player;
        private final List<P> packets = new ArrayList<>();
        private boolean poses;

        private Batch(Player player) {
            this.player = player;
        }
    }

    private final Map<Player, Batch<P>> batches = new HashMap<>();
    // The batch each place of the last viewer list went to.
    private Batch<P>[] recent = newBatches(16);

    /** Adds a packet for each of these players. */
    public void add(P packet, List<Player> viewers, boolean pose) {
        if (viewers instanceof RandomAccess) {
            for (int place = 0; place < viewers.size(); place++) add(packet, viewers.get(place), place, pose);
        } else {
            int place = 0;
            for (Player viewer : viewers) add(packet, viewer, place++, pose);
        }
    }

    private void add(P packet, Player viewer, int place, boolean pose) {
        if (place == recent.length) recent = Arrays.copyOf(recent, place * 2);
        Batch<P> batch = recent[place];
        if (batch == null || batch.player != viewer) {
            batch = batches.computeIfAbsent(viewer, Batch::new);
            recent[place] = batch;
        }
        batch.packets.add(packet);
        if (pose) batch.poses = true;
    }

    /** Hands each player's packets over, once per player. */
    public void forEach(Recipient<P> recipient) {
        batches.forEach((player, batch) -> recipient.accept(player, batch.packets, batch.poses));
    }

    @SuppressWarnings("unchecked")
    private static <P> Batch<P>[] newBatches(int size) {
        return new Batch[size];
    }
}
