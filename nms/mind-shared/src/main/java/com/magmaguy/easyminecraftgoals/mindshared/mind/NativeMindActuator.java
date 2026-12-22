package com.magmaguy.easyminecraftgoals.mindshared.mind;

import com.magmaguy.magmacore.ai.MindActuator;
import com.magmaguy.magmacore.ai.MindBodyLocomotion;
import com.magmaguy.magmacore.ai.MindControl;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;

import java.util.Objects;
import java.util.function.BooleanSupplier;

final class NativeMindActuator {
    // What a melee hit deals from a kind with no attack damage of its own: the baseline a carrier is given.
    private static final double UNARMED_DAMAGE = 2.0D;

    private final NativeMindBody body;
    private final Mob mob;
    private final NativeMindNavigationTracker navigation;
    private final BooleanSupplier movementOverridden;

    NativeMindActuator(
            NativeMindBody body,
            NativeMindNavigationTracker navigation,
            BooleanSupplier movementOverridden) {
        this.body = body;
        this.mob = body.mob();
        this.navigation = navigation;
        this.movementOverridden = movementOverridden;
    }

    MindActuator guarded(NativeMindBehaviorControl owner, NativeMindControlLeaseBook leases) {
        return new Guarded(owner, leases);
    }

    void stopAll() {
        body.stopMovement();
        setNativeTarget(null);
        mob.setAggressive(false);
        navigation.reset();
    }

    private void setNativeTarget(net.minecraft.world.entity.LivingEntity target) {
        if (mob.getTarget() == target) return;
        // CraftMob's accepted-target setter does not emit an event. Fire the ordinary event
        // explicitly with our actual reason, then honor cancellation and target replacement.
        org.bukkit.event.entity.EntityTargetLivingEntityEvent event =
                new org.bukkit.event.entity.EntityTargetLivingEntityEvent(
                        body.entity(), target == null ? null : (LivingEntity) target.getBukkitEntity(),
                        org.bukkit.event.entity.EntityTargetEvent.TargetReason.CUSTOM);
        org.bukkit.Bukkit.getPluginManager().callEvent(event);
        if (!event.isCancelled()) ((org.bukkit.entity.Mob) body.entity()).setTarget(event.getTarget());
    }

    /**
     * The velocity, scaled down to {@link MindActuator#MAX_FLIGHT_SPEED} when it is faster, in the same direction.
     * A finite velocity too long for a double to measure becomes zero, which only stops the body.
     */
    static org.bukkit.util.Vector cappedFlight(org.bukkit.util.Vector velocity) {
        double speed = velocity.length();
        if (speed <= MindActuator.MAX_FLIGHT_SPEED) return velocity.clone();
        return velocity.clone().multiply(MindActuator.MAX_FLIGHT_SPEED / speed);
    }

    /** A speed of zero asks the body to stand still. A negative or endless one is a mistake in the script. */
    static boolean standsStill(double speedModifier) {
        if (!Double.isFinite(speedModifier) || speedModifier < 0.0D) {
            throw new IllegalArgumentException("speedModifier must be finite and not negative");
        }
        return speedModifier == 0.0D;
    }

    private boolean standStill() {
        body.stopMovement();
        navigation.reset();
        return false;
    }

    private void requireSameWorld(Location location) {
        if (location.getWorld() == null || location.getWorld() != mob.getBukkitEntity().getWorld()) {
            throw new IllegalArgumentException("Mind actuator destination must be in the body's world");
        }
    }

    private final class Guarded implements MindActuator {
        private final NativeMindBehaviorControl owner;
        private final NativeMindControlLeaseBook leases;

        private Guarded(NativeMindBehaviorControl owner, NativeMindControlLeaseBook leases) {
            this.owner = owner;
            this.leases = leases;
        }

        @Override
        public boolean moveTo(Location destination, double speedModifier) {
            require(MindControl.MOVE);
            if (movementOverridden.getAsBoolean()) return false;
            Objects.requireNonNull(destination, "destination");
            boolean standsStill = standsStill(speedModifier);
            requireSameWorld(destination);
            if (standsStill) return standStill();
            boolean started = false;
            if (body.profile().locomotion() != MindBodyLocomotion.STATIONARY) {
                // Native navigation plans nothing while a walker is airborne or a swimmer is out of water.
                // Handing that null plan to moveTo drops the current path, and with it all steering, so a
                // body jumping at a one-block step rises straight up and lands where it took off. Keep the
                // current path instead, as vanilla's moveTo(Entity, double) does; accuracy 1 matches
                // moveTo(double, double, double, double).
                Path path = mob.getNavigation().createPath(
                        destination.getX(),
                        destination.getY(),
                        destination.getZ(),
                        1);
                started = path != null && mob.getNavigation().moveTo(path, speedModifier);
            }
            navigation.destinationRequested(destination);
            return started;
        }

        @Override
        public boolean moveDirect(Location destination, double speedModifier) {
            require(MindControl.MOVE);
            if (movementOverridden.getAsBoolean()) return false;
            Objects.requireNonNull(destination, "destination");
            boolean standsStill = standsStill(speedModifier);
            requireSameWorld(destination);
            if (standsStill) return standStill();
            MindBodyLocomotion locomotion = body.profile().locomotion();
            if (locomotion == MindBodyLocomotion.STATIONARY || locomotion == MindBodyLocomotion.FLYING) return false;
            // The body control ticks the move control after the Mind, walking toward its wanted point, or swimming
            // toward it in water; with the path dropped, nothing else sets that point this tick.
            mob.getNavigation().stop();
            mob.getMoveControl().setWantedPosition(
                    destination.getX(),
                    destination.getY(),
                    destination.getZ(),
                    speedModifier);
            navigation.destinationRequested(destination);
            return true;
        }

        @Override
        public boolean moveAwayFrom(Location threat, double speedModifier) {
            require(MindControl.MOVE);
            if (movementOverridden.getAsBoolean()) return false;
            Objects.requireNonNull(threat, "threat");
            boolean standsStill = standsStill(speedModifier);
            requireSameWorld(threat);
            if (standsStill) return standStill();
            if (body.profile().locomotion() == MindBodyLocomotion.STATIONARY
                    || !(mob instanceof net.minecraft.world.entity.PathfinderMob pathfinder)) return false;
            Path path = com.magmaguy.easyminecraftgoals.mindshared.flee.FleePathfinder.findPath(pathfinder, threat);
            if (path == null || !mob.getNavigation().moveTo(path, speedModifier)) return false;
            net.minecraft.world.level.pathfinder.Node end = path.getEndNode();
            if (end != null) {
                navigation.destinationRequested(new Location(threat.getWorld(), end.x + 0.5D, end.y, end.z + 0.5D));
            }
            return true;
        }

        @Override
        public void stopMoving() {
            require(MindControl.MOVE);
            if (movementOverridden.getAsBoolean()) return;
            body.stopMovement();
            navigation.reset();
        }

        @Override
        public boolean steerFlight(org.bukkit.util.Vector velocity) {
            require(MindControl.MOVE);
            require(MindControl.LOOK);
            Objects.requireNonNull(velocity, "velocity");
            if (!Double.isFinite(velocity.getX()) || !Double.isFinite(velocity.getY())
                    || !Double.isFinite(velocity.getZ()))
                throw new IllegalArgumentException("Flight velocity must be finite");
            if (movementOverridden.getAsBoolean() || body.profile().locomotion() != MindBodyLocomotion.FLYING)
                return false;
            org.bukkit.util.Vector flight = cappedFlight(velocity);
            body.steerFlight(new net.minecraft.world.phys.Vec3(flight.getX(), flight.getY(), flight.getZ()));
            return true;
        }

        @Override
        public void lookAt(Location destination) {
            require(MindControl.LOOK);
            Objects.requireNonNull(destination, "destination");
            requireSameWorld(destination);
            NativeMindVersion.lookAt(mob,
                    destination.getX(),
                    destination.getY(),
                    destination.getZ());
        }

        @Override
        public void jump() {
            require(MindControl.JUMP);
            if (movementOverridden.getAsBoolean()) return;
            if (body.profile().locomotion() == MindBodyLocomotion.STATIONARY) return;
            mob.getJumpControl().jump();
        }

        @Override
        public void setTarget(LivingEntity target) {
            require(MindControl.TARGET);
            Objects.requireNonNull(target, "target");
            net.minecraft.world.entity.LivingEntity nativeTarget =
                    NativeMindVersion.getNMSLivingEntity(target);
            if (nativeTarget.level() != mob.level()) {
                throw new IllegalArgumentException("Mind target must be in the body's world");
            }
            setNativeTarget(nativeTarget);
        }

        @Override
        public void clearTarget() {
            require(MindControl.TARGET);
            setNativeTarget(null);
        }

        @Override
        public void attack(LivingEntity target) {
            require(MindControl.ATTACK);
            Objects.requireNonNull(target, "target");
            net.minecraft.world.entity.LivingEntity nativeTarget =
                    NativeMindVersion.getNMSLivingEntity(target);
            if (nativeTarget.level() != mob.level()) {
                throw new IllegalArgumentException("Mind target must be in the body's world");
            }
            // A body with an attack of its own that is not a hit, a borrowed creeper's swelling, makes that one.
            if (body.attack(nativeTarget)) return;
            swing();
            // Only a kind Minecraft gave an attack has the attribute its melee hit reads: a carrier is given one
            // when it is made, a borrowed chicken has none.
            if (mob.getAttributes().hasAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)) {
                mob.doHurtTarget((ServerLevel) mob.level(), nativeTarget);
            } else {
                target.damage(UNARMED_DAMAGE, body.entity());
            }
        }

        @Override
        public void attack(LivingEntity target, double damage) {
            require(MindControl.ATTACK);
            Objects.requireNonNull(target, "target");
            if (!Double.isFinite(damage) || damage < 0.0D) {
                throw new IllegalArgumentException("Attack damage must be finite and not negative");
            }
            if (target.getWorld() != body.entity().getWorld()) {
                throw new IllegalArgumentException("Mind target must be in the body's world");
            }
            swing();
            target.damage(damage, body.entity());
        }

        @Override
        public boolean rangedAttack(LivingEntity target) {
            require(MindControl.ATTACK);
            Objects.requireNonNull(target, "target");
            net.minecraft.world.entity.LivingEntity nativeTarget =
                    NativeMindVersion.getNMSLivingEntity(target);
            if (nativeTarget.level() != mob.level()) {
                throw new IllegalArgumentException("Mind target must be in the body's world");
            }
            if (!(mob instanceof net.minecraft.world.entity.monster.RangedAttackMob ranged)) return false;
            loadCrossbow();
            ranged.performRangedAttack(nativeTarget, 1.0F);
            return true;
        }

        private void swing() {
            // Bukkit owns the native swing signature, which changed in 26.3.
            LivingEntity bodyEntity = (LivingEntity) mob.getBukkitEntity();
            if (mob.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND) bodyEntity.swingOffHand();
            else bodyEntity.swingMainHand();
        }

        /**
         * A crossbow shoots only what is loaded in it, and the goal that loads a pillager's does not run under a
         * Mind, so an empty one in the body's hand is loaded with an arrow first.
         */
        private void loadCrossbow() {
            org.bukkit.inventory.EntityEquipment equipment = body.entity().getEquipment();
            if (equipment == null) return;
            org.bukkit.inventory.ItemStack held = equipment.getItemInMainHand();
            if (held.getType() != org.bukkit.Material.CROSSBOW
                    || !(held.getItemMeta() instanceof org.bukkit.inventory.meta.CrossbowMeta crossbow)
                    || crossbow.hasChargedProjectiles()) return;
            crossbow.addChargedProjectile(new org.bukkit.inventory.ItemStack(org.bukkit.Material.ARROW));
            held.setItemMeta(crossbow);
            equipment.setItemInMainHand(held);
        }

        @Override
        public void stopAll() {
            if (owner == null) {
                throw new IllegalStateException("Mind sensors cannot use actuators");
            }
            if (holds(MindControl.MOVE) && !movementOverridden.getAsBoolean()) {
                body.stopMovement();
                navigation.reset();
            }
            if (holds(MindControl.TARGET)) setNativeTarget(null);
            if (holds(MindControl.ATTACK)) mob.setAggressive(false);
        }

        private void require(MindControl control) {
            NativeMindHost.requirePrimaryThread();
            if (!holds(control)) {
                throw new IllegalStateException(
                        "Mind behavior must declare and hold the " + control + " control");
            }
        }

        private boolean holds(MindControl control) {
            return owner != null && leases.holds(owner, control);
        }
    }
}
