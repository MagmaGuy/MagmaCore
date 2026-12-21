package com.magmaguy.easyminecraftgoals.v1_21_R3.packets;

import com.magmaguy.easyminecraftgoals.internal.DamageIndicatorClamp;
import com.magmaguy.easyminecraftgoals.internal.PacketEntityInteractionManager;
import com.magmaguy.easyminecraftgoals.internal.PacketInteractionContext;
import com.magmaguy.easyminecraftgoals.internal.PacketNameTagTeams;
import io.netty.channel.*;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.RunningOnDifferentThreadException;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.v1_21_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Listens for ServerboundInteractPacket to detect when players interact with packet-only entities.
 * Injects a Netty channel handler into each player's connection pipeline.
 */
public class PacketInteractionListener implements Listener {

    private final Plugin plugin;
    private final String handlerName;
    private final Map<UUID, Channel> playerChannels = new ConcurrentHashMap<>();

    // Reflection fields for accessing packet data
    private static Field entityIdField;
    private static Field actionField;
    private static Field connectionField;
    private static Field channelField;

    // Reflection for outbound ClientboundLevelParticlesPacket clamping.
    // ClientboundLevelParticlesPacket is a regular (non-record) class with one
    // private final int field — `count` — so we mutate it in place rather than
    // rebuild the packet. Vanilla broadcasts share one packet instance across
    // every viewer's pipeline, so a single mutation suffices for all of them
    // (and concurrent re-mutations to the same cap value are idempotent).
    private static Field particleField;
    private static Field countField;

    static {
        try {
            // Get entityId field from ServerboundInteractPacket
            entityIdField = ServerboundInteractPacket.class.getDeclaredField("entityId");
            entityIdField.setAccessible(true);
        } catch (NoSuchFieldException e) {
            try {
                entityIdField = ServerboundInteractPacket.class.getDeclaredField("a");
                entityIdField.setAccessible(true);
            } catch (NoSuchFieldException ex) {
                ex.printStackTrace();
            }
        }

        try {
            // Get action field from ServerboundInteractPacket
            actionField = ServerboundInteractPacket.class.getDeclaredField("action");
            actionField.setAccessible(true);
        } catch (NoSuchFieldException e) {
            try {
                actionField = ServerboundInteractPacket.class.getDeclaredField("b");
                actionField.setAccessible(true);
            } catch (NoSuchFieldException ex) {
                ex.printStackTrace();
            }
        }

        // Find Connection field by type to handle obfuscated names
        for (Field f : ServerCommonPacketListenerImpl.class.getDeclaredFields()) {
            if (Connection.class.isAssignableFrom(f.getType())) {
                connectionField = f;
                connectionField.setAccessible(true);
                break;
            }
        }

        // Find channel field by type to handle obfuscated names
        for (Field f : Connection.class.getDeclaredFields()) {
            if (Channel.class.isAssignableFrom(f.getType())) {
                channelField = f;
                channelField.setAccessible(true);
                break;
            }
        }

        // Discover the particle and count fields on ClientboundLevelParticlesPacket so
        // we can read the particle type and clamp the count without hardcoding obfuscated
        // names. Prefer a field literally named "count" (Mojang-mapped runtimes); otherwise
        // fall back to the sole non-static int field. Crucially, if the count field can't be
        // resolved unambiguously we WARN — a previous silent no-op made the
        // damageIndicatorParticleCap setting look broken ("the cap does nothing") when the
        // field simply hadn't bound on that server version.
        try {
            Class<?> cls = ClientboundLevelParticlesPacket.class;
            java.util.List<Field> intFields = new java.util.ArrayList<>();
            for (Field f : cls.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() == int.class) {
                    intFields.add(f);
                } else if (particleField == null && ParticleOptions.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    particleField = f;
                }
            }
            for (Field f : intFields) {
                if (f.getName().equals("count")) { countField = f; break; }
            }
            if (countField == null && intFields.size() == 1) countField = intFields.get(0);
            if (countField != null) countField.setAccessible(true);

            if (countField == null && intFields.size() > 1) {
                StringBuilder names = new StringBuilder();
                for (Field f : intFields) names.append(f.getName()).append(' ');
                org.bukkit.Bukkit.getLogger().warning("[MagmaCore] Damage-indicator clamp: could not identify the particle count field on "
                        + cls.getName() + " (int fields: " + names.toString().trim()
                        + "). damageIndicatorParticleCap will have no effect on this server version — please report this.");
            } else if (countField == null || particleField == null) {
                org.bukkit.Bukkit.getLogger().warning("[MagmaCore] Damage-indicator clamp disabled on this server version "
                        + "(count/particle field unresolved); damageIndicatorParticleCap will have no effect.");
            }
        } catch (Throwable t) {
            // If reflection fails the clamp becomes a no-op; the rest of the listener
            // (inbound interactions) keeps working — but make the failure visible.
            particleField = null;
            countField = null;
            org.bukkit.Bukkit.getLogger().warning("[MagmaCore] Damage-indicator clamp failed to initialize: " + t
                    + "; damageIndicatorParticleCap will have no effect.");
        }
    }

    public PacketInteractionListener(Plugin plugin) {
        this.plugin = plugin;
        this.handlerName = "emg_packet_interaction_" + plugin.getName();
    }

    /**
     * Initializes the listener and injects into all online players.
     */
    public void initialize() {
        Bukkit.getPluginManager().registerEvents(this, plugin);

        // Inject into all currently online players
        for (Player player : Bukkit.getOnlinePlayers()) {
            injectPlayer(player);
        }
    }

    /**
     * Shuts down the listener and removes all injected handlers.
     */
    public void shutdown() {
        // Remove handlers from all players
        for (Player player : Bukkit.getOnlinePlayers()) {
            uninjectPlayer(player);
        }
        playerChannels.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        // Delay injection by 1 tick to ensure connection is fully established
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (event.getPlayer().isOnline()) {
                injectPlayer(event.getPlayer());
            }
        }, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        uninjectPlayer(event.getPlayer());
    }

    private void injectPlayer(Player player) {
        try {
            ServerPlayer serverPlayer = ((CraftPlayer) player).getHandle();
            ServerGamePacketListenerImpl packetListener = serverPlayer.connection;

            // Access the channel through reflection
            Channel channel = getChannel(packetListener);

            if (channel == null) {
                return;
            }

            // Remove existing handler if present
            if (channel.pipeline().get(handlerName) != null) {
                channel.pipeline().remove(handlerName);
            }

            // Add our handler before the packet_handler
            if (com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker.isBedrock(player))
                com.magmaguy.easyminecraftgoals.internal.PacketHeadHat.skipViewer(player.getUniqueId());
            channel.pipeline().addBefore("packet_handler", handlerName, new PacketHandler(player, serverPlayer));
            playerChannels.put(player.getUniqueId(), channel);

        } catch (Exception e) {
            plugin.getLogger().warning("Failed to inject packet handler for player " + player.getName() + ": " + e.getMessage());
        }
    }

    private Channel getChannel(ServerGamePacketListenerImpl packetListener) {
        try {
            if (connectionField != null && channelField != null) {
                Connection connection = (Connection) connectionField.get(packetListener);
                return (Channel) channelField.get(connection);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private void uninjectPlayer(Player player) {
        com.magmaguy.easyminecraftgoals.internal.PoseBacklog.clearViewer(player.getUniqueId());
        com.magmaguy.easyminecraftgoals.internal.PacketPassengerRegistry.clearViewer(player.getUniqueId());
        com.magmaguy.easyminecraftgoals.internal.PacketEquipmentVeil.clearViewer(player.getUniqueId());
        com.magmaguy.easyminecraftgoals.internal.PacketBarriers.clearViewer(player.getUniqueId());
        com.magmaguy.easyminecraftgoals.internal.PacketHeadHat.clearViewer(player.getUniqueId());
        com.magmaguy.easyminecraftgoals.internal.PacketNameTagTeams.clearViewer(player.getUniqueId());
        Channel channel = playerChannels.remove(player.getUniqueId());
        if (channel != null && channel.pipeline().get(handlerName) != null) {
            try {
                channel.pipeline().remove(handlerName);
            } catch (Exception ignored) {
                // Channel might already be closed
            }
        }
    }

    /**
     * Netty handler that intercepts incoming packets.
     */
    private class PacketHandler extends ChannelDuplexHandler {
        private final Player player;
        private final ServerPlayer serverPlayer;

        public PacketHandler(Player player, ServerPlayer serverPlayer) {
            this.player = player;
            this.serverPlayer = serverPlayer;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            if (msg instanceof ServerboundInteractPacket packet) {
                try {
                    int entityId = getEntityId(packet);
                    PacketInteractionContext interactionContext = getInteractionContext(packet);

                    PacketEntityInteractionManager interactionManager = PacketEntityInteractionManager.getInstance();
                    PacketEntityInteractionManager.Dispatch dispatch = interactionManager.captureDispatch(entityId);
                    if (dispatch != null) {
                        PacketEntityInteractionManager.PreparedInteraction prepared =
                                dispatch.prepare(interactionContext);
                        switch (prepared.decision()) {
                            case ROUTE -> {
                                routeInPacketOrder(packet.type(), prepared);
                                return;
                            }
                            case CONSUME -> {
                                return;
                            }
                            case PASS -> {
                                // Forward to the native server handler.
                            }
                        }
                    }
                } catch (Exception e) {
                    // If anything goes wrong, let the packet through normally
                    e.printStackTrace();
                }
            }

            // Pass packet to next handler
            super.channelRead(ctx, msg);
        }

        private void routeInPacketOrder(
                PacketType<? extends Packet<ServerGamePacketListener>> packetType,
                PacketEntityInteractionManager.PreparedInteraction prepared) {
            Packet<ServerGamePacketListener> routed = new Packet<>() {
                @Override
                public PacketType<? extends Packet<ServerGamePacketListener>> type() {
                    return packetType;
                }

                @Override
                public void handle(ServerGamePacketListener listener) {
                    PacketUtils.ensureRunningOnSameThread(this, listener, (ServerLevel) serverPlayer.level());
                    if (plugin.isEnabled() && player.isOnline()) {
                        try {
                            prepared.route(player);
                        } catch (Throwable failure) {
                            // Keep plugin callback failures out of the native packet error path.
                            plugin.getLogger().log(Level.SEVERE,
                                    "Failed to route packet entity interaction for " + player.getName(), failure);
                        }
                    }
                }
            };
            try {
                // Join the native packet queue directly. Sending this wrapper through
                // Netty would hide the original packet type from other plugin handlers.
                routed.handle(serverPlayer.connection);
            } catch (RunningOnDifferentThreadException scheduled) {
                // PacketUtils enqueued the callback, as it does for native packets.
            }
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof ClientboundLevelParticlesPacket particlesPacket) {
                msg = maybeClampDamageIndicator(particlesPacket);
            }
            if (msg instanceof ClientboundSetPlayerTeamPacket teamPacket) restoreHeldEntries(ctx, teamPacket);
            if (msg instanceof net.minecraft.network.protocol.Packet<?> packet) {
                UUID viewer = player.getUniqueId();
                packet = EquipmentPackets.veil(viewer, HeadHatPackets.apply(viewer, PassengerPackets.compose(viewer, packet)));
                msg = BarrierPackets.apply(viewer, packet);
            }
            super.write(ctx, msg, promise);
        }

        /** Mirrors a team packet for this viewer, first returning entries our name-tag team took from its team. */
        private void restoreHeldEntries(ChannelHandlerContext ctx, ClientboundSetPlayerTeamPacket packet) {
            ClientboundSetPlayerTeamPacket.Action playerAction = packet.getPlayerAction();
            for (String entry : PacketNameTagTeams.observe(player.getUniqueId(), packet.getName(),
                    packet.getTeamAction() == ClientboundSetPlayerTeamPacket.Action.REMOVE,
                    playerAction == ClientboundSetPlayerTeamPacket.Action.ADD,
                    playerAction == ClientboundSetPlayerTeamPacket.Action.REMOVE, packet.getPlayers()))
                ctx.write(ClientboundSetPlayerTeamPacket.createPlayerPacket(
                        new PlayerTeam(new Scoreboard(), packet.getName()), entry, ClientboundSetPlayerTeamPacket.Action.ADD));
        }
    }

    /**
     * If the packet is a damage-indicator particle burst exceeding the configured
     * cap, returns a replacement packet carrying the capped count. The vanilla
     * packet stores its count in a {@code final} field, so mutating that field
     * reflectively is not guaranteed to affect the value later serialized by
     * the JVM. Rebuilding the packet makes the clamped value authoritative.
     */
    private static ClientboundLevelParticlesPacket maybeClampDamageIndicator(ClientboundLevelParticlesPacket packet) {
        int cap = DamageIndicatorClamp.getMaxParticles();
        if (cap <= 0) return packet;
        if (countField == null || particleField == null) return packet;

        try {
            ParticleOptions particle = (ParticleOptions) particleField.get(packet);
            if (particle == null || particle.getType() != ParticleTypes.DAMAGE_INDICATOR) return packet;

            int count = countField.getInt(packet);
            if (count <= cap) return packet;

            return new ClientboundLevelParticlesPacket(
                    particle, packet.isOverrideLimiter(), packet.alwaysShow(),
                    packet.getX(), packet.getY(), packet.getZ(),
                    packet.getXDist(), packet.getYDist(), packet.getZDist(),
                    packet.getMaxSpeed(), cap);
        } catch (Throwable t) {
            // Fail open: if reconstruction fails, the original packet still goes through.
            return packet;
        }
    }

    private static int getEntityId(ServerboundInteractPacket packet) {
        try {
            if (entityIdField != null) {
                return entityIdField.getInt(packet);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return -1;
    }

    private static PacketInteractionContext getInteractionContext(ServerboundInteractPacket packet) {
        PacketInteractionContext[] context = {null};
        packet.dispatch(new ServerboundInteractPacket.Handler() {
            @Override
            public void onAttack() {
                context[0] = PacketInteractionContext.attack();
            }

            @Override
            public void onInteraction(InteractionHand hand) {
                context[0] = PacketInteractionContext.interact(toEquipmentSlot(hand));
            }

            @Override
            public void onInteraction(InteractionHand hand, Vec3 interactionLocation) {
                context[0] = PacketInteractionContext.interactAt(toEquipmentSlot(hand));
            }
        });
        if (context[0] == null) {
            throw new IllegalStateException("Interaction packet did not dispatch an action");
        }
        return context[0];
    }

    private static EquipmentSlot toEquipmentSlot(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? EquipmentSlot.HAND : EquipmentSlot.OFF_HAND;
    }
}
