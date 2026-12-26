package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static dev.olympus.server.Combat.CrowdResponse.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CombatCrowdTest {
    private final Combat.Sighting peer = new Combat.Sighting(Vec3.ZERO, 4.46, 2);

    @Test void losingTheLeadZombieDoesNotInviteAChaseOfItsNeighbor() {
        peer.retreat = new Combat.CrowdRetreat(2);
        assertEquals(LEAVE, peer.response(25, true, false, false, true, 8.52));
        assertEquals(LEAVE, peer.response(40, true, false, false, true, 13));
        assertEquals(PASS, peer.response(41, true, false, false, true, 13.01));
        var stranger = new Combat.Sighting(Vec3.ZERO, 8.52, 25);
        assertEquals(NORMAL, stranger.response(25, true, false, false, true, 8.52));
    }

    @Test void aDistantPursuerCannotInterruptResumedWorkButOneInReachStillGetsAnAnswer() {
        peer.retreat = new Combat.CrowdRetreat(2);
        assertEquals(PASS, peer.response(56, true, false, false, false, 6.01));
        assertEquals(LEAVE, peer.response(57, true, false, false, false, 6));
        assertEquals(LEAVE, peer.response(65, true, false, false, false, 2.4));
        assertEquals(NORMAL, peer.response(65, true, false, true, false, 2.4));
    }

    @Test void aDecisionAloneNeverRenewsContactOrOverridesBetterGearOrOtherDuties() {
        peer.retreat = new Combat.CrowdRetreat(2);
        assertEquals(NORMAL, peer.response(30, true, true, false, true, 9));
        assertEquals(NORMAL, peer.response(30, false, false, false, true, 9));
        assertEquals(NORMAL, peer.response(30, true, false, true, true, 9));
        assertEquals(LEAVE, peer.response(101, true, false, false, true, 9));
        assertEquals(NORMAL, peer.response(102, true, false, false, true, 9));
    }

    @Test void aPeerStillInsideTheExitRangeAfterTheBendKeepsTheOriginalGroupUnsafe() {
        var lead = new Combat.Sighting(Vec3.ZERO, 3.93, 2);
        lead.retreat = peer.retreat = new Combat.CrowdRetreat(2);
        peer.retreat.observe(25, 8.52);
        // Work resumed at 28. The leader comes into view after the original 100 ticks.
        lead.retreat.observe(116, 10.93);
        assertEquals(PASS, lead.response(116, true, false, false, false, 10.93));
        assertEquals(PASS, peer.response(130, true, false, false, false, 15));
        assertEquals(LEAVE, lead.response(140, true, false, false, false, 5.8));
        assertEquals(LEAVE, peer.response(150, true, false, false, true, 9));
    }

    @Test void seeingTheFarOneFirstNeitherClearsNorProlongsTheGroup() {
        var far = new Combat.Sighting(Vec3.ZERO, 5.9, 2);
        far.retreat = peer.retreat = new Combat.CrowdRetreat(2);
        far.retreat.observe(91, 15);
        assertEquals(PASS, far.response(91, true, false, false, true, 15));
        peer.retreat.observe(91, 13);
        assertEquals(PASS, far.response(103, true, false, false, false, 15));
        for (int now = 104; now < 191; now += 4) far.retreat.observe(now, 13.01);
        assertEquals(NORMAL, far.response(191, true, false, false, false, 15));
        peer.retreat.observe(192, 8);
        assertEquals(NORMAL, peer.response(192, true, false, false, false, 8));
    }
}
