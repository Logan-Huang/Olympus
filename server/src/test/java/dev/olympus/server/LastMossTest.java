package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LastMossTest {
    private static final BlockPos SITE = new BlockPos(-65, 94, -2);

    @BeforeAll static void registry() { ClickBench.start(); }

    private static SchematicBuild garden(Claims claims, BlockPos origin, String shrub) {
        var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:moss_block", "minecraft:" + shrub),
                new short[]{0, 1}, 2, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("last-moss.schem", model, List.of(), Map.of());
        var build = new SchematicBuild(plan, origin, List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
        claims.reserveYard(build, build.area());
        return build;
    }

    @Test void getCloseEnoughToStepIntoTheOpeningBeforeBreakingDistantMoss() {
        var feet = Vec3.atBottomCenterOf(SITE);
        var floor = SITE.below();
        var far = floor.east(2).north(2);
        assertTrue(feet.add(0, 1.62, 0).distanceTo(Vec3.atBottomCenterOf(far).add(0, .98, 0)) < 4.25);
        assertTrue(MaterialTrip.approachMoss(feet, far));
        assertFalse(MaterialTrip.approachMoss(feet, floor.east()));
        assertFalse(MaterialTrip.approachMoss(feet, floor.east().north()));
        assertFalse(MaterialTrip.approachMoss(feet.add(1, 0, -2), far));
        assertFalse(MaterialTrip.approachMoss(feet, far.above()));
    }

    @Test void countTheShrubBeforeItsSupportIsReadyButNeverAfterPickupOrPlacement() throws ReflectiveOperationException {
        var claims = new Claims(null);
        var build = garden(claims, SITE, "flowering_azalea");
        assertEquals(Map.of("moss_block", 1, "flowering_azalea", 1), build.due());
        assertEquals(0, build.need().lacking("flowering_azalea"));
        assertTrue(MaterialTrip.needsFloweringAzalea(claims, SITE, 0));
        assertFalse(MaterialTrip.needsFloweringAzalea(claims, SITE, 1));

        // A placement by someone else can settle the request while the moss trip is out.
        var mark = SchematicBuild.class.getDeclaredMethod("markDone", int.class);
        mark.setAccessible(true);
        mark.invoke(build, 1);
        assertEquals(Map.of("moss_block", 1), build.due());
        assertFalse(MaterialTrip.needsFloweringAzalea(claims, SITE, 0));
    }

    @Test void onlyAnActiveGardenAtThisTripsOriginCanRequestTheFloweringVariety() {
        var claims = new Claims(null);
        var flower = garden(claims, SITE, "flowering_azalea");
        var other = garden(claims, SITE.east(80), "azalea");
        assertFalse(MaterialTrip.needsFloweringAzalea(claims, null, 0));
        assertFalse(MaterialTrip.needsFloweringAzalea(claims, other.corner(), 0));
        assertFalse(MaterialTrip.needsFloweringAzalea(claims, SITE.above(), 0));
        claims.releaseYard(flower);
        assertFalse(MaterialTrip.needsFloweringAzalea(claims, SITE, 0));
    }
}
