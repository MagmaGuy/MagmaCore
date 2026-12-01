package com.magmaguy.easyminecraftgoals.mindshared.mind;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.AmphibiousPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.AmphibiousNodeEvaluator;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;

/**
 * Amphibious navigation whose paths cost the same on land as in water, for a body whose profile does not prefer water
 * (MindBodyProfile.prefersWater). Vanilla's amphibious search adds 6 to every block of land and 4 to land beside
 * water, and nothing to water, so its frogs and turtles keep to the water. A search also stops after 16 nodes for
 * each block of the body's follow range, 256 for most bodies, and then leads to the node it got nearest its goal
 * with. On ice beside open water the two together took a body under the ice: a walk of four blocks or more across the
 * ice cost so much more than the water under it that the search spent itself there, and its nearest node was the
 * water right under the goal. The body swam there and stayed, the ice over its head.
 */
final class NativeMindEvenAmphibiousNavigation extends AmphibiousPathNavigation {

    NativeMindEvenAmphibiousNavigation(Mob mob, Level level) {
        super(mob, level);
    }

    // Called from the constructor above: this class keeps no state of its own for it to find unset.
    @Override
    protected PathFinder createPathFinder(int maxVisitedNodes) {
        nodeEvaluator = new AmphibiousNodeEvaluator(false) {
            @Override
            public void prepare(PathNavigationRegion region, Mob body) {
                // Vanilla's prepare keeps the body's own costs and sets its own; done() puts the body's back.
                super.prepare(region, body);
                body.setPathfindingMalus(PathType.WALKABLE, 0F);
                body.setPathfindingMalus(PathType.WATER_BORDER, 0F);
            }
        };
        return new PathFinder(nodeEvaluator, maxVisitedNodes);
    }
}
