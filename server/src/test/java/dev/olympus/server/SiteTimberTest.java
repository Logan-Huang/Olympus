package dev.olympus.server;

import dev.olympus.server.SpruceNursery.Check;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SiteTimberTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void revisitsCanStopOutsideTheCrownWhilePlantingStillNeedsTheCloserApproach() {
        var root = new BlockPos(120, -51, 38);
        var goal = Vec3.atBottomCenterOf(root);
        var stopped = Vec3.atBottomCenterOf(new BlockPos(120, -51, 41));
        assertFalse(Walk.arrived(stopped, goal, SiteTimber.approachRadius(false)));
        double radius = SiteTimber.approachRadius(true);
        assertTrue(Walk.arrived(stopped, goal, radius));
        assertFalse(Walk.arrived(stopped.add(0, 2, 0), goal, radius));
        assertFalse(Walk.arrived(goal.add(0, 0, 5), goal, radius));
        assertEquals(Check.UNSEEN, SpruceNursery.check("spruce", false, () -> fail("read behind cover")));

        var ground = new NavigationRoute.Surface(-51, true);
        var route = new NavigationRoute(new NavigationRoute.Cell(120, 43), ground, goal.x, goal.y, goal.z, radius);
        // The low skirt of leaves obstructs every tread closer than the observed stance.
        assertTrue(route.advance(cell -> cell.z() >= 41 ? ground : NavigationRoute.Surface.UNKNOWN));
        var last = route.path().getLast().cell();
        var feet = new Vec3(last.x() + 0.5, -51, last.z() + 0.5);
        assertTrue(Walk.arrived(feet, goal, radius));
        assertTrue(feet.add(0, 1.62, 0).distanceTo(Vec3.atCenterOf(root)) <= 4.3);
    }

    @Test void delayedGrowthAndSecondHarvestFollowTheActualReplacement() {
        var nursery = new SpruceNursery();
        var first = new BlockPos(-77, 94, 12);
        var second = first.east();
        var ticket = nursery.start(0);
        nursery.finish(ticket, 5, Check.SAPLING, first);
        assertNull(nursery.due(604, first));
        var visit = nursery.due(605, first);
        assertEquals(first, visit.pos());
        var young = SpruceNursery.check("spruce", true, () -> "spruce_sapling");
        assertEquals(Check.SAPLING, young);
        nursery.finish(visit, 615, young, null);
        assertNull(nursery.due(1214, first));
        visit = nursery.due(1215, first);
        assertEquals(first, visit.pos());
        var grown = SpruceNursery.check("spruce", true, () -> "spruce_log");
        assertEquals(Check.GROWN, grown);
        nursery.finish(visit, 1550, Check.CUT, second);
        var repeat = nursery.due(2150, first);
        assertEquals(second, repeat.pos());
        assertEquals(Check.GROWN, SpruceNursery.check("spruce", true, () -> "spruce_log"));
        nursery.finish(repeat, 2500, Check.CUT, null);
        assertNull(nursery.due(3500, first)); // No replacement receipt after the second harvest.
    }

    @Test void interruptionBeforeTheFirstCutAllowsABoundedRetryWithoutAnotherSeed() {
        var nursery = new SpruceNursery();
        nursery.finish(nursery.start(0), 0, Check.SAPLING, BlockPos.ZERO);
        for (int now = 600; now <= 1800; now += 600) {
            var visit = nursery.due(now, BlockPos.ZERO);
            assertEquals(BlockPos.ZERO, visit.pos());
            var harvest = Gather.nursery(new Claims(null), visit.pos(), "spruce", 0);
            assertFalse(harvest.nurseryCut());
            assertNull(harvest.nurseryReplacement());
            nursery.finish(visit, now, Check.GROWN, null);
        }
        assertNull(nursery.due(2400, BlockPos.ZERO));
    }

    @Test void refusedPlantingInvisibleSitesAndChangedRootsNeverAuthorizeCutting() {
        var nursery = new SpruceNursery();
        var here = BlockPos.ZERO;
        nursery.finish(nursery.start(0), 10, Check.UNSEEN, null);
        assertNull(nursery.due(700, here));
        nursery.finish(nursery.start(710), 720, Check.UNSEEN, here);
        for (int now = 1320; now <= 2520; now += 600) {
            var visit = nursery.due(now, here);
            assertNotNull(visit);
            var check = SpruceNursery.check("spruce", false, () -> fail("read without sight"));
            assertEquals(Check.UNSEEN, check);
            nursery.finish(visit, now, check, null);
        }
        assertNull(nursery.due(3120, here));
        nursery.finish(nursery.start(3200), 3200, Check.SAPLING, here);
        var check = SpruceNursery.check("spruce", true, () -> "oak_log");
        assertEquals(Check.GONE, check);
        nursery.finish(nursery.due(3800, here), 3800, check, null);
        assertNull(nursery.due(4400, here));
    }

    @Test void limitedSlotsFairVisitsAndExpiredWorkReleaseTheSite() {
        var nursery = new SpruceNursery();
        var here = BlockPos.ZERO;
        var pending = nursery.start(0);
        nursery.finish(nursery.start(0), 0, Check.SAPLING, here);
        nursery.finish(nursery.start(0), 1, Check.SAPLING, here.east(5));
        assertNull(nursery.start(10));
        assertNull(nursery.due(600, here.north(100)));
        var first = nursery.due(600, here);
        assertEquals(here, first.pos());
        assertNull(nursery.due(1199, here));
        var next = nursery.due(1200, here);
        assertEquals(here.east(5), next.pos());
        assertNull(nursery.due(1800, here));
        nursery.finish(first, 1800, Check.UNSEEN, null); // Interrupted approach.
        nursery.finish(next, 1800, Check.GONE, null); // Site became unavailable.
        assertEquals(here, nursery.due(2400, here).pos());
        assertNull(nursery.due(SpruceNursery.LIFETIME, here));
        nursery.finish(pending, SpruceNursery.LIFETIME, Check.SAPLING, here);
        assertNull(nursery.due(SpruceNursery.LIFETIME + 600, here));
        for (int i = 0; i < 3; i++) assertNotNull(nursery.start(SpruceNursery.LIFETIME + 600));
    }

    @Test void outsideALargeTerraceFromTheRallyOnRememberedGroundOnly() {
        var rally = new BlockPos(-47, 107, 12);
        var seen = new HashSet<BlockPos>();
        for (int turn : new int[]{0, 240, 600, 12345}) {
            var patch = SiteTimber.patch(rally, turn, (x, z) -> {
                seen.add(new BlockPos(x, 94, z));
                return new LiveTerrain.Cell(x, 93, z, "grass_block");
            }, pos -> Math.abs(pos.getX() + 47) > 18 + 4 || Math.abs(pos.getZ() - 12) > 14 + 4);
            assertNotNull(patch);
            assertTrue(seen.contains(patch));
            assertTrue(Math.abs(patch.getX() + 47) > 18 + 4 + 3 || Math.abs(patch.getZ() - 12) > 14 + 4 + 3);
            seen.clear();
        }
    }

    @Test void unknownProtectedOrUnsuitableColumnsDoNotStartAWalk() {
        var checks = new AtomicInteger();
        assertNull(SiteTimber.patch(BlockPos.ZERO, 99, (x, z) -> {
            checks.incrementAndGet();
            return null;
        }, pos -> true));
        assertEquals(80, checks.get());
        assertNull(SiteTimber.patch(BlockPos.ZERO, 1, (x,z) -> new LiveTerrain.Cell(x,0,z,"dirt"), pos -> false));
        assertNull(SiteTimber.patch(BlockPos.ZERO, 1, (x,z) -> new LiveTerrain.Cell(x,0,z,"farmland"), pos -> true));
        assertNull(SiteTimber.patch(BlockPos.ZERO, 1, (x,z) -> new LiveTerrain.Cell(x,-18,z,"podzol"), pos -> true));
    }

    @Test void protectTheLastTravelSeedAndUseOnlySurplusForASecondPlanting() {
        assertEquals(Replant.Seed.SEEK, Replant.seed(0, 1, false, false));
        assertEquals(Replant.Seed.SAVE, Replant.seed(1, 1, false, false));
        assertEquals(Replant.Seed.SEEK, Replant.seed(1, 1, false, true));
        assertEquals(Replant.Seed.PLANT, Replant.seed(2, 1, false, false));
        assertEquals(Replant.Seed.PLANT, Replant.seed(1, 0, true, false));
        assertEquals(Replant.Seed.SEEK, Replant.seed(2, 2, true, false));
        assertEquals(Replant.Seed.PLANT, Replant.seed(3, 2, true, false));
        assertEquals(Replant.Seed.SEEK, Replant.seed(0, 0, true, false));
    }

    @Test void onlyLooseDryNaturalSpruceLeavesCanSupplyTheSpruceSeedSearch() {
        var leaf = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 7);
        assertTrue(Replant.looseSpruce(leaf));
        assertFalse(Replant.looseSpruce(leaf.setValue(BlockStateProperties.DISTANCE, 6)));
        assertFalse(Replant.looseSpruce(leaf.setValue(BlockStateProperties.PERSISTENT, true)));
        assertFalse(Replant.looseSpruce(leaf.setValue(BlockStateProperties.WATERLOGGED, true)));
        assertFalse(Replant.looseSpruce(Blocks.OAK_LEAVES.defaultBlockState()));
        assertFalse(Replant.looseSpruce(Blocks.SPRUCE_LOG.defaultBlockState()));
        assertFalse(Replant.looseSpruce(Blocks.SPRUCE_PLANKS.defaultBlockState()));
    }
}
