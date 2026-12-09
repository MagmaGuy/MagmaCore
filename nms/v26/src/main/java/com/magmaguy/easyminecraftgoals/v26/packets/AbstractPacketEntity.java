package com.magmaguy.easyminecraftgoals.v26.packets;

import com.google.common.collect.Sets;
import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.easyminecraftgoals.internal.PacketEntityInterface;
import com.magmaguy.easyminecraftgoals.internal.ViewerPlayers;
import com.magmaguy.easyminecraftgoals.internal.PacketPassengerRegistry;
import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import com.magmaguy.easyminecraftgoals.v26.CraftBukkitBridge;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Display;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.*;

public abstract class AbstractPacketEntity<T extends Entity> implements PacketEntityInterface {
    protected final T entity;
    private final Set<UUID> viewers = Sets.newConcurrentHashSet();
    // The viewers that skipped a pose because their connection was behind, and the values they will need.
    protected final com.magmaguy.easyminecraftgoals.internal.PoseCatchUp<
            net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> poseCatchUp =
            new com.magmaguy.easyminecraftgoals.internal.PoseCatchUp<>();
    private final List<Runnable> removeCallbacks = new LinkedList<>();
    protected boolean visible = true;
    private final int EntityID;
    private int currentVehicleId = -1;

    protected AbstractPacketEntity(Location location) {
        this.entity = createEntity(location);
        EntityID = entity.getId();
    }

    protected AbstractPacketEntity(T entity) {
        if (entity == null) {
            throw new IllegalArgumentException("entity cannot be null");
        }
        this.entity = entity;
        EntityID = entity.getId();
    }

    // Updates queue a packet for the viewers every tick; the list is only rebuilt when a viewer changes.
    private final ViewerPlayers viewerPlayers = new ViewerPlayers();

    public List<Player> getViewersAsPlayers() {
        return viewerPlayers.of(viewers);
    }

    // A ridden display defers moving its server copy to the seat until something reads or replaces the copy's
    // position: viewers place it themselves, and the move rebuilds its boxes every pose. See deferPosition.
    private final Object deferredPositionLock = new Object();
    private volatile boolean positionDeferred;
    private double deferredX, deferredY, deferredZ;

    /** Moves the server copy here once something reads or replaces its position, instead of now. */
    protected final void deferPosition(double x, double y, double z) {
        synchronized (deferredPositionLock) {
            deferredX = x;
            deferredY = y;
            deferredZ = z;
            positionDeferred = true;
        }
    }

    /** Puts a deferred position on the server copy; runs before anything reads or replaces the copy's position. */
    protected final void applyDeferredPosition() {
        if (!positionDeferred) return;
        synchronized (deferredPositionLock) {
            if (!positionDeferred) return;
            positionDeferred = false;
            if (entity.getX() != deferredX || entity.getY() != deferredY || entity.getZ() != deferredZ)
                entity.setPos(deferredX, deferredY, deferredZ);
        }
    }

    @Override
    public boolean hasViewers() {
        return !viewers.isEmpty();
    }

    protected abstract T createEntity(Location location);

    protected boolean hasViewer(UUID viewer) {
        return viewers.contains(viewer);
    }

    @Override
    public void addViewer(UUID player) {
        viewers.add(player);
    }

    @Override
    public void removeViewer(UUID player) {
        poseCatchUp.forget(player);
        detachPassengerFor(player);
        viewers.remove(player);
    }

    public void addRemoveCallback(Runnable callback) {
        removeCallbacks.add(callback);
    }

    protected Level getNMSLevel(Location location) {
        return CraftBukkitBridge.getServerLevel(location);
    }

    public T getNMSEntity() {
        return entity;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <B extends org.bukkit.entity.Entity> B getBukkitEntity() {
        return (B) CraftBukkitBridge.getBukkitEntity(entity);
    }

    @Override
    public void syncMetadata() {
        sendPacketToAll(createEntityDataPacket());
    }

    public Location getLocation() {
        applyDeferredPosition();
        return new Location(CraftBukkitBridge.getBukkitWorld(entity.level()), entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), entity.getXRot());
    }

    public UUID getUniqueId() {
        return entity.getUUID();
    }

    //Entity creation
    protected Packet<?> createEntityDataPacket() {
        List<SynchedEntityData.DataValue<?>> dataValues = entity.getEntityData().getNonDefaultValues();

        if (dataValues == null) {
            return null;
        }

        return new ClientboundSetEntityDataPacket(EntityID, dataValues);
    }

    /**
     * Per-tick metadata packet carrying ONLY the entity-data values that changed since the
     * last call ({@code SynchedEntityData.packDirty()}), as opposed to {@link #createEntityDataPacket()}
     * which re-serializes the entire non-default set (including the item-display item blob)
     * every time. An animating bone whose transform changed thus resends just its
     * transformation, not its whole item definition.
     *
     * <p>Returns {@code null} when nothing changed — callers must skip adding it to the bundle.
     * The full snapshot still goes out on spawn ({@code displayTo}) and on the periodic resync,
     * so newly added viewers and any drift are always reconciled. {@code packDirty()} also clears
     * the dirty flags, so this must be called at most once per tick per entity.</p>
     */
    protected Packet<?> createDirtyEntityDataPacket() {
        List<SynchedEntityData.DataValue<?>> dataValues = entity.getEntityData().packDirty();
        poseCatchUp.record(dataValues, SynchedEntityData.DataValue::id);

        if (dataValues == null || dataValues.isEmpty()) {
            return null;
        }

        return new ClientboundSetEntityDataPacket(EntityID, dataValues);
    }

    public Packet<?> generateRemovePacket() {
        return new ClientboundRemoveEntitiesPacket(EntityID);
    }

    //Entity destruction
    public void remove() {
        dismount();
        // Broadcast remove to all viewers
        sendPacketToAll(generateRemovePacket());
        viewers.clear();
        removeCallbacks.forEach(Runnable::run);
    }

    //Visibility - Global visibility changes affect all viewers
    public Packet<?> generateSetVisiblePacket(boolean visible) {
        this.visible = visible;

        if (visible) {
            return createEntityDataPacket();
        } else {
            return new ClientboundRemoveEntitiesPacket(EntityID);
        }
    }

    public void setVisible(boolean visible) {
        if (!visible) for (UUID viewer : viewers) detachPassengerFor(viewer);
        // This is a global visibility change - send to all
        sendPacketToAll(generateSetVisiblePacket(visible));
        if (visible) for (UUID viewer : viewers) refreshPassengerFor(viewer);
    }

    // Hide from specific player - FIXED
    public void hideFrom(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        if (player == null) {
            // Player is offline, just remove from viewers
            removeViewer(uuid);
            return;
        }

        // Send remove packet ONLY to this specific player
        sendPacketToPlayer(player, new ClientboundRemoveEntitiesPacket(EntityID));

        if (BedrockChecker.isBedrock(player)) {
            removeViewer(uuid);
            return;
        }
        // A Java client takes a removed entity off its vehicle itself. A passenger list here would only re-seat
        // the vehicle's other passengers, each of which would then need its rotation again.
        forgetPassengerFor(uuid);
        poseCatchUp.forget(uuid);
        viewers.remove(uuid);
    }

    // Display to specific player - Already correct, but cleaned up
    public void displayTo(Player player) {
        applyDeferredPosition();
        if (viewers.contains(player.getUniqueId())) {
            return;
        }

        // Add to viewers first
        viewers.add(player.getUniqueId());
        poseCatchUp.forget(player.getUniqueId());

        // Send packets ONLY to this specific player
        sendPacketToPlayer(player,
                new ClientboundAddEntityPacket(
                        EntityID,
                        entity.getUUID(),
                        entity.getX(),
                        entity.getY(),
                        entity.getZ(),
                        entity.getXRot(),
                        entity.getYRot(),
                        entity.getType(),
                        0,
                        new Vec3(0, 0, 0), headYaw()),
                generateHeadRotationPacket(),
                createEntityDataPacket()
        );
        refreshPassengerFor(player.getUniqueId());
    }

    public void displayTo(Player player, AbstractPacketBundle packetBundle) {
        if (packetBundle == null) {
            displayTo(player);
            return;
        }
        if (player == null || !player.isOnline() || viewers.contains(player.getUniqueId())) {
            return;
        }

        viewers.add(player.getUniqueId());
        poseCatchUp.forget(player.getUniqueId());
        List<Player> playerOnly = List.of(player);
        applyDeferredPosition();
        packetBundle.addPacket(new ClientboundAddEntityPacket(
                EntityID,
                entity.getUUID(),
                entity.getX(),
                entity.getY(),
                entity.getZ(),
                entity.getXRot(),
                entity.getYRot(),
                entity.getType(),
                0,
                new Vec3(0, 0, 0), headYaw()), playerOnly);
        packetBundle.addPacket(generateHeadRotationPacket(), playerOnly);
        packetBundle.addPacket(createEntityDataPacket(), playerOnly);
        if (currentVehicleId != -1 && visible) {
            PacketPassengerRegistry.attach(player.getUniqueId(), currentVehicleId, EntityID, entity.getYRot(), entity.getXRot());
            int[] nativePassengers = nativePassengerIds();
            if (nativePassengers != null)
                packetBundle.addPacket(PassengerPackets.create(currentVehicleId,
                        PacketPassengerRegistry.compose(player.getUniqueId(), currentVehicleId, nativePassengers)), playerOnly);
        }
    }

    @Override
    public void displayTo(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) displayTo(player);
    }

    //Teleports - affects all viewers
    public void teleport(Location location) {
        // The server refuses a non-finite position and logs it; the entity stays where it was.
        if (!com.magmaguy.easyminecraftgoals.internal.FinitePosition.isFinite(location)) return;
        applyDeferredPosition();
        entity.teleportTo(location.getX(), location.getY(), location.getZ());
        applyRotation(location);
        sendTeleportPacket();
    }

    protected void applyRotation(Location location) {
        entity.setYRot(location.getYaw());
        entity.setXRot(location.getPitch());
        if (entity instanceof net.minecraft.world.entity.LivingEntity livingEntity) {
            livingEntity.setYHeadRot(location.getYaw());
            livingEntity.setYBodyRot(location.getYaw());
        }
    }

    protected float headYaw() {
        if (entity instanceof net.minecraft.world.entity.LivingEntity livingEntity) {
            return livingEntity.yHeadRot;
        }
        return entity.getYRot();
    }

    protected void sendTeleportPacket() {
        sendPacketsToAll(generateTeleportPacket(), generateHeadRotationPacket());
    }

    protected Packet<?> generateTeleportPacket() {
        applyDeferredPosition();
        // Use ClientboundEntityPositionSyncPacket on 1.21.2+ — Mojang renamed
        // ClientboundTeleportEntityPacket in 24w40a/1.21.2 and Geyser only translates
        // the new one for Bedrock viewers. v26 targets MC 26.1, so the legacy packet
        // (which still exists as a Java-side packet) would have been completely
        // invisible to Bedrock clients, breaking position updates for every
        // packet-armor-stand bone and Interaction hitbox on Bedrock.
        return EntityPositionPackets.create(EntityID, entity.position(), entity.getYRot(), entity.getXRot(), headYaw());
    }

    protected Packet<?> generateHeadRotationPacket() {
        // Head rotation only exists for entities that have a head (living entities). For
        // display/interaction packet entities (ItemDisplay, Interaction) it does nothing on the
        // client, so returning null here makes every send path (direct, per-player, bundle) skip
        // it automatically. The Bedrock-bridge change had been emitting it unconditionally, which
        // added a wasted packet per tick for every model's hitbox interaction entity.
        if (!(entity instanceof net.minecraft.world.entity.LivingEntity)) return null;
        return new ClientboundRotateHeadPacket(entity, (byte) (headYaw() * 256.0F / 360.0F));
    }

    @Override
    public void teleport(Location location, com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle bundle) {
        if (!com.magmaguy.easyminecraftgoals.internal.FinitePosition.isFinite(location)) return;
        if (bundle == null) {
            teleport(location);
            return;
        }
        // Bundled per-tick teleport: ride the shared bundle instead of sending directly, so the
        // hitbox interaction entity stops bypassing the bundler. generateMovePacket() updates the
        // entity's position/rotation and returns the position-sync packet; head rotation is null
        // for non-living entities (see generateHeadRotationPacket).
        Packet<?> move = generateMovePacket(location);
        List<Player> players = move == null ? null : getViewersAsPlayers();
        if (move != null) bundle.addPacket(move, players);
        Packet<?> head = generateHeadRotationPacket();
        if (head != null) bundle.addPacket(head, players != null ? players : getViewersAsPlayers());
    }

    public Packet<?> generateMovePacket(Location location) {
        if (!com.magmaguy.easyminecraftgoals.internal.FinitePosition.isFinite(location)) return null;
        applyDeferredPosition();
        // Display.setPos rebuilds bounding/culling boxes even when only rotation
        // changed. Width/height changes refresh display culling independently.
        // Keep other entity types' position-update side effects unchanged.
        double x = location.getX();
        double y = location.getY();
        double z = location.getZ();
        if (!(entity instanceof Display) || entity.getX() != x || entity.getY() != y || entity.getZ() != z) {
            entity.setPos(x, y, z);
        }
        applyRotation(location);

        if (viewers.isEmpty()) return null;

        // Use teleport packet for absolute positioning
        return generateTeleportPacket();
    }

    public void move(Location location) {
        if (!com.magmaguy.easyminecraftgoals.internal.FinitePosition.isFinite(location)) return;
        sendPacketsToAll(generateMovePacket(location), generateHeadRotationPacket());
    }

    @Override
    public int getEntityId() {
        return EntityID;
    }

    @Override
    public void mountTo(int vehicleEntityId) {
        mountTo(vehicleEntityId, null);
    }

    /**
     * Each Java viewer's passenger list goes into {@code bundle}, so the bones a model seats together reach a viewer
     * as one bundle, whose last list for the vehicle puts back every rotation once. Seated one by one, each list
     * re-seated and turned back every bone before it. Without a bundle, and for Bedrock viewers, each list goes out
     * at once as before.
     */
    @Override
    public void mountTo(int vehicleEntityId, AbstractPacketBundle bundle) {
        if (currentVehicleId != vehicleEntityId) dismount(bundle);
        currentVehicleId = vehicleEntityId;
        for (UUID viewer : viewers) refreshPassengerFor(viewer, bundle);
    }

    @Override
    public void dismount() {
        dismount(null);
    }

    @Override
    public void dismount(AbstractPacketBundle bundle) {
        if (currentVehicleId == -1) return;
        for (UUID viewer : viewers) detachPassengerFor(viewer, bundle);
        currentVehicleId = -1;
        vehicleHandle = null;
    }

    // Bones mount and dismount from an asynchronous model clock, and Spigot refuses entity lookups off the
    // main thread. The vehicle is resolved on the main thread once and kept; off-thread calls without it
    // report null so no passenger list is sent that would unseat the vehicle's real riders.
    private Entity vehicleHandle;

    private int[] nativePassengerIds() {
        Entity vehicle = vehicleHandle;
        if (vehicle == null || vehicle.getId() != currentVehicleId || vehicle.isRemoved()) {
            if (!Bukkit.isPrimaryThread()) return null;
            vehicle = entity.level().getEntity(currentVehicleId);
            vehicleHandle = vehicle;
            if (vehicle == null) return null;
        }
        return vehicle.getPassengers().stream().mapToInt(Entity::getId).toArray();
    }

    private void refreshPassengerFor(UUID viewer) {
        refreshPassengerFor(viewer, null);
    }

    private void refreshPassengerFor(UUID viewer, AbstractPacketBundle bundle) {
        if (currentVehicleId == -1 || !visible) return;
        Player player = Bukkit.getPlayer(viewer);
        if (player == null) {
            PacketPassengerRegistry.clearViewer(viewer);
            return;
        }
        PacketPassengerRegistry.attach(viewer, currentVehicleId, EntityID, entity.getYRot(), entity.getXRot());
        int[] nativePassengers = nativePassengerIds();
        if (nativePassengers == null) return; // The next main-thread display or remount sends it.
        sendPassengers(player, PassengerPackets.create(currentVehicleId,
                PacketPassengerRegistry.compose(viewer, currentVehicleId, nativePassengers)), bundle);
    }

    private void forgetPassengerFor(UUID viewer) {
        if (currentVehicleId != -1) PacketPassengerRegistry.detach(viewer, currentVehicleId, EntityID);
    }

    private void detachPassengerFor(UUID viewer) {
        detachPassengerFor(viewer, null);
    }

    private void detachPassengerFor(UUID viewer, AbstractPacketBundle bundle) {
        if (currentVehicleId == -1) return;
        PacketPassengerRegistry.detach(viewer, currentVehicleId, EntityID);
        Player player = Bukkit.getPlayer(viewer);
        int[] nativePassengers = player == null ? null : nativePassengerIds();
        if (nativePassengers != null) {
            sendPassengers(player, PassengerPackets.create(currentVehicleId,
                    PacketPassengerRegistry.compose(viewer, currentVehicleId, nativePassengers)), bundle);
        }
    }

    /** One viewer's passenger list: into the bundle for a Java viewer, at once without one or for Bedrock. */
    private void sendPassengers(Player player, Packet<?> packet, AbstractPacketBundle bundle) {
        if (bundle == null || BedrockChecker.isBedrock(player)) sendPacketToPlayer(player, packet);
        else bundle.addPacket(packet, List.of(player));
    }

    // ==== Packet sending methods - RENAMED AND CLARIFIED ====

    /**
     * Send packets to a specific player only
     */
    protected void sendPacketToPlayer(Player player, Packet<?>... nmsPackets) {
        ServerPlayer nmsPlayer = CraftBukkitBridge.getServerPlayer(player);

        for (Packet<?> nmsPacket : nmsPackets) {
            if (nmsPacket == null) {
                continue;
            }
            nmsPlayer.connection.send(nmsPacket);
        }
    }

    /**
     * Broadcast packets to ALL current viewers
     * Use this for movement, teleports, and global state changes
     */
    protected void sendPacketToAll(Packet<?> nmsPacket) {
        if (nmsPacket == null) return;

        int delivered = 0;
        for (UUID viewer : viewers) {
            Player player = Bukkit.getPlayer(viewer);
            if (player == null) {
                viewers.remove(viewer);
                continue;
            }
            sendPacketToPlayer(player, nmsPacket);
            delivered++;
        }
        // Report this unbundled broadcast so the FMM packet sampler can account for direct sends
        // (no-op unless a sampler is actively observing).
        if (delivered > 0)
            com.magmaguy.easyminecraftgoals.internal.PacketSendObserver.observe(nmsPacket, delivered);
    }

    /**
     * Broadcasts two packets of one update in a single pass over the viewers: each viewer still gets
     * {@code first} and then {@code second}, as two {@link #sendPacketToAll} calls would send them, but
     * every viewer is resolved once. A null packet is skipped.
     */
    protected void sendPacketsToAll(Packet<?> first, Packet<?> second) {
        if (first == null || second == null) {
            sendPacketToAll(first);
            sendPacketToAll(second);
            return;
        }

        int delivered = 0;
        for (UUID viewer : viewers) {
            Player player = Bukkit.getPlayer(viewer);
            if (player == null) {
                viewers.remove(viewer);
                continue;
            }
            sendPacketToPlayer(player, first, second);
            delivered++;
        }
        if (delivered > 0) {
            com.magmaguy.easyminecraftgoals.internal.PacketSendObserver.observe(first, delivered);
            com.magmaguy.easyminecraftgoals.internal.PacketSendObserver.observe(second, delivered);
        }
    }

    /**
     * @deprecated Use sendPacketToAll or sendPacketToPlayer for clarity
     */
    @Deprecated
    protected void sendPacket(Player player, Packet<?>... nmsPackets) {
        sendPacketToPlayer(player, nmsPackets);
    }

    /**
     * @deprecated Use sendPacketToAll for clarity
     */
    @Deprecated
    protected void sendPacket(Packet<?> nmsPacket) {
        sendPacketToAll(nmsPacket);
    }

    //Create packet bundle
    @Override
    public PacketBundle createPacketBundle() {
        return new PacketBundle();
    }
}
