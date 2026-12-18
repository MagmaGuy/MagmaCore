package com.magmaguy.easyminecraftgoals.v26.packets;

import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.easyminecraftgoals.internal.PacketModelEntity;
import com.magmaguy.easyminecraftgoals.v26.CraftBukkitBridge;
import com.mojang.math.Transformation;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Display;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.util.EulerAngle;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;


public class PacketDisplayEntity extends AbstractPacketEntity<Display.ItemDisplay> implements PacketModelEntity {
    // The transformation's parts in the entity data, read and set one by one so no unused matrix is composed.
    private static final EntityDataAccessor<Vector3fc> TRANSLATION = displayAccessor("DATA_TRANSLATION_ID");
    private static final EntityDataAccessor<Quaternionfc> LEFT_ROTATION = displayAccessor("DATA_LEFT_ROTATION_ID");
    private static final EntityDataAccessor<Vector3fc> SCALE = displayAccessor("DATA_SCALE_ID");
    private static final EntityDataAccessor<Quaternionfc> RIGHT_ROTATION = displayAccessor("DATA_RIGHT_ROTATION_ID");
    private static final Vector3fc NO_TRANSLATION = new Vector3f();

    @SuppressWarnings("unchecked")
    private static <T> EntityDataAccessor<T> displayAccessor(String name) {
        try {
            // 26.x uses Mojang field names on both Paper and Spigot. Resolve once.
            Field field = Display.class.getDeclaredField(name);
            field.setAccessible(true);
            return (EntityDataAccessor<T>) field.get(null);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to access the display entity data " + name, failure);
        }
    }

    private ItemStack carrierItem;
    // Which case of a shared item definition the item being built shows; set only while it is built.
    private String modelPart;
    private net.minecraft.world.item.ItemStack nmsCarrierItem;
    private Display.ItemDisplay itemDisplay;

    public PacketDisplayEntity(Location location) {
        super(location);
    }

    /** Converts XYZ Euler angles in radians to a quaternion in Rz * Ry * Rx order. */
    private static Quaternionf eulerToQuaternion(double rotationX, double rotationY, double rotationZ) {
        double cy = Math.cos(rotationZ * 0.5);
        double sy = Math.sin(rotationZ * 0.5);
        double cp = Math.cos(rotationY * 0.5);
        double sp = Math.sin(rotationY * 0.5);
        double cr = Math.cos(rotationX * 0.5);
        double sr = Math.sin(rotationX * 0.5);

        double w = cr * cp * cy + sr * sp * sy;
        double x = sr * cp * cy - cr * sp * sy;
        double y = cr * sp * cy + sr * cp * sy;
        double z = cr * cp * sy - sr * sp * cy;

        return new Quaternionf(x, y, z, w);
    }

    /**
     * Gives the entity data the translation, left rotation (XYZ Euler angles in radians, as
     * {@link #eulerToQuaternion}) and scale that {@code Display.setTransformation} would, keeping the right rotation,
     * without composing the matrix the server copy never reads. The entity data keeps the object it is handed and
     * marks a part changed only when it differs from the kept one, so a new object is made only for a part that
     * changed and the same values go out as before.
     */
    private void setPose(Vector3fc translation, double rotationX, double rotationY, double rotationZ,
                         float scaleX, float scaleY, float scaleZ) {
        SynchedEntityData data = entity.getEntityData();
        if (!sameVector(data.get(TRANSLATION), translation.x(), translation.y(), translation.z()))
            data.set(TRANSLATION, new Vector3f(translation));

        double cy = Math.cos(rotationZ * 0.5);
        double sy = Math.sin(rotationZ * 0.5);
        double cp = Math.cos(rotationY * 0.5);
        double sp = Math.sin(rotationY * 0.5);
        double cr = Math.cos(rotationX * 0.5);
        double sr = Math.sin(rotationX * 0.5);
        float w = (float) (cr * cp * cy + sr * sp * sy);
        float x = (float) (sr * cp * cy - cr * sp * sy);
        float y = (float) (cr * sp * cy + sr * cp * sy);
        float z = (float) (cr * cp * sy - sr * sp * cy);
        if (!sameQuaternion(data.get(LEFT_ROTATION), x, y, z, w)) data.set(LEFT_ROTATION, new Quaternionf(x, y, z, w));

        if (!sameVector(data.get(SCALE), scaleX, scaleY, scaleZ))
            data.set(SCALE, new Vector3f(scaleX, scaleY, scaleZ));
    }

    // As Vector3f.equals and Quaternionf.equals decide: the same class and bit-identical components.
    private static boolean sameVector(Vector3fc kept, float x, float y, float z) {
        return kept != null && kept.getClass() == Vector3f.class
                && Float.floatToIntBits(kept.x()) == Float.floatToIntBits(x)
                && Float.floatToIntBits(kept.y()) == Float.floatToIntBits(y)
                && Float.floatToIntBits(kept.z()) == Float.floatToIntBits(z);
    }

    private static boolean sameQuaternion(Quaternionfc kept, float x, float y, float z, float w) {
        return kept != null && kept.getClass() == Quaternionf.class
                && Float.floatToIntBits(kept.w()) == Float.floatToIntBits(w)
                && Float.floatToIntBits(kept.x()) == Float.floatToIntBits(x)
                && Float.floatToIntBits(kept.y()) == Float.floatToIntBits(y)
                && Float.floatToIntBits(kept.z()) == Float.floatToIntBits(z);
    }

    @Override
    protected Display.ItemDisplay createEntity(Location location) {
        // This doesn't create a real entity until it gets added to the world, which for packet entity purposes is never
        return new Display.ItemDisplay(PacketEntityTypes.ITEM_DISPLAY, getNMSLevel(location));
    }

    /**
     * Initializes the client-side item model and wires up tinting via CustomModelData colors.
     * Your items JSON should include:
     * "tints": [ { "type": "minecraft:custom_model_data", "index": 0, "default": 16777215 } ]
     * and the bone model's faces should have "tintindex": 0.
     */
    public void initializeModel(Location location, String modelID) {
        itemDisplay = entity;

        // Interpolation defaults (safe on R5)
        itemDisplay.setTransformationInterpolationDelay(-1);
        itemDisplay.setTransformationInterpolationDuration(0);

        // Set teleport interpolation duration
        // Using CraftBukkitBridge so the method call gets properly remapped by specialsource for Spigot
        CraftBukkitBridge.setDisplayTeleportDuration(itemDisplay, 1);

        // Carrier item (any item works; LEATHER_HORSE_ARMOR kept for continuity)
        carrierItem = new ItemStack(Material.LEATHER_HORSE_ARMOR);

        // Set the explicit item model ID (Paper API)
        ItemMeta meta = carrierItem.getItemMeta();
        meta.setItemModel(NamespacedKey.fromString(modelID));

        // Initialize CustomModelData component with a default white tint (index 0)
        CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
        cmd.setColors(List.of(Color.WHITE)); // index 0 -> tintindex: 0 on your model
        if (modelPart != null) cmd.setStrings(List.of(modelPart)); // index 0 -> the definition's select
        meta.setCustomModelDataComponent(cmd);

        carrierItem.setItemMeta(meta);

        // Hand to the display
        nmsCarrierItem = CraftBukkitBridge.asNMSCopy(carrierItem);
        itemDisplay.setItemStack(nmsCarrierItem);
        itemDisplay.setWidth(0);
        itemDisplay.setHeight(0);
        itemDisplay.setViewRange(30);
    }

    /**
     * Shows one part of an item model that holds several. {@code part} goes into CustomModelData.strings[0],
     * which the items JSON reads with a "minecraft:select" on "minecraft:custom_model_data".
     */
    @Override
    public void initializeModel(Location location, String modelID, String part) {
        modelPart = part;
        try {
            initializeModel(location, modelID);
        } finally {
            // Only for the item built above: a later plain initializeModel must not inherit it.
            modelPart = null;
        }
    }

    /**
     * Updates the tint color by writing to CustomModelData.colors[0].
     * This is what the client reads for "minecraft:custom_model_data" tints.
     */
    @Override
    public void setHorseLeatherArmorColor(Color color) {
        if (carrierItem == null) return;

        ItemMeta meta = carrierItem.getItemMeta();
        CustomModelDataComponent cmd = meta.getCustomModelDataComponent();

        // If the pack ever uses multiple tint slots, add more entries here in index order.
        cmd.setColors(List.of(color));

        meta.setCustomModelDataComponent(cmd);
        carrierItem.setItemMeta(meta);

        nmsCarrierItem = CraftBukkitBridge.asNMSCopy(carrierItem);
        itemDisplay.setItemStack(nmsCarrierItem);
    }

    @Override
    public void sendLocationAndRotationPacket(Location location, EulerAngle eulerAngle) {
        move(location);
        Quaternionf quaternionf = eulerToQuaternion(
                eulerAngle.getX(), eulerAngle.getY(), eulerAngle.getZ());
        rotate(quaternionf);
        sendPacketToAll(createEntityDataPacket());
    }

    @Override
    public void sendLocationAndRotationAndScalePacket(Location location, EulerAngle eulerAngle, float scale) {
        generateLocationAndRotationAndScalePackets(new PacketBundle(), location, eulerAngle, scale).send();
    }

    @Override
    public void sendLocationAndRotationAndScalePacket(Location location, EulerAngle eulerAngle, float scaleX, float scaleY, float scaleZ) {
        generateLocationAndRotationAndScalePackets(new PacketBundle(), location, eulerAngle, scaleX, scaleY, scaleZ).send();
    }

    @Override
    public AbstractPacketBundle generateLocationAndRotationAndScalePackets(
            AbstractPacketBundle packetBundle, Location location, EulerAngle eulerAngle, float scale) {
        return generateLocationAndRotationAndScalePackets(packetBundle, location, eulerAngle, scale, scale, scale);
    }

    @Override
    public AbstractPacketBundle generateLocationAndRotationAndScalePackets(
            AbstractPacketBundle packetBundle, Location location, EulerAngle eulerAngle, float scaleX, float scaleY, float scaleZ) {

        // Both packets belong to the same update and use the same viewer snapshot.
        net.minecraft.network.protocol.Packet<?> move = generateMovePacket(location);

        // Always update transformation for rotation/scale; the translation stays out of it.
        setPose(NO_TRANSLATION, eulerAngle.getX(), eulerAngle.getY(), eulerAngle.getZ(), scaleX, scaleY, scaleZ);
        // A ridden pass may have left viewers interpolating; free poses snap like before.
        if (entity.getTransformationInterpolationDuration() != 0) entity.setTransformationInterpolationDuration(0);

        // Per-tick metadata: send only the changed (dirty) data values instead of the full
        // non-default snapshot, which re-serializes the entire item-display item blob every
        // tick. packDirty() returns just the transformation that actually changed (and null
        // when nothing did). Display-entity bones are shown to Java viewers only — Bedrock V2
        // uses a separate path — so vanilla delta-metadata semantics apply cleanly here.
        // Full snapshots still go out on displayTo (spawn) and the periodic resync.
        addPose(packetBundle, move);

        return packetBundle;
    }

    /**
     * Adds a pose to the bundle: the move, when there is one, and the entity data that changed. A viewer whose
     * connection is behind skips it, and a viewer that skipped earlier ones gets, with this one, the last value of
     * each slot that changed meanwhile; see {@link com.magmaguy.easyminecraftgoals.internal.PoseCatchUp}.
     */
    private void addPose(AbstractPacketBundle packetBundle, net.minecraft.network.protocol.Packet<?> move) {
        java.util.List<Player> viewers = getViewersAsPlayers();
        if (!com.magmaguy.easyminecraftgoals.internal.PacketEntityTuning.useDeltaMetadataUpdates) {
            // A full snapshot carries every value, so a viewer that skipped one catches up with the next.
            com.magmaguy.easyminecraftgoals.internal.PoseCatchUp.Recipients to = poseCatchUp.split(viewers,
                    com.magmaguy.easyminecraftgoals.internal.PoseCatchUp.EVERY_SLOT, move != null);
            if (move != null) packetBundle.addPosePacket(move, to.all());
            packetBundle.addPosePacket(createEntityDataPacket(), to.all());
            return;
        }
        java.util.List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> changed =
                entity.getEntityData().packDirty();
        long changedSlots = poseCatchUp.record(changed, net.minecraft.network.syncher.SynchedEntityData.DataValue::id);
        com.magmaguy.easyminecraftgoals.internal.PoseCatchUp.Recipients to =
                poseCatchUp.split(viewers, changedSlots, move != null);
        if (move != null) packetBundle.addPosePacket(move, to.all());
        if (changedSlots != 0 && !to.current().isEmpty())
            packetBundle.addPosePacket(new net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket(
                    entity.getId(), changed), to.current());
        for (com.magmaguy.easyminecraftgoals.internal.PoseCatchUp.CatchingUp group : to.catchingUp()) {
            java.util.List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> missed =
                    poseCatchUp.values(group.slots());
            if (!missed.isEmpty())
                packetBundle.addPosePacket(new net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket(
                        entity.getId(), missed), group.viewers());
        }
    }

    @Override
    public boolean owesPose() {
        return poseCatchUp.owesAny();
    }

    @Override
    public boolean supportsRiddenPlacement() {
        return true;
    }

    @Override
    public void generateRiddenTransformationPackets(AbstractPacketBundle packetBundle, Location seat, Vector3f translation,
                                                    EulerAngle eulerAngle, float scaleX, float scaleY, float scaleZ,
                                                    int interpolationTicks) {
        // Viewers put this passenger at the seat themselves; the server copy only spawns there, so it takes the seat
        // once a new viewer's spawn packet, or anything else, reads its position.
        deferPosition(seat.getX(), seat.getY(), seat.getZ());
        setPose(translation, eulerAngle.getX(), eulerAngle.getY(), eulerAngle.getZ(), scaleX, scaleY, scaleZ);
        entity.setTransformationInterpolationDuration(interpolationTicks);
        if (interpolationTicks > 0) {
            // Each pose restarts the glide from what the viewer shows now; see setTransformation.
            entity.setTransformationInterpolationDelay(-1);
            entity.setTransformationInterpolationDelay(0);
        }
        addPose(packetBundle, null);
    }

    @Override
    public void displayTo(Player player) {
        super.displayTo(player);
    }

    public void displayTo(UUID player) {
        displayTo(Bukkit.getPlayer(player));
    }

    @Override
    public void addViewer(UUID player) {
        displayTo(player);
    }

    public Vector3f getScale() {
        Vector3fc scale = getTransformation().scale();
        return new Vector3f(scale.x(), scale.y(), scale.z());
    }

    @Override
    public void setScale(float scale) {
        setScale(new Vector3f(scale, scale, scale));
    }

    public void setScale(Vector3f scale) {
        Transformation transformation = getTransformation();
        Transformation newTransformation = new Transformation(
                transformation.translation(),
                transformation.leftRotation(),
                scale,
                transformation.rightRotation());
        setTransformation(newTransformation);
    }

    public Vector3f getTranslation() {
        Vector3fc translation = getTransformation().translation();
        return new Vector3f(translation.x(), translation.y(), translation.z());
    }

    public Quaternionf getLeftRotation() {
        Quaternionfc leftRotation = getTransformation().leftRotation();
        return new Quaternionf(leftRotation.x(), leftRotation.y(), leftRotation.z(), leftRotation.w());
    }

    public void setLeftRotation(Quaternionf rotation) {
        Transformation transformation = getTransformation();
        Transformation newTransformation = new Transformation(
                transformation.translation(),
                rotation,
                transformation.scale(),
                transformation.rightRotation());
        setTransformation(newTransformation);
    }

    public Quaternionf getRightRotation() {
        Quaternionfc rightRotation = entity.getEntityData().get(RIGHT_ROTATION);
        return new Quaternionf(rightRotation.x(), rightRotation.y(), rightRotation.z(), rightRotation.w());
    }

    public Transformation getTransformation() {
        // The native factory already returns a fresh transformation.
        return Display.createTransformation(this.entity.getEntityData());
    }

    private void setTransformation(Transformation transformation) {
        entity.setTransformation(transformation);
    }

    private void rotate(Quaternionf rotation) {
        if (rotation == null) return;
        setLeftRotation(rotation);
    }

    @Override
    public void setBillboard(org.bukkit.entity.Display.Billboard billboard) {
        entity.setBillboardConstraints(switch (billboard) {
            case FIXED -> Display.BillboardConstraints.FIXED;
            case VERTICAL -> Display.BillboardConstraints.VERTICAL;
            case HORIZONTAL -> Display.BillboardConstraints.HORIZONTAL;
            case CENTER -> Display.BillboardConstraints.CENTER;
        });
    }

    @Override
    public void setBrightness(int blockLight, int skyLight) {
        entity.setBrightnessOverride(new net.minecraft.util.Brightness(blockLight, skyLight));
    }

    @Override
    public void clearBrightness() {
        entity.setBrightnessOverride(null);
    }

    @Override
    public void setViewRange(float range) {
        entity.setViewRange(range);
    }

    @Override
    public void setCullingBox(float width, float height) {
        entity.setWidth(width);
        entity.setHeight(height);
    }

    @Override
    public void setTeleportDuration(int ticks) {
        CraftBukkitBridge.setDisplayTeleportDuration(entity, Math.max(0, Math.min(59, ticks)));
    }

    @Override
    public void setTransformation(Vector3f translation, Quaternionf leftRotation, Vector3f scale, int interpolationTicks) {
        entity.setTransformation(new Transformation(translation, leftRotation, scale, new Quaternionf()));
        entity.setTransformationInterpolationDuration(interpolationTicks);
        // Clients restart interpolation only when the start delay arrives with the update, and an
        // unchanged value is not resent. Flipping it marks it dirty without reflection.
        entity.setTransformationInterpolationDelay(-1);
        entity.setTransformationInterpolationDelay(0);
    }

    @Override
    public void setItemModel(String modelID, Color tint) {
        if (carrierItem == null) return;
        ItemMeta meta = carrierItem.getItemMeta();
        meta.setItemModel(NamespacedKey.fromString(modelID));
        CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
        cmd.setColors(List.of(tint));
        meta.setCustomModelDataComponent(cmd);
        carrierItem.setItemMeta(meta);
        nmsCarrierItem = CraftBukkitBridge.asNMSCopy(carrierItem);
        itemDisplay.setItemStack(nmsCarrierItem);
    }

    @Override
    public void queueMetadataUpdate(AbstractPacketBundle packetBundle) {
        net.minecraft.network.protocol.Packet<?> dirty = createDirtyEntityDataPacket();
        if (dirty != null) packetBundle.addPacket(dirty, getViewersAsPlayers());
    }
}
