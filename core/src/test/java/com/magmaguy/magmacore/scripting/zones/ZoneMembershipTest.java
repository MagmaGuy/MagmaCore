package com.magmaguy.magmacore.scripting.zones;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What a zone shows, the points it contains and the entities it hits have to describe the same space. */
class ZoneMembershipTest {
    private final World world = mock(World.class);

    private Location at(double x, double y, double z) {
        return new Location(world, x, y, z);
    }

    /** A player-sized body standing at the location. */
    private LivingEntity body(double x, double y, double z) {
        LivingEntity entity = mock(LivingEntity.class);
        when(entity.getLocation()).thenAnswer(ignored -> at(x, y, z));
        when(entity.getEyeLocation()).thenAnswer(ignored -> at(x, y + 1.62, z));
        when(entity.getBoundingBox()).thenAnswer(ignored ->
                new BoundingBox(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3));
        return entity;
    }

    @Test
    void aCylinderDoesNotHitTheCornersOfItsSquare() {
        Cylinder cylinder = new Cylinder(at(0, 64, 0), 5, 3, 1);
        assertFalse(cylinder.contains(body(5.2, 64, 5.2)), "7.3 blocks from the centre of a radius of 5");
        assertFalse(cylinder.contains(body(4, 64, 4)), "the body's nearest corner is 5.2 blocks out");
        assertFalse(cylinder.borderContains(body(5.2, 64, 5.2)));
    }

    @Test
    void aCylinderStillHitsABodyThatReachesIntoTheCircle() {
        Cylinder cylinder = new Cylinder(at(0, 64, 0), 5, 3, 1);
        assertTrue(cylinder.contains(body(3.7, 64, 3.7)), "the centre is 5.2 blocks out, the nearest corner 4.8");
        assertTrue(cylinder.contains(body(5.2, 64, 0)));
        assertTrue(cylinder.contains(body(0, 64, 0)));
        assertTrue(cylinder.borderContains(body(3.7, 64, 3.7)));
        assertFalse(cylinder.borderContains(body(0, 64, 0)));
    }

    private Cuboid cuboid(float x, float y, float z) {
        return new Cuboid(x, y, z, 1f, y, 1f, at(10.5, 64, 10.5));
    }

    @Test
    void aCuboidContainsEveryLocationItShows() {
        for (Cuboid cuboid : List.of(cuboid(5, 3, 5), cuboid(4, 3, 4), cuboid(1, 1, 20)))
            for (Location shown : cuboid.getLocations()) {
                assertTrue(cuboid.contains(shown), "point check at " + shown.toVector());
                assertTrue(cuboid.contains(body(shown.getX(), shown.getY(), shown.getZ())), "entity check at " + shown.toVector());
            }
    }

    @Test
    void cuboidPointAndEntityChecksAgreeOnTheSides() {
        Cuboid cuboid = cuboid(5, 3, 5);
        assertTrue(cuboid.contains(at(12.9, 64, 10.5)));
        assertTrue(cuboid.contains(body(12.9, 64, 10.5)));
        assertFalse(cuboid.contains(at(14, 64, 10.5)), "x is the whole length, not half of it");
        assertFalse(cuboid.contains(body(14, 64, 10.5)));
        assertFalse(cuboid.contains(at(7, 64, 10.5)));
        assertFalse(cuboid.contains(body(7, 64, 10.5)));
        assertFalse(cuboid.contains(at(10.5, 62, 10.5)), "a cuboid rises from its centre");
        assertFalse(cuboid.contains(body(10.5, 62, 10.5)));
    }

    @Test
    void aCuboidHitsEntitiesUpToItsWholeHeight() {
        Cuboid cuboid = cuboid(5, 4, 5);
        assertTrue(cuboid.contains(body(10.5, 67, 10.5)));
        assertFalse(cuboid.contains(body(10.5, 68.1, 10.5)));
        assertEquals(68, cuboid.getEntityQueryBounds().getMaxY());
    }

    @Test
    void aCuboidBorderIsTheCuboidWithoutItsInnerCuboid() {
        Cuboid cuboid = new Cuboid(7f, 3f, 7f, 3f, 3f, 3f, at(10.5, 64, 10.5));
        assertTrue(cuboid.borderContains(at(13, 65, 10.5)));
        assertTrue(cuboid.borderContains(body(13, 65, 10.5)));
        assertFalse(cuboid.borderContains(at(10.5, 65, 10.5)));
        assertFalse(cuboid.borderContains(body(10.5, 65, 10.5)));
        assertFalse(cuboid.borderContains(at(13, 80, 10.5)), "far above the cuboid");
        assertFalse(cuboid.borderContains(at(13, 65, 40)), "level with one side but far past the other");
    }

    @Test
    void aDomeHitsNobodyBelowIt() {
        Dome dome = new Dome(6, at(0, 64, 0), 1);
        assertFalse(dome.contains(at(0, 60, 0)));
        assertFalse(dome.contains(body(0, 60, 0)));
        assertTrue(dome.contains(body(0, 64, 0)));
        assertTrue(dome.contains(body(3, 66, 0)));
    }

    @Test
    void aRayHasNoBorderLocations() {
        assertEquals(List.of(), new Ray(true, 0.5, at(0, 64, 0), at(5, 64, 0)).getEdgeLocations());
    }
}
