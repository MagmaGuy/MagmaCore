package com.magmaguy.easyminecraftgoals;

import com.magmaguy.magmacore.ai.MindActionSink;
import com.magmaguy.magmacore.ai.MindFailureListener;
import com.magmaguy.magmacore.ai.MindHost;
import com.magmaguy.easyminecraftgoals.constants.OverridableWanderPriority;
import com.magmaguy.easyminecraftgoals.customentity.BukkitCustomEntity;
import com.magmaguy.easyminecraftgoals.customentity.BukkitCustomEntityImpl;
import com.magmaguy.easyminecraftgoals.customentity.CustomEntityDefinition;
import com.magmaguy.easyminecraftgoals.customentity.CustomEntityLifecycleHook;
import com.magmaguy.easyminecraftgoals.customentity.CustomEntityPropertySchema;
import com.magmaguy.easyminecraftgoals.customentity.CustomEntityViewerHook;
import com.magmaguy.easyminecraftgoals.customentity.FakeCustomEntity;
import com.magmaguy.easyminecraftgoals.customentity.FakeCustomEntityImpl;
import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.easyminecraftgoals.internal.AbstractWanderBackToPoint;
import com.magmaguy.easyminecraftgoals.internal.DamageIndicatorClamp;
import com.magmaguy.easyminecraftgoals.internal.FakeItem;
import com.magmaguy.easyminecraftgoals.internal.FakeItemSettings;
import com.magmaguy.easyminecraftgoals.internal.FakeText;
import com.magmaguy.easyminecraftgoals.internal.FakeTextSettings;
import com.magmaguy.easyminecraftgoals.internal.PacketEntityInterface;
import com.magmaguy.easyminecraftgoals.internal.PacketEntityInteractionManager;
import com.magmaguy.easyminecraftgoals.internal.PacketInteractionEntity;
import com.magmaguy.easyminecraftgoals.internal.PacketModelEntity;
import com.magmaguy.easyminecraftgoals.internal.pathfinding.LongRangePathfindingHandle;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.EntityType;
import org.bukkit.plugin.Plugin;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.Objects;
import java.util.Optional;

public abstract class NMSAdapter {
    /** Grants ordinary bow/crossbow ammunition while retaining the native item-use and projectile paths. */
    public com.magmaguy.easyminecraftgoals.ammunition.RangedAmmunition grantOrdinaryAmmunition(
            org.bukkit.plugin.Plugin plugin, java.util.function.Predicate<org.bukkit.entity.Player> eligible) {
        throw new UnsupportedOperationException("Native ammunition is not supported by this adapter");
    }

    /** Effective native consumption duration, including material defaults; -1 for non-consumables. */
    public float getConsumptionSeconds(ItemStack item) {
        throw new UnsupportedOperationException("Consumption duration is unavailable on this adapter");
    }

    /** Returns a copy with only consumption duration changed, preserving native effects and animation. */
    public ItemStack withConsumptionSeconds(ItemStack item, float seconds) {
        throw new UnsupportedOperationException("Consumption duration is unavailable on this adapter");
    }

    /** A native copy of the item, for packets the adapter writes; callers outside the adapter keep it opaque. */
    public Object nativeItemCopy(ItemStack item) {
        throw new UnsupportedOperationException("Native item copies are unavailable on this adapter");
    }

    /**
     * Delivers a living attacker or owned arrow hit through native damage and Bukkit events,
     * bypassing only this invocation's hit cooldown. Does not clear the target's immunity state.
     * Cancellation, armor, invulnerability, attribution and normal subsequent hits stay native.
     */
    public abstract void damageWithoutCooldown(LivingEntity target, double amount, Entity source);

    /** Returns the remaining native hit cooldown, independently of other invulnerability timers. */
    public int getDamageCooldownTicks(LivingEntity entity) {
        return entity.getNoDamageTicks();
    }

    /** Changes only the native hit cooldown; the previous hit amount and other immunity remain unchanged. */
    public void setDamageCooldownTicks(LivingEntity entity, int ticks) {
        entity.setNoDamageTicks(ticks);
    }

    /**
     * The highest value the running server lets the max health attribute take, or -1 when this adapter
     * cannot read it. Paper 26.4 dropped spigot.yml and SpigotConfig, so there the attribute is the only place
     * that holds the cap.
     */
    public double getMaxHealthCap() {
        return -1D;
    }

    /**
     * Raises the running server's max health cap to {@code cap}; a higher cap is left alone. It lasts until the
     * server stops. Returns whether the server now allows {@code cap}.
     */
    public boolean raiseMaxHealthCap(double cap) {
        return false;
    }

    /**
     * Creates the version-specific native Mind host. Every supported adapter uses the shared
     * native runtime compiled against its own Minecraft mappings.
     */
    public MindHost createMindHost(MindFailureListener failureListener) {
        if (NMSManager.pluginProvider == null) {
            throw new IllegalStateException("NMSManager must be initialized before creating a Mind host");
        }
        return createMindHost(
                new NamespacedKey(NMSManager.pluginProvider, "native_mind"),
                failureListener);
    }

    /**
     * Creates a native Mind host with a stable owner identity persisted on every carrier. Separate
     * shaded MagmaCore hosts must use different identities.
     */
    public MindHost createMindHost(NamespacedKey hostIdentity, MindFailureListener failureListener) {
        return createMindHost(hostIdentity, failureListener, MindActionSink.rejecting());
    }

    /**
     * Creates a native Mind host with a synchronous semantic action sink. The sink runs on the
     * server thread inside the requesting Mind callback's execution budget.
     */
    public MindHost createMindHost(
            NamespacedKey hostIdentity,
            MindFailureListener failureListener,
            MindActionSink actionSink) {
        Objects.requireNonNull(hostIdentity, "hostIdentity");
        Objects.requireNonNull(failureListener, "failureListener");
        Objects.requireNonNull(actionSink, "actionSink");
        throw new UnsupportedOperationException("Native mind bodies are not supported by this adapter");
    }

    /**
     * Returns whether an entity is any MagmaCore native mind carrier. This read-only discriminator
     * is safe during the synchronous spawn event. Rehydration and marker mutation still require
     * the exact host identity supplied when the Mind host was created.
     */
    public boolean isMindBody(Entity entity) {
        return false;
    }

    /** Stops all native mind sessions while retaining their rehydration markers. */
    public void shutdownMindHost() {
    }

    /**
     * Simply makes an entity move to a point.
     *
     * @param livingEntity   The entity to move
     * @param speedModifier  The speed modifier. Set 1.0 for the base movement speed attribute.
     * @param targetLocation The target location
     * @return Whether the objective is reachable.
     */
    public abstract boolean move(LivingEntity livingEntity, double speedModifier, Location targetLocation);

    /**
     * Temporarily makes a pathfinding entity flee from a threat while leaving its permanent goals,
     * combat target, and AI flags untouched. Unsupported adapters and entity types fail closed.
     */
    public Optional<TransientMovementOverride> beginFlee(
            LivingEntity livingEntity,
            Location threatLocation,
            double speedModifier) {
        Objects.requireNonNull(livingEntity, "livingEntity");
        Objects.requireNonNull(threatLocation, "threatLocation");
        return Optional.empty();
    }

    /**
     * Creates one reusable, interruptible navigation handle for an existing mob. Long destinations
     * are resolved into bounded native legs without loading chunks. Unsupported entity types fail closed.
     */
    public final Optional<PathfindingHandle> createPathfindingHandle(LivingEntity livingEntity) {
        Objects.requireNonNull(livingEntity, "livingEntity");
        final OverridableWanderPriority priority;
        try {
            priority = OverridableWanderPriority.valueOf(livingEntity.getType().name());
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
        return createPathfindingHandle(livingEntity, priority.priority)
                .map(nativeHandle -> new LongRangePathfindingHandle(livingEntity, nativeHandle));
    }

    /** Implemented by adapters that can install native goals on the supplied entity. */
    protected Optional<PathfindingHandle> createPathfindingHandle(LivingEntity livingEntity, int priority) {
        return Optional.empty();
    }

    /**
     * Removes vanilla goals and brain behaviors from a mob without disabling its pathfinding AI.
     * This is primarily used for plugin-owned NPC bodies before installing a replacement goal.
     */
    public boolean removeFreeWill(LivingEntity livingEntity) {
        Objects.requireNonNull(livingEntity, "livingEntity");
        return false;
    }

    /** Checks the entity-ticking chunk level without loading the destination chunk. */
    public boolean isPositionEntityTicking(Location location) {
        Objects.requireNonNull(location, "location");
        return false;
    }

    public abstract AbstractWanderBackToPoint wanderBackToPoint(LivingEntity livingEntity,
                                                       Location blockLocation,
                                                       double maximumDistanceFromPoint,
                                                       int maxDurationTicks,
                                                       OverridableWanderPriority overridableWanderPriority);

    /**
     * Sets a custom hitbox size for an entity
     * @param entity The entity whose hitbox is about to get resized
     * @param width Width of the hitbox. Sets the X and Z axis at the same time, that's a Minecraft limitation
     * @param height The height of the hitbox, has to be lower than 64.
     * @param fixed Whether the hitbox can scale
     * @return whether the entity now has that box. Minecraft rebuilds an entity's box from its type whenever its
     * scale or pose changes, which drops this one; the entity keeps its own passenger and name tag points.
     */
    public abstract boolean setCustomHitbox(Entity entity, float width, float height, boolean fixed);

    /**
     * Gives the entity back the box its type, pose and scale give it, dropping a box from
     * {@link #setCustomHitbox}.
     *
     * @return whether this server version could reset it
     */
    public boolean resetHitbox(Entity entity) {
        return false;
    }

    public abstract float getBodyRotation(Entity entity);

    /**
     * Where one of a wither's side heads looks, as {yaw, pitch} in degrees with Minecraft's yaw and a positive pitch
     * looking down. Head 0 is the wither's right head, the client's {@code right_head}; head 1 its left,
     * {@code left_head}. Each side head turns toward its own target, and the client draws it turned by its yaw less
     * the body's yaw and by its pitch, as it draws a mob's head. Null when the entity is no wither, the head is
     * neither side head, or this server version cannot tell.
     */
    public float[] getWitherHeadRotation(org.bukkit.entity.LivingEntity wither, int head) {
        return null;
    }

    /**
     * Where the client seats the passenger at {@code passengerIndex} on {@code vehicle}, relative to the
     * vehicle's position: its passenger attachment for that index, scaled with the entity and rotated by its
     * yaw, exactly as the client's {@code positionRider} computes it. Null when this version cannot tell.
     */
    public org.bukkit.util.Vector getPassengerSeatOffset(Entity vehicle, int passengerIndex) {
        return null;
    }

    /**
     * Moves a vehicle its rider's client steers, such as a saddled horse or nautilus, to a position, carrying its
     * passengers along, which Bukkit's teleport refuses for an entity with passengers. The rider's client moves such
     * a vehicle itself and ignores the position the server tracks for it, so with {@code tellRider} the rider is sent
     * the vehicle correction vanilla sends when it rejects a move: their client snaps the vehicle there and steers
     * on from that point. Without it only the server's copy moves, until the client's next move puts it back. False
     * when this version cannot move it, and then nothing has changed.
     */
    public boolean moveSteeredVehicle(Entity vehicle, double x, double y, double z, boolean tellRider) {
        return false;
    }

    /**
     * Gives a vehicle its rider's client steers a velocity, by telling that client alone: it takes the velocity as
     * the vehicle's own and moves on from it. The server's own copy of the vehicle's velocity is left as it is.
     * <p>
     * Bukkit's setVelocity changes that copy and lets the server's entity tracker send it. The server holds the
     * velocity of a vehicle it does not steer at zero, so its copy is zero again a tick later, and the tracker,
     * which sends a velocity whenever the copy has changed, sends that zero to everyone who sees the vehicle, its
     * rider included, at its next update 1 to 3 ticks on. In water the rider's steering builds the speed up again;
     * in the air nothing does, and a vehicle sent off on a hop stopped dead in the middle of it.
     * <p>
     * False when this version cannot, or when no player steers the vehicle; nothing has been sent then.
     */
    public boolean pushSteeredVehicle(Entity vehicle, org.bukkit.util.Vector velocity) {
        return false;
    }

    /**
     * Turns an entity to a view at once, with nothing left to turn through: its yaw and pitch, a living entity's
     * body and head, and the copies of each that Minecraft keeps from the tick before. Bukkit's setRotation leaves
     * the head's copy from the tick before as it was, 0 on an entity that has not ticked yet. A horse turns whoever
     * it seats to its view at the start of the tick, which is that copy, so a rider seated on a horse spawned in the
     * same tick was turned to face south whichever way the horse had been set to face. False when this version
     * cannot, and then nothing has changed.
     */
    public boolean snapRotation(Entity entity, float yaw, float pitch) {
        return false;
    }

    /**
     * The horizontal distance within which the server's entity tracker sends {@code entity} to {@code viewer}: its
     * tracking range, raised by its passengers' ranges and capped by the viewer's view distance, exactly as the
     * tracker computes it. The tracker also needs the entity's chunk loaded for the viewer and the viewer allowed
     * to see it. -1 when this version cannot tell or the entity is not tracked.
     */
    public double getTrackingDistance(Entity entity, org.bukkit.entity.Player viewer) {
        return -1;
    }

    /**
     * The tracking range in blocks the server's entity tracker starts from for {@code entity}, before its passengers
     * raise it and each viewer's view distance caps it ({@link #getTrackingDistance}). -1 when this version cannot
     * tell or the entity is not tracked.
     */
    public int getTrackingRange(Entity entity) {
        return -1;
    }

    /**
     * Sets the tracking range {@link #getTrackingRange} reads, so the server sends {@code entity} as far as
     * {@code range} blocks whatever its type's configured range, and rechecks which players track it at once. A
     * negative range restores the configured one. The range lasts as long as the entity's tracker: a chunk reload or
     * a change of world gives it a new one at the configured range. Primary thread only. False when this version
     * cannot change it or the entity is not tracked.
     */
    public boolean setTrackingRange(Entity entity, int range) {
        return false;
    }

    /**
     * Sends {@code viewer} a client-only scoreboard team named {@code teamName} whose single member is
     * {@code member} with name tags always visible, which keeps that player's name while something rides
     * them; {@code create} false removes the team again. Versions without the packet do nothing.
     */
    public void sendNameTagTeam(org.bukkit.entity.Player viewer, String teamName, String member, boolean create) {
    }

    public abstract PacketModelEntity createPacketArmorStandEntity(Location location);

    public abstract PacketModelEntity createPacketDisplayEntity(Location location);

    public abstract void doNotMove(LivingEntity livingEntity);

    /**
     * Makes a mob wander back to a point when it reaches a certain distance from that point, acting as a leash.
     * Please note that not all mobs in minecraft are able to pathfind - mobs like slimes can't. This leash can be
     * set to teleport them back, but if they're not set to teleport and they are set to walk back they will be unable
     * to do anything.
     * Pathfinding entities should extend Creature from the Spigot API. Non-creature entities are only allowable here
     * under the assumption that they will be set to teleport.
     *
     * @param livingEntity             Entity to leash
     * @param blockLocation            Location to leash to
     * @param maximumDistanceFromPoint Maximum distance before the leash is applied
     * @param maxDurationTicks         Maximum duration of the navigation resulting form the leash
     * @return The instance of the WanderBackToPoint. Can be used in a builder pattern!
     */
    @Nullable
    public AbstractWanderBackToPoint wanderBackToPoint(@NonNull LivingEntity livingEntity,
                                                       @NonNull Location blockLocation,
                                                       double maximumDistanceFromPoint,
                                                       int maxDurationTicks) {
        OverridableWanderPriority overridableWanderPriority;
        try {
            overridableWanderPriority = OverridableWanderPriority.valueOf(livingEntity.getType().name());
        } catch (Exception ex) {
            NMSManager.pluginProvider.getLogger().warning("[EasyMinecraftPathfinding] Attempted to assign return point to entity type " + livingEntity.getType().name() + " which is not a currently accepted entity type!");
            return null;
        }
        return wanderBackToPoint(
                livingEntity,
                blockLocation,
                maximumDistanceFromPoint,
                maxDurationTicks,
                overridableWanderPriority);
    }

    public boolean canReach(LivingEntity livingEntity, Location location){
        //Gets overriden by the correct adapter
        return false;
    }

    /** Native placement retaining chunk, lighting, save and client-update bookkeeping. Call on the server thread. */
    public abstract void setBlockInNativeDataPalette(World world, int x, int y, int z, BlockData blockData, boolean applyPhysics);

    public abstract AbstractPacketBundle createPacketBundle();

    /**
     * Creates a generic packet entity of the specified type.
     * The entity exists only in packets - not added to the world.
     * Use getBukkitEntity() to modify properties, then syncMetadata() to update viewers.
     * All MagmaCore-supported adapters are expected to implement this.
     *
     * @param entityType The Bukkit entity type to create
     * @param location   The spawn location
     * @return A packet entity that can be shown to players
     */
    public PacketEntityInterface createPacketEntity(EntityType entityType, Location location) {
        throw new UnsupportedOperationException("createPacketEntity is not supported by this adapter");
    }

    /**
     * Sends one viewer the passengers of a packet-only vehicle. The server's own entities do not change,
     * so a seated player still has no vehicle on the server.
     */
    public void sendPacketPassengers(org.bukkit.entity.Player viewer, int vehicleEntityId, int[] passengerEntityIds) {
        throw new UnsupportedOperationException("Packet passengers are not supported by this adapter");
    }

    /**
     * Moves a player on the server without sending the client a position or firing movement events.
     * For riders of packet-only vehicles: their clients follow the vehicle and report no position.
     */
    public void setServerPosition(org.bukkit.entity.Player player, Location location) {
        throw new UnsupportedOperationException("Server-side player positioning is not supported by this adapter");
    }

    /**
     * Creates a packet-only custom visual entity. Java viewers receive the carrier
     * entity packets directly; Bedrock viewers first receive the registered custom
     * Bedrock definition id through the active BedrockCustomEntityBridge.
     */
    public FakeCustomEntity createFakeCustomEntity(Location location, CustomEntityDefinition definition) {
        return new FakeCustomEntityImpl(this, location, definition);
    }

    public FakeCustomEntity.Builder fakeCustomEntityBuilder() {
        return new FakeCustomEntityBuilderImpl(this);
    }

    /**
     * Creates a custom Bedrock presentation bound to an existing Bukkit entity.
     * The Bukkit entity remains the authoritative server entity for AI,
     * targeting, damage, persistence and events. Call
     * {@link BukkitCustomEntity#prepareSpawnFor(org.bukkit.entity.Player)}
     * before Bedrock viewers receive the entity spawn packet.
     */
    public BukkitCustomEntity createBukkitCustomEntity(Entity entity, CustomEntityDefinition definition) {
        return new BukkitCustomEntityImpl(entity, definition);
    }

    public BukkitCustomEntity.Builder bukkitCustomEntityBuilder() {
        return new BukkitCustomEntityBuilderImpl(this);
    }

    /**
     * Creates a packet-only Interaction entity for detecting player clicks.
     * The entity exists only in packets - it's invisible but clickable.
     * Use setRightClickCallback/setLeftClickCallback to handle interactions.
     *
     * @param location The spawn location
     * @param width    The width (and depth) of the interaction hitbox
     * @param height   The height of the interaction hitbox
     * @return A packet interaction entity that can receive click events
     */
    public PacketInteractionEntity createPacketInteractionEntity(Location location, float width, float height) {
        throw new UnsupportedOperationException("createPacketInteractionEntity is only supported in Minecraft 1.21.11+");
    }

    /**
     * Initializes the packet interaction listener for detecting clicks on packet-only entities.
     * This should be called once during plugin startup after the NMSAdapter is loaded.
     * Default implementation does nothing - version-specific adapters should override.
     *
     * @param plugin The plugin instance
     */
    public void initializePacketInteractionListener(Plugin plugin) {
        // Default no-op - version-specific adapters override this
    }

    /**
     * Shuts down the packet interaction listener.
     * Default implementation does nothing - version-specific adapters should override.
     */
    public void shutdownPacketInteractionListener() {
        // Default no-op
        PacketEntityInteractionManager.getInstance().shutdown();
        com.magmaguy.easyminecraftgoals.internal.PoseBacklog.clear();
        com.magmaguy.easyminecraftgoals.internal.PacketHeadHat.clear();
    }

    /**
     * Sets the maximum number of {@code DAMAGE_INDICATOR} particles that
     * outbound {@code ClientboundLevelParticlesPacket} packets may carry.
     * <p>
     * Vanilla {@code Player.attack(Entity)} spawns one particle per two HP of
     * damage dealt and packs the count into a single packet, so plugins that
     * scale player melee damage into the millions broadcast packets that ask
     * the client to instantiate hundreds of thousands of particles locally and
     * freeze. Setting a small positive cap (e.g. {@code 16}) collapses the
     * visual to a normal-looking puff without altering damage or any other
     * game state. Pass {@code 0} or a negative value to disable.
     * <p>
     * Only takes effect on server versions whose adapter installs the netty
     * write interceptor (currently 1.21+).
     */
    public void setDamageIndicatorParticleCap(int max) {
        DamageIndicatorClamp.setMaxParticles(max);
    }

    public int getDamageIndicatorParticleCap() {
        return DamageIndicatorClamp.getMaxParticles();
    }

    /**
     * Hides the numeric score column for a sidebar objective while keeping score values available
     * for ordering. Supported on modern versions with scoreboard number formats.
     */
    public boolean hideScoreboardNumbers(org.bukkit.scoreboard.Objective objective) {
        return false;
    }

    /**
     * Creates a FakeText that automatically uses TextDisplay for Java Edition players
     * and ArmorStand for Bedrock Edition players.
     *
     * @param location The spawn location
     * @param settings The text display settings
     * @return A FakeText instance
     */
    public abstract FakeText createFakeText(Location location, FakeTextSettings settings);

    /**
     * Creates a builder for FakeText with customizable styling options.
     *
     * @return A new FakeText.Builder
     */
    public FakeText.Builder fakeTextBuilder() {
        return new FakeTextBuilderImpl(this);
    }

    /**
     * Checks if FakeItem is supported on this server version.
     * FakeItem requires Minecraft 1.21.4+.
     *
     * @return true if FakeItem is supported, false otherwise
     */
    public boolean supportsFakeItems() {
        return false;
    }

    /**
     * Creates a FakeItem that displays an item visually without being pickable.
     * Uses ItemDisplay for visual representation.
     *
     * @param location The spawn location
     * @param settings The item display settings
     * @return A FakeItem instance
     */
    public FakeItem createFakeItem(Location location, FakeItemSettings settings) {
        throw new UnsupportedOperationException("createFakeItem is only supported in Minecraft 1.21.4+");
    }

    /**
     * Creates a builder for FakeItem with customizable options.
     *
     * @return A new FakeItem.Builder
     */
    public FakeItem.Builder fakeItemBuilder() {
        return new FakeItemBuilderImpl(this);
    }

    /**
     * Default implementation of FakeText.Builder.
     */
    private static class FakeTextBuilderImpl implements FakeText.Builder {
        private final NMSAdapter adapter;
        private final FakeTextSettings settings = new FakeTextSettings();

        FakeTextBuilderImpl(NMSAdapter adapter) {
            this.adapter = adapter;
        }

        @Override
        public FakeText.Builder text(String text) {
            settings.setText(text);
            return this;
        }

        @Override
        public FakeText.Builder backgroundColor(org.bukkit.Color color) {
            settings.setBackgroundColor(color);
            return this;
        }

        @Override
        public FakeText.Builder backgroundColor(int argb) {
            settings.setBackgroundArgb(argb);
            return this;
        }

        @Override
        public FakeText.Builder textOpacity(byte opacity) {
            settings.setTextOpacity(opacity);
            return this;
        }

        @Override
        public FakeText.Builder billboard(org.bukkit.entity.Display.Billboard billboard) {
            settings.setBillboard(billboard);
            return this;
        }

        @Override
        public FakeText.Builder alignment(FakeText.TextAlignment alignment) {
            settings.setAlignment(alignment);
            return this;
        }

        @Override
        public FakeText.Builder shadow(boolean shadow) {
            settings.setShadow(shadow);
            return this;
        }

        @Override
        public FakeText.Builder seeThrough(boolean seeThrough) {
            settings.setSeeThrough(seeThrough);
            return this;
        }

        @Override
        public FakeText.Builder lineWidth(int width) {
            settings.setLineWidth(width);
            return this;
        }

        @Override
        public FakeText.Builder viewRange(float range) {
            settings.setViewRange(range);
            return this;
        }

        @Override
        public FakeText.Builder teleportDuration(int ticks) {
            settings.setTeleportDuration(ticks);
            return this;
        }

        @Override
        public FakeText.Builder scale(float scale) {
            settings.setScale(scale);
            return this;
        }

        @Override
        public FakeText.Builder translation(float x, float y, float z) {
            settings.setTranslation(x, y, z);
            return this;
        }

        @Override
        public FakeText.Builder viewerFilter(java.util.function.Predicate<org.bukkit.entity.Player> viewerFilter) {
            settings.setViewerFilter(viewerFilter);
            return this;
        }

        @Override
        public FakeText build(Location location) {
            return adapter.createFakeText(location, settings);
        }
    }

    /**
     * Default implementation of FakeItem.Builder.
     */
    private static class FakeItemBuilderImpl implements FakeItem.Builder {
        private final NMSAdapter adapter;
        private final FakeItemSettings settings = new FakeItemSettings();

        FakeItemBuilderImpl(NMSAdapter adapter) {
            this.adapter = adapter;
        }

        @Override
        public FakeItem.Builder itemStack(ItemStack itemStack) {
            settings.setItemStack(itemStack);
            return this;
        }

        @Override
        public FakeItem.Builder billboard(org.bukkit.entity.Display.Billboard billboard) {
            settings.setBillboard(billboard);
            return this;
        }

        @Override
        public FakeItem.Builder scale(float scale) {
            settings.setScale(scale);
            return this;
        }

        @Override
        public FakeItem.Builder viewRange(float range) {
            settings.setViewRange(range);
            return this;
        }

        @Override
        public FakeItem.Builder glowing(boolean glowing) {
            settings.setGlowing(glowing);
            return this;
        }

        @Override
        public FakeItem.Builder customName(String name) {
            settings.setCustomName(name);
            return this;
        }

        @Override
        public FakeItem.Builder customNameVisible(boolean visible) {
            settings.setCustomNameVisible(visible);
            return this;
        }

        @Override
        public FakeItem build(Location location) {
            return adapter.createFakeItem(location, settings);
        }
    }

    private static class FakeCustomEntityBuilderImpl implements FakeCustomEntity.Builder {
        private final NMSAdapter adapter;
        private final CustomEntityDefinition.Builder definitionBuilder =
                CustomEntityDefinition.builder("magmacore:custom_entity");

        FakeCustomEntityBuilderImpl(NMSAdapter adapter) {
            this.adapter = adapter;
        }

        @Override
        public FakeCustomEntity.Builder identifier(String identifier) {
            definitionBuilder.identifier(identifier);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder carrierEntityType(EntityType entityType) {
            definitionBuilder.carrierEntityType(entityType);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder dimensions(float width, float height) {
            definitionBuilder.dimensions(width, height);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder scale(float scale) {
            definitionBuilder.scale(scale);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder color(Integer color) {
            definitionBuilder.color(color);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder variant(Integer variant) {
            definitionBuilder.variant(variant);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder tracked(boolean tracked) {
            definitionBuilder.tracked(tracked);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder propertySchema(CustomEntityPropertySchema schema) {
            definitionBuilder.propertySchema(schema);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder onShow(CustomEntityViewerHook showHook) {
            definitionBuilder.onShow(showHook);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder onHide(CustomEntityViewerHook hideHook) {
            definitionBuilder.onHide(hideHook);
            return this;
        }

        @Override
        public FakeCustomEntity.Builder onRemove(CustomEntityLifecycleHook removeHook) {
            definitionBuilder.onRemove(removeHook);
            return this;
        }

        @Override
        public FakeCustomEntity build(Location location) {
            return adapter.createFakeCustomEntity(location, definitionBuilder.build());
        }
    }

    private static class BukkitCustomEntityBuilderImpl implements BukkitCustomEntity.Builder {
        private final NMSAdapter adapter;
        private final CustomEntityDefinition.Builder definitionBuilder =
                CustomEntityDefinition.builder("magmacore:custom_entity");
        private boolean carrierEntityTypeSet;

        BukkitCustomEntityBuilderImpl(NMSAdapter adapter) {
            this.adapter = adapter;
        }

        @Override
        public BukkitCustomEntity.Builder identifier(String identifier) {
            definitionBuilder.identifier(identifier);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder carrierEntityType(EntityType entityType) {
            definitionBuilder.carrierEntityType(entityType);
            carrierEntityTypeSet = true;
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder dimensions(float width, float height) {
            definitionBuilder.dimensions(width, height);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder scale(float scale) {
            definitionBuilder.scale(scale);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder color(Integer color) {
            definitionBuilder.color(color);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder variant(Integer variant) {
            definitionBuilder.variant(variant);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder tracked(boolean tracked) {
            definitionBuilder.tracked(tracked);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder propertySchema(CustomEntityPropertySchema schema) {
            definitionBuilder.propertySchema(schema);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder onShow(CustomEntityViewerHook showHook) {
            definitionBuilder.onShow(showHook);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder onHide(CustomEntityViewerHook hideHook) {
            definitionBuilder.onHide(hideHook);
            return this;
        }

        @Override
        public BukkitCustomEntity.Builder onRemove(CustomEntityLifecycleHook removeHook) {
            definitionBuilder.onRemove(removeHook);
            return this;
        }

        @Override
        public BukkitCustomEntity build(Entity entity) {
            if (entity == null) throw new IllegalArgumentException("entity cannot be null");
            if (!carrierEntityTypeSet) {
                definitionBuilder.carrierEntityType(entity.getType());
            }
            return adapter.createBukkitCustomEntity(entity, definitionBuilder.build());
        }
    }

}
