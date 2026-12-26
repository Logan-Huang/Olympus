package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.olympus.server.KitchenReturn.Recipient.*;
import static dev.olympus.server.Skill.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class KitchenReturnTest {
    private static final BlockPos YARD = new BlockPos(-47, 107, 12);
    private static final BlockPos FIELD = new BlockPos(13, 80, -14);
    private static final BlockPos BUILDER = new BlockPos(-45, 109, 9);

    private static final Agent OWNER = new Agent("Athena", "Athena");
    private static final Agent RESIDENT_PATIENT = new Agent("Apollo", "Apollo");

    private static SchematicBuild yard(Claims claims, BlockPos center) {
        ClickBench.start();
        var model = new SchematicFile.Model("schem", 3, 1, 3, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{1,1,1,1,1,1,1,1,1}, 9, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("kitchen.schem", model, List.of(), Map.of());
        var site = new SchematicBuild(plan, center.north().west(), List.of(OWNER), null, null, List.of(), null);
        claims.reserveYard(site, site.area());
        return site;
    }

    @Test void aCriticalResidentCanOnlyFillAnOtherwiseUnclaimedReturn() {
        var claims = new Claims(null);
        var site = yard(claims, YARD);
        var feet = site.rally().east().north(4);
        var fallback = KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet, true, true);
        var member = KitchenReturn.recipient(claims, site, OWNER, site.rally(), false, false);
        assertEquals(RESIDENT, fallback);
        assertEquals(MEMBER, member);
        assertTrue(member.compareTo(fallback) > 0 && fallback.compareTo(NONE) > 0);
        assertEquals(NONE, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet, false, true));
        assertEquals(NONE, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet, true, false));
    }

    @Test void leavingTheClaimOrSharingItsEdgeWithAnotherOrderCancelsTheFallback() {
        var claims = new Claims(null);
        var site = yard(claims, YARD);
        var feet = site.rally().north(4);
        assertTrue(KitchenReturn.inBounds(FIELD, site.rally(), feet.north(2)));
        assertEquals(NONE, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet.north(2), true, true));
        var neighbor = yard(claims, YARD.north(8));
        assertEquals(NONE, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet, true, true));
        assertEquals(NONE, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, neighbor.rally(), true, true));
        claims.releaseYard(neighbor);
        assertEquals(RESIDENT, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet, true, true));
        claims.releaseYard(site);
        assertEquals(NONE, KitchenReturn.recipient(claims, site, RESIDENT_PATIENT, feet, true, true));
    }

    @Test void anOrdinaryReturnRequiresARealGainAndOneLoafToKeep() {
        var empty = new KitchenReturn.Bread(0, 7);
        assertTrue(new KitchenReturn.Bread(2, 9).paidSince(empty));
        assertTrue(new KitchenReturn.Bread(2, 8).paidSince(new KitchenReturn.Bread(1, 7)));
        assertFalse(new KitchenReturn.Bread(1, 8).paidSince(empty));
        assertFalse(new KitchenReturn.Bread(2, 7).paidSince(empty));
        assertFalse(new KitchenReturn.Bread(2, 8).paidSince(empty));
        assertFalse(new KitchenReturn.Bread(2, 9).paidSince(new KitchenReturn.Bread(2, 7)));
    }

    @Test void onlyOneNewlyCraftedLoafQualifiesForTheEmergencyException() {
        var empty = new KitchenReturn.Bread(0, 7);
        var paid = new KitchenReturn.Bread(1, 8);
        assertTrue(paid.paidSingleSince(empty));
        assertFalse(paid.paidSingleSince(new KitchenReturn.Bread(1, 7)));
        assertFalse(new KitchenReturn.Bread(1, 7).paidSingleSince(empty));
        assertFalse(new KitchenReturn.Bread(0, 8).paidSingleSince(empty));
        assertFalse(new KitchenReturn.Bread(1, 9).paidSingleSince(empty));
        assertFalse(new KitchenReturn.Bread(2, 9).paidSingleSince(empty));
    }

    @Test void aLonePortionRequiresOngoingUrgencyAndAHealthyCookWithFoodForTravel() {
        assertTrue(KitchenReturn.canCarryLast(true, 1, 16, 19, true));
        assertFalse(KitchenReturn.canCarryLast(true, 1, 16, 18, true));
        assertTrue(KitchenReturn.canCarryLast(true, 1, 16, 18, false));
        assertFalse(KitchenReturn.canCarryLast(true, 1, 16, 17, false));
        assertFalse(KitchenReturn.canCarryLast(true, 1, 15.9f, 20, false));
        assertFalse(KitchenReturn.canCarryLast(false, 1, 20, 20, true));
        assertFalse(KitchenReturn.canCarryLast(false, 1, 20, 20, false));
        assertFalse(KitchenReturn.canCarryLast(true, 0, 20, 20, true));
        assertFalse(KitchenReturn.canCarryLast(true, 2, 20, 20, true));
    }

    @Test void theRecordedFieldCanStartOneApproachButCannotStartADelivery() {
        assertTrue(KitchenReturn.inBounds(FIELD, YARD, BUILDER));
        assertFalse(KitchenReturn.nearby(Vec3.atBottomCenterOf(FIELD), Vec3.atBottomCenterOf(BUILDER), false));
        assertFalse(KitchenReturn.inBounds(YARD.above(41), YARD, BUILDER));
        assertFalse(KitchenReturn.inBounds(YARD.west(113), YARD, BUILDER));
        assertFalse(KitchenReturn.inBounds(FIELD, YARD, YARD.east(17)));
        assertFalse(KitchenReturn.inBounds(FIELD, YARD, YARD.below(9)));
    }

    @Test void preserveTheNearbyFieldAndDistantBakerWithLocalPatient() {
        assertTrue(KitchenReturn.nearby(new Vec3(58, 0, 0), new Vec3(2, 0, 2), false));
        assertFalse(KitchenReturn.nearby(new Vec3(58, 0, 0), new Vec3(2, 0, 2), true));
        assertTrue(KitchenReturn.nearby(new Vec3(80, 0, 0), new Vec3(84, 0, 0), false));
        assertTrue(KitchenReturn.nearby(Vec3.ZERO, new Vec3(64, 0, 0), false));
        assertFalse(KitchenReturn.nearby(Vec3.ZERO, new Vec3(64, 0.1, 0), false));
        assertTrue(KitchenReturn.nearby(Vec3.ZERO, new Vec3(53, 10, 0), false));
        assertFalse(KitchenReturn.nearby(Vec3.ZERO, new Vec3(53, -10.01, 0), false));
    }

    @Test void aLateOrInvalidArrivalCannotSucceedAndAJumperMustLand() {
        var to = Vec3.atBottomCenterOf(BUILDER);
        var close = Vec3.atBottomCenterOf(YARD);
        for (boolean single : new boolean[]{false, true}) {
            assertEquals(RUNNING, KitchenReturn.approach(0, true, true, Vec3.atBottomCenterOf(FIELD), to, single));
            assertEquals(RUNNING, KitchenReturn.approach(101, true, false, close, to, single));
            assertEquals(SUCCESS, KitchenReturn.approach(899, true, true, close, to, single));
            assertEquals(FAILED, KitchenReturn.approach(900, true, true, close, to, single));
            assertEquals(FAILED, KitchenReturn.approach(101, false, true, close, to, single));
        }
    }

    @Test void oneLoafMustReachEmergencyRangeBeforeGivingUpTheFoodShift() {
        var outside = new Vec3(32.01, 0, 0);
        assertEquals(SUCCESS, KitchenReturn.approach(50, true, true, outside, Vec3.ZERO, false));
        assertEquals(RUNNING, KitchenReturn.approach(50, true, true, outside, Vec3.ZERO, true));
        assertEquals(SUCCESS, KitchenReturn.approach(51, true, true, new Vec3(32, 0, 0), Vec3.ZERO, true));
        assertEquals(RUNNING, KitchenReturn.approach(52, true, true, new Vec3(31, 10, 0), Vec3.ZERO, true));
        assertEquals(RUNNING, KitchenReturn.approach(53, true, true, new Vec3(15, 10.01, 0), Vec3.ZERO, true));
        assertEquals(SUCCESS, KitchenReturn.approach(54, true, true, new Vec3(15, -10, 0), Vec3.ZERO, true));
    }

    @Test void theCookNeverClaimsThePatientAndBacksOffOnAssignmentWithdrawalOrCooldown() {
        var cook = new Agent("Atlas", "Atlas");
        var patient = new Agent("Demeter", "Demeter");
        var meals = new MealRequests();
        assertFalse(KitchenReturn.open(meals, cook, patient, 0));
        assertFalse(meals.overdue(patient, 300));
        meals.ready(patient, 300, true);
        assertFalse(KitchenReturn.open(meals, cook, patient, 499));
        assertTrue(KitchenReturn.open(meals, cook, patient, 500));
        assertFalse(KitchenReturn.open(meals, patient, patient, 500));
        assertTrue(meals.ready(patient, 501, true));
        meals.start(patient);
        assertFalse(KitchenReturn.open(meals, cook, patient, 502));
        meals.finish(patient, cook, 503, false);
        assertFalse(KitchenReturn.open(meals, cook, patient, 523));
        assertTrue(KitchenReturn.open(meals, cook, patient, 703));
        meals.ready(patient, 704, false);
        assertFalse(KitchenReturn.open(meals, cook, patient, 705));
    }
}
