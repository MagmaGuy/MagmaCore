package com.magmaguy.easyminecraftgoals.internal;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Sorting a bundle's packets must hand each player the packets a map lookup per packet and player would. */
class PlayerPacketsTest {
    private record Delivery(Player player, List<Integer> packets, boolean poses) {
    }

    /** As the server's players do: the same player by id, whichever object stands for them. */
    private static Player player(UUID id) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "hashCode" -> id.hashCode();
                    case "equals" -> args[0] instanceof Player other && other.getUniqueId().equals(id);
                    case "toString" -> id.toString();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static List<Delivery> sorted(PlayerPackets<Integer> packets) {
        List<Delivery> deliveries = new ArrayList<>();
        packets.forEach((player, own, poses) -> deliveries.add(new Delivery(player, List.copyOf(own), poses)));
        return deliveries;
    }

    @Test
    void everyPlayerGetsTheirPacketsInOrderWhateverTheViewerListsDo() {
        Random random = new Random(7);
        List<Player> online = new ArrayList<>();
        for (int i = 0; i < 40; i++) online.add(player(new UUID(random.nextLong(), random.nextLong())));
        for (int round = 0; round < 200; round++) {
            PlayerPackets<Integer> packets = new PlayerPackets<>();
            Map<Player, List<Integer>> expected = new HashMap<>();
            Set<Player> posed = new HashSet<>();
            List<Player> viewers = List.of();
            for (int packet = 0; packet < 60; packet++) {
                // Mostly the last packet's viewers again, as one model's bones have, in a list of their own.
                if (packet == 0 || random.nextInt(5) == 0) {
                    List<Player> next = new ArrayList<>(online);
                    Collections.shuffle(next, random);
                    next = new ArrayList<>(next.subList(0, random.nextInt(online.size() + 1)));
                    // The same player twice, a rejoined player's new object, and a player already gone.
                    if (!next.isEmpty() && random.nextInt(3) == 0) next.add(next.getFirst());
                    if (!next.isEmpty() && random.nextInt(3) == 0) next.add(player(next.getFirst().getUniqueId()));
                    if (random.nextInt(6) == 0) next.add(null);
                    viewers = next;
                }
                List<Player> given = random.nextBoolean() ? Collections.unmodifiableList(new ArrayList<>(viewers)) : new LinkedList<>(viewers);
                boolean pose = random.nextBoolean();
                packets.add(packet, given, pose);
                for (Player viewer : given) expected.computeIfAbsent(viewer, ignored -> new ArrayList<>()).add(packet);
                if (pose) posed.addAll(given);
            }
            List<Delivery> wanted = new ArrayList<>();
            expected.forEach((player, own) -> wanted.add(new Delivery(player, own, posed.contains(player))));
            // The order players are served in is the map's too.
            assertEquals(wanted, sorted(packets));
        }
    }

    @Test
    void onlyPlayersSentAPoseCountAsPosed() {
        Player near = player(UUID.randomUUID()), far = player(UUID.randomUUID());
        PlayerPackets<Integer> packets = new PlayerPackets<>();
        packets.add(1, List.of(near, far), false);
        packets.add(2, List.of(near), true);
        packets.add(3, List.of(near, far), false);
        Map<Player, Delivery> byPlayer = new HashMap<>();
        for (Delivery delivery : sorted(packets)) byPlayer.put(delivery.player(), delivery);
        assertEquals(new Delivery(near, List.of(1, 2, 3), true), byPlayer.get(near));
        assertEquals(new Delivery(far, List.of(1, 3), false), byPlayer.get(far));
    }

    @Test
    void nothingAddedReachesNobody() {
        PlayerPackets<Integer> packets = new PlayerPackets<>();
        packets.add(1, List.of(), true);
        assertEquals(List.of(), sorted(packets));
    }
}
