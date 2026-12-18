package com.magmaguy.easyminecraftgoals.internal;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.util.EulerAngle;

public interface PacketModelEntity extends PacketEntityInterface {
    void sendLocationAndRotationPacket(Location location, EulerAngle eulerAngle);

    void sendLocationAndRotationAndScalePacket(Location location, EulerAngle eulerAngle, float scale);

    default void sendLocationAndRotationAndScalePacket(Location location, EulerAngle eulerAngle, float scaleX, float scaleY, float scaleZ) {
        sendLocationAndRotationAndScalePacket(location, eulerAngle, scaleX);
    }

    AbstractPacketBundle generateLocationAndRotationAndScalePackets(AbstractPacketBundle packetBundle, Location location, EulerAngle eulerAngle, float scale);

    default AbstractPacketBundle generateLocationAndRotationAndScalePackets(AbstractPacketBundle packetBundle, Location location, EulerAngle eulerAngle, float scaleX, float scaleY, float scaleZ) {
        return generateLocationAndRotationAndScalePackets(packetBundle, location, eulerAngle, scaleX);
    }

    default void initializeModel(Location location, int modelID) {
        throw new UnsupportedOperationException("Integer modelID not supported by this implementation.");
    }

    default void initializeModel(Location location, String modelID) {
        throw new UnsupportedOperationException("String modelID not supported by this implementation.");
    }

    /**
     * Shows one part of an item model that holds several, such as one bone of a model whose bones share an
     * item definition. {@code part} is sent as the item's custom model data string at index 0, where the
     * definition's {@code minecraft:select} on {@code minecraft:custom_model_data} picks the matching case.
     * Tinting works as for {@link #initializeModel(Location, String)}.
     */
    default void initializeModel(Location location, String modelID, String part) {
        throw new UnsupportedOperationException("Model parts not supported by this implementation.");
    }

    void setScale(float scale);

    void setHorseLeatherArmorColor(Color color);

    boolean hasViewers();

    // Particle sprite controls. Implementations without item displays ignore them.

    default void setBillboard(org.bukkit.entity.Display.Billboard billboard) {
    }

    /** Fixed light level, 0 to 15, in place of the light at the entity's position. */
    default void setBrightness(int blockLight, int skyLight) {
    }

    /** Drops the fixed light level, so the display takes the light at its position again. */
    default void clearBrightness() {
    }

    default void setViewRange(float range) {
    }

    /**
     * Box viewers test against their view to skip drawing this display while it is off screen: {@code width}
     * across, centred on the entity, and {@code height} up from its position, in blocks; a negative height hangs
     * the box down from the position instead. Viewers widen it by half a block on every side. 0 for either draws
     * the display wherever it is. Goes out with the next metadata.
     */
    default void setCullingBox(float width, float height) {
    }

    /** How many ticks viewers take to glide to a new position after a move. */
    default void setTeleportDuration(int ticks) {
    }

    /**
     * Sets translation, left rotation and scale. Viewers interpolate from what they show now to
     * this target over {@code interpolationTicks}; 0 snaps.
     */
    default void setTransformation(org.joml.Vector3f translation, org.joml.Quaternionf leftRotation,
                                   org.joml.Vector3f scale, int interpolationTicks) {
    }

    /** Swaps the displayed item model and its custom-model-data tint. */
    default void setItemModel(String modelID, Color tint) {
    }

    /** Adds the pending metadata changes for current viewers to the bundle. */
    default void queueMetadataUpdate(AbstractPacketBundle packetBundle) {
    }

    /**
     * True while a viewer skipped one of this entity's poses, because its connection was behind, and has not caught up.
     * Callers that send poses only when they change still send one then, so the viewer catches up even if the entity
     * holds still.
     */
    default boolean owesPose() {
        return false;
    }

    /** True when viewers can place this display as a passenger of another entity through its transformation. */
    default boolean supportsRiddenPlacement() {
        return false;
    }

    /**
     * Pose of a display that rides another entity. The client puts a passenger at its vehicle's seat every
     * tick, so no position packet goes out: {@code translation} is the world-axis offset from that seat,
     * rotation and scale apply as on the free path, and only the entity data that changed is queued.
     * {@code seat} is where the client will put the display, kept on the server copy so new viewers spawn it
     * there. Viewers interpolate the pose over {@code interpolationTicks}; 0 snaps.
     */
    default void generateRiddenTransformationPackets(AbstractPacketBundle packetBundle, Location seat,
                                                     org.joml.Vector3f translation, EulerAngle eulerAngle,
                                                     float scaleX, float scaleY, float scaleZ, int interpolationTicks) {
    }
}
