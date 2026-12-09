package com.magmaguy.easyminecraftgoals.v26.mind;

import com.google.common.collect.ImmutableList;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.schedule.Activity;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import com.magmaguy.easyminecraftgoals.v26.CraftBukkitBridge;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Native signatures which differ across supported Minecraft adapters. */
final class NativeMindVersion {
    private NativeMindVersion() { }
    static void advancePhysics(Mob mob, net.minecraft.world.phys.Vec3 input) { mob.travel(input); }
    static ServerLevel getServerLevel(Location location) { return CraftBukkitBridge.getServerLevel(location); }
    static net.minecraft.world.entity.LivingEntity getNMSLivingEntity(LivingEntity entity) { return CraftBukkitBridge.getNMSLivingEntity(entity); }
    static EntityType<?> entityType(String key) { return BuiltInRegistries.ENTITY_TYPE.getValue(net.minecraft.resources.Identifier.parse(key)); }
    static void position(Mob mob, double x, double y, double z, float yaw, float pitch) { mob.snapTo(x, y, z, yaw, pitch); }
    static Brain<Mob> newBrain() { return new Brain<>(); }
    static void addActivity(Brain<Mob> brain, Activity activity,
            ImmutableList<? extends Pair<Integer, ? extends BehaviorControl<? super Mob>>> controls) {
        brain.addActivity(activity, controls, java.util.Set.of(), java.util.Set.of());
    }
    static void stopControl(MoveControl control) { control.setWait(); }

    // Minecraft 26.4 turned LookControl from a class into an interface. A direct call compiles to an
    // instruction that fits only one of the two and fails on the other; a method handle fits both.
    private static final MethodHandle LOOK_TICK = lookControl("tick", MethodType.methodType(void.class));
    private static final MethodHandle LOOK_AT = lookControl("setLookAt",
            MethodType.methodType(void.class, double.class, double.class, double.class));

    private static MethodHandle lookControl(String name, MethodType type) {
        try {
            return MethodHandles.publicLookup().findVirtual(LookControl.class, name, type);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to resolve the native look control's " + name, failure);
        }
    }

    static void tickLook(Mob mob) {
        try {
            LOOK_TICK.invokeExact(mob.getLookControl());
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to tick the native look control", failure);
        }
    }

    static void lookAt(Mob mob, double x, double y, double z) {
        try {
            LOOK_AT.invokeExact(mob.getLookControl(), x, y, z);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to aim the native look control", failure);
        }
    }
    static boolean sunlightExposure(Mob mob) {
        boolean susceptible = mob.getType().builtInRegistryHolder().is(net.minecraft.tags.EntityTypeTags.BURN_IN_DAYLIGHT);
        return susceptible && mob.level().environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.MONSTERS_BURN, mob.position())
                && mob.getLightLevelDependentMagicValue() > .5F
                && !mob.isInWaterOrRain() && !mob.isInPowderSnow && !mob.wasInPowderSnow
                && mob.level().canSeeSky(net.minecraft.core.BlockPos.containing(mob.getX(), mob.getEyeY(), mob.getZ()));
    }
}
