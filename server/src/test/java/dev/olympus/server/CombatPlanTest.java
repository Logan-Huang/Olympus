package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.olympus.server.CombatPlan.Move.*;
import static org.junit.jupiter.api.Assertions.*;

final class CombatPlanTest {
    @Test void twoBowWoundsCanOutpaceRealBareHits() {
        var duel = CombatPlan.BareDuel.begin(2, 12, true, "hostile", false);
        // closeBelow. Three punches before the first wound, five more before the second.
        duel.observe(22, 8, 2, 17);
        assertFalse(duel.tryExit(22, 17));
        duel.observe(82, 8, -1, 12);
        duel.observe(83, 4, 2, 12);
        assertTrue(duel.tryExit(88, 12), "still losing after landing");
        assertFalse(duel.tryExit(89, 12), "no repeated route tests while boxed in");
        assertFalse(duel.leaving(89, 2), "a failed step grants no retreat");
    }

    @Test void aCheckedExitOnlyCarriesPastTheSameShooterForOneDraw() {
        var duel = CombatPlan.BareDuel.begin(2, 12, true, "retaliate", false);
        duel.observe(22, 8, 2, 17);
        duel.observe(83, 4, 2, 12);
        assertTrue(duel.tryExit(88, 12));
        duel.departing(88);
        assertTrue(duel.leaving(89, 2));
        assertFalse(duel.leaving(89, 3));
        assertFalse(duel.leaving(88 + ArcherRules.FULL_DRAW, 2));
    }

    @Test void closeCountersRemainWhenWinningOrStillAbleToTakeAnotherArrow() {
        var duel = CombatPlan.BareDuel.begin(2, 16, true, "hostile", false);
        duel.observe(20, 12, 2, 19);
        duel.observe(80, 8, 2, 17);
        assertFalse(duel.tryExit(80, 17));
        duel.observe(140, 5, 2, 13);
        assertFalse(duel.tryExit(140, 13), "more than one comparable shot left");
        duel.observe(200, 2, 2, 7);
        assertFalse(duel.tryExit(200, 7), "six blows between shots and one closing punch");
        duel.observe(260, 1, 2, 2);
        assertFalse(duel.tryExit(260, 2));
    }

    @Test void noExitForStaleHitsOtherSourcesOrAnUnconfirmedWound() {
        for (int other : new int[]{-1, 3}) {
            var duel = CombatPlan.BareDuel.begin(2, 12, true, "hostile", false);
            duel.observe(22, 8, other, 17);
            duel.observe(65, 8, 2, 15);
            duel.observe(83, 4, 2, 12);
            assertFalse(duel.tryExit(88, 12));
        }
        var duel = CombatPlan.BareDuel.begin(2, 12, true, "hostile", false);
        duel.observe(10, 8, 2, 17);
        duel.observe(111, 4, 2, 12);
        assertFalse(duel.tryExit(111, 12));
        duel.observe(161, 2, 2, 10);
        assertFalse(duel.tryExit(161 + ArcherRules.FULL_DRAW, 10));
    }

    @Test void noAutomaticExitForOrdersOrAnIdleGuard() {
        for (var reason : List.of("hunt", "defend", "reach"))
            assertNull(CombatPlan.BareDuel.begin(2, 12, true, reason, false));
        assertNull(CombatPlan.BareDuel.begin(2, 12, true, "hostile", true));
        assertNull(CombatPlan.BareDuel.begin(2, 12, false, "hostile", false));
    }

    @Test void armorShieldAndUsableWeaponsAllKeepTheirOwnCombatRules() {
        assertTrue(CombatPlan.BareDuel.exposed(0, false, false));
        assertFalse(CombatPlan.BareDuel.exposed(1, false, false));
        assertFalse(CombatPlan.BareDuel.exposed(0, true, false));
        assertFalse(CombatPlan.BareDuel.exposed(0, false, true));
    }

    @Test void onlyAnOngoingCloseExchangeExtendsTheArchersLeash() {
        assertTrue(CombatPlan.closeDuel(8, 12, 3.5, 38, 36));
        assertFalse(CombatPlan.closeDuel(0, 12, 3.5, 38, 36));
        assertFalse(CombatPlan.closeDuel(8, 51, 3.5, 38, 36));
        assertFalse(CombatPlan.closeDuel(8, 12, 8, 38, 36));
        assertFalse(CombatPlan.closeDuel(8, 12, 4, 61, 36));
        assertFalse(CombatPlan.closeDuel(20, 12, 4, 73, 36));
    }

    @Test void anEmergencySwingNeverSpendsTheOrePickOrTheLastStoneReserve() {
        assertTrue(CombatPlan.sparePick(105, 2, 233));
        assertTrue(CombatPlan.sparePick(66, 2, 96));
        assertFalse(CombatPlan.sparePick(65, 2, 233));
        assertFalse(CombatPlan.sparePick(131, 2, 95));
        assertFalse(CombatPlan.sparePick(131, 2, 0));
    }

    @Test void preparingForNightRespectsTheMiningKit() {
        assertNull(CombatPlan.spareArms(2, 0, 0, 0, 0, false));
        assertEquals("wooden_sword", CombatPlan.spareArms(3, 0, 0, 0, 0, false).recipe());
        assertNull(CombatPlan.spareArms(3, 0, 0, 13, 0, true));
        assertEquals("stone_sword", CombatPlan.spareArms(5, 0, 0, 13, 0, true).recipe());
        assertEquals("wooden_sword", CombatPlan.spareArms(5, 0, 0, 12, 0, true).recipe());
        assertNull(CombatPlan.spareArms(0, 8, 1, 13, 1, true));
        assertEquals("stone_sword", CombatPlan.spareArms(0, 8, 3, 13, 1, true).recipe());
    }

    @Test void aLoneArcherInRangeGetsAnAnswerEvenWhenOrdinaryCombatWouldBeDeclined() {
        assertTrue(CombatPlan.duelArcher(0, false, 16, false, false));
        assertTrue(CombatPlan.duelArcher(1, true, 4, false, false));
        assertFalse(CombatPlan.duelArcher(0, false, 17, false, false));
        assertTrue(CombatPlan.duelArcher(0, false, 17, false, true));
        assertTrue(CombatPlan.duelArcher(0, false, 17, true, false));
        assertFalse(CombatPlan.duelArcher(1, false, 12, true, true), "another mob is closer");
        assertFalse(CombatPlan.duelArcher(2, true, 4, true, true), "crowd limits still apply");
    }

    @Test void closeOnAnArcherAndStayInRangeBetweenSwings() {
        assertEquals(APPROACH, CombatPlan.archerMove(7, false, false, true, false));
        assertEquals(APPROACH, CombatPlan.archerMove(4, false, true, false, false));
        assertEquals(APPROACH, CombatPlan.archerMove(2.7, true, false, false, false));
        assertEquals(HOLD, CombatPlan.archerMove(2, true, false, true, false));
        assertEquals(STRAFE, CombatPlan.archerMove(1.5, true, false, false, false));
        assertEquals(STRIKE, CombatPlan.archerMove(2, true, true, true, false));
        assertEquals(STRIKE, CombatPlan.archerMove(2, true, true, false, false));
    }

    @Test void aReadySwingCanLandDuringAnUnshieldedDodge() {
        assertEquals(STRAFE, CombatPlan.archerMove(4, false, true, false, true));
        assertEquals(STRAFE, CombatPlan.archerMove(2, true, false, false, true));
        assertEquals(STRIKE, CombatPlan.archerMove(2, true, true, false, true));
    }

    @Test void holdThroughReleaseOnlyAfterASustainedVisibleDraw() {
        var draw = new CombatPlan.BowDraw();
        for (int tick = 1; tick <= 10; tick++) assertFalse(draw.imminent(tick, true, 3));
        assertFalse(draw.imminent(11, false, 3));
        for (int tick = 12; tick <= 24; tick++) assertFalse(draw.imminent(tick, true, 3));
        assertTrue(draw.imminent(25, true, 3));
        assertTrue(draw.imminent(29, false, 3));
        assertFalse(draw.imminent(30, false, 3));
        for (int tick = 31; tick <= 50; tick++) draw.imminent(tick, true, 12);
        assertTrue(draw.imminent(59, false, 12));
        assertFalse(draw.imminent(61, false, 12));
    }

    @Test void armoredWorkerCanHoldAgainstTwoCloseSilverfish() {
        assertTrue(CombatPlan.standAgainstSilverfish(9,15,2,.8,4));
        assertFalse(CombatPlan.standAgainstSilverfish(8,15,2,.8,4));
        assertFalse(CombatPlan.standAgainstSilverfish(9,3,1,.4,4));
        assertFalse(CombatPlan.standAgainstSilverfish(9,15,3,1.2,4));
        assertFalse(CombatPlan.standAgainstSilverfish(9,15,1,.4,8));
    }

    // Vanilla 26.4 main-hand values: damage includes the player's base 1, speed the base 4.
    private static final CombatPlan.Weapon DIAMOND_SWORD = new CombatPlan.Weapon(0, 7, 1.6, true);
    private static final CombatPlan.Weapon IRON_SWORD = new CombatPlan.Weapon(1, 6, 1.6, true);
    private static final CombatPlan.Weapon DIAMOND_AXE = new CombatPlan.Weapon(2, 9, 1.0, false);
    private static final CombatPlan.Weapon IRON_AXE = new CombatPlan.Weapon(3, 9, 0.9, false);
    private static final CombatPlan.Weapon STONE_AXE = new CombatPlan.Weapon(4, 9, 0.8, false);
    private static final CombatPlan.Weapon WOODEN_AXE = new CombatPlan.Weapon(5, 7, 0.8, false);
    private static final CombatPlan.Weapon FIST = new CombatPlan.Weapon(6, 1, 4, false);

    @Test void killTimeFollowsTheVanillaCooldown() {
        // A 20-health zombie takes three sword swings, 12.5 ticks apart.
        assertEquals(25, CombatPlan.ticksToKill(20, DIAMOND_SWORD, false));
        assertEquals(40, CombatPlan.ticksToKill(20, DIAMOND_AXE, false));
        // Critical hits drop it to two swings but cannot cycle faster than a jump.
        assertEquals(13, CombatPlan.ticksToKill(20, DIAMOND_SWORD, true));
        assertEquals(20, CombatPlan.ticksToKill(20, DIAMOND_AXE, true));
        // One swing is enough for a silverfish: no cooldown wait at all.
        assertEquals(0, CombatPlan.ticksToKill(8, IRON_AXE, false));
        assertEquals(95, CombatPlan.ticksToKill(20, FIST, false));
        assertEquals(12.5, DIAMOND_SWORD.cooldown(), 1e-9);
        assertEquals(11.2, DIAMOND_SWORD.dps(), 1e-9);
    }

    @Test void bestWeaponPrefersTheFastestKillAndRespectsBystanders() {
        var kit = List.of(DIAMOND_SWORD, DIAMOND_AXE, WOODEN_AXE, FIST);
        assertEquals(0, CombatPlan.bestWeapon(kit, 20, -1, false));
        // A sword sweep would graze a pet or villager standing beside the target.
        assertEquals(2, CombatPlan.bestWeapon(kit, 20, -1, true));
        // An axe out-damages a wooden sword per swing, but the sword still kills a spider sooner.
        var basic = List.of(new CombatPlan.Weapon(7, 4, 1.6, true), WOODEN_AXE);
        assertEquals(7, CombatPlan.bestWeapon(basic, 16, -1, false));
        assertEquals(-1, CombatPlan.bestWeapon(List.of(), 20, -1, false));
    }

    @Test void heldWeaponStaysUnlessAnotherIsClearlyFaster() {
        // Against 18 health both swords need three swings: no reason to reset the charge.
        assertEquals(1, CombatPlan.bestWeapon(List.of(DIAMOND_SWORD, IRON_SWORD), 18, 1, false));
        // Stone axe (50 ticks) versus diamond sword (25 ticks): switch.
        assertEquals(0, CombatPlan.bestWeapon(List.of(DIAMOND_SWORD, STONE_AXE), 20, 4, false));
        // With an equal kill time the harder hit wins when nothing is held.
        assertEquals(3, CombatPlan.bestWeapon(List.of(WOODEN_AXE, IRON_AXE), 7, -1, false));
    }

    @Test void chargeCountdownMatchesAttackStrength() {
        assertEquals(0, CombatPlan.ticksToCharge(1, 12.5));
        assertEquals(10, CombatPlan.ticksToCharge(0.5, 20));
        assertEquals(1, CombatPlan.ticksToCharge(0.99, 20));
        assertEquals(20, CombatPlan.ticksToCharge(0, 20));
    }

    @Test void hostilesAreFoughtOnSightAndOnlyCrowdsForceWithdrawal() {
        var fight = CombatPlan.Stance.FIGHT;
        var call = CombatPlan.Stance.CALL;
        var withdraw = CombatPlan.Stance.WITHDRAW;
        double stoneSword = CombatPlan.capacity(20, 20, 0, 8, false);
        assertEquals(fight, CombatPlan.stance(1.0, stoneSword, false), "one zombie");
        assertEquals(call, CombatPlan.stance(2.0, stoneSword, false), "two zombies: fight and ask for help");
        assertEquals(call, CombatPlan.stance(3.0, stoneSword, false), "three zombies without armor");
        assertEquals(withdraw, CombatPlan.stance(4.0, stoneSword, false), "four zombies without armor");
        double knight = CombatPlan.capacity(20, 20, 15, 9.6, true);
        assertEquals(fight, CombatPlan.stance(6.0, knight, false), "iron armor, sword and shield");
        double axe = CombatPlan.capacity(20, 20, 0, 8.1, false);
        assertEquals(withdraw, CombatPlan.stance(4.0, axe, false), "do not start on a ravager alone");
        assertEquals(call, CombatPlan.stance(4.0, axe, true), "but keep at one that is already engaged");
        double wounded = CombatPlan.capacity(12, 20, 0, 8.1, false);
        assertEquals(fight, CombatPlan.stance(1.0, wounded, false));
        assertEquals(withdraw, CombatPlan.stance(2.5, wounded, false));
        assertEquals(call, CombatPlan.stance(2.5, wounded, true), "hysteresis once under way");
        // An empty hand never looks strong.
        assertTrue(CombatPlan.capacity(20, 20, 0, 4, false) < stoneSword);
    }

    @Test void anEmptyHandTakesOnlyAFewWeakMobs() {
        assertTrue(CombatPlan.bareHanded(true, 1, 20, 18, false), "a lone zombie");
        assertFalse(CombatPlan.bareHanded(false, 1, 20, 18, false), "a vindicator is led to an armed teammate instead");
        assertTrue(CombatPlan.bareHanded(true, 3, 20, 18, false), "three can be kept at arm's length");
        assertFalse(CombatPlan.bareHanded(true, 4, 20, 18, false), "never a whole crowd");
        assertFalse(CombatPlan.bareHanded(true, 1, 5, 18, false), "too hurt to start");
        assertFalse(CombatPlan.bareHanded(true, 1, 20, 6, false), "too hungry");
    }

    @Test void anUnarmedWorkerMakesTheBestSwordItsPackAllows() {
        // Two planks for the blade, two for sticks, four for a portable table.
        assertNull(CombatPlan.arms(1, 0, 0, 0, 0), "one log is not enough for planks, sticks and a table");
        assertEquals(new CombatPlan.Arms("wooden_sword", 2, true), CombatPlan.arms(2, 0, 0, 0, 0));
        assertEquals(new CombatPlan.Arms("wooden_sword", 0, false), CombatPlan.arms(0, 2, 1, 0, 1));
        assertEquals(new CombatPlan.Arms("stone_sword", 0, false), CombatPlan.arms(0, 0, 1, 2, 1));
        assertEquals(new CombatPlan.Arms("stone_sword", 2, true), CombatPlan.arms(2, 0, 0, 3, 0));
        assertEquals(new CombatPlan.Arms("stone_sword", 1, true), CombatPlan.arms(1, 2, 0, 3, 0));
        assertNull(CombatPlan.arms(0, 1, 1, 1, 1), "one plank and one cobblestone make nothing");
    }

    @Test void theCrewSendsOneOrTwoFightersPerMob() {
        assertTrue(CombatPlan.allocationKey(10, true, false) < CombatPlan.allocationKey(8, true, true),
                "an idle worker two blocks further goes before a busy one");
        assertTrue(CombatPlan.allocationKey(10, true, true) < CombatPlan.allocationKey(8, false, false),
                "an armed worker goes before an unarmed one");
        assertTrue(CombatPlan.assigned(1.0, 0, 0, 0, true, false), "nearest free fighter takes a zombie");
        assertFalse(CombatPlan.assigned(1.0, 0, 0, 1, true, false), "a better placed teammate takes it instead");
        assertFalse(CombatPlan.assigned(1.0, 1, 0, 0, true, false), "someone is already on it");
        assertTrue(CombatPlan.assigned(1.0, 1, 0, 1, true, true), "join when the fighter on it asks for help");
        assertTrue(CombatPlan.assigned(4.0, 1, 0, 0, true, false), "a ravager gets a second fighter");
        assertFalse(CombatPlan.assigned(4.0, 1, 0, 1, true, false));
        assertEquals(4, CombatPlan.fighters(2.2, true));
    }

    @Test void anUnarmedFighterCountsToo() {
        // Two unarmed workers and then an armed one used to end up on one zombie, all uncalled.
        assertFalse(CombatPlan.assigned(1.0, 0, 1, 0, false, false), "no second worker with bare hands");
        assertTrue(CombatPlan.assigned(1.0, 0, 1, 0, true, false), "an armed one relieves it");
        assertFalse(CombatPlan.assigned(1.0, 1, 1, 0, true, false), "and then nobody else comes");
        assertFalse(CombatPlan.assigned(1.0, 0, 2, 0, true, false), "never a third");
        assertTrue(CombatPlan.assigned(1.0, 0, 2, 0, true, true), "unless one of them calls");
    }

    @Test void healthFloorsDependOnProvocationAndOdds() {
        assertTrue(CombatPlan.healthyEnough(9, 1, false, true), "strike back at nine health");
        assertFalse(CombatPlan.healthyEnough(8, 1, true, true), "retreat at four hearts");
        assertFalse(CombatPlan.healthyEnough(11, 1, false, false), "no new fight while wounded");
        assertTrue(CombatPlan.healthyEnough(13, 1, false, false));
        assertFalse(CombatPlan.healthyEnough(10, 2, true, true), "a crowd raises the floor");
        assertEquals(8, CombatPlan.retreatHealth(1));
        assertEquals(10, CombatPlan.retreatHealth(3));
    }

    @Test void healthFloorsFollowTheBlowThroughTheArmor() {
        double bare = CombatPlan.blow(3, 0, 0), iron = CombatPlan.blow(3, 8, 0);
        assertEquals(3, bare, 1e-9);
        assertEquals(2.22, iron, 0.01, "a zombie against an iron helmet and chestplate");
        assertTrue(CombatPlan.healthyEnough(9, 1, false, true, bare), "strike back at nine health");
        assertFalse(CombatPlan.healthyEnough(3, 1, true, true, bare), "the next hit would be the end");
        assertFalse(CombatPlan.healthyEnough(5, 1, false, false, bare), "no new fight with two hits left");
        assertTrue(CombatPlan.healthyEnough(6, 1, false, false, bare));
        assertFalse(CombatPlan.healthyEnough(4, 2, true, true, bare), "a crowd raises the floor");
        assertTrue(CombatPlan.healthyEnough(4, 3, true, true, iron), "armor lowers it");
        // Against an axe that takes thirteen the floor stays reachable. Nobody outruns it at three hearts.
        assertEquals(6, CombatPlan.retreatHealth(1, 13));
        assertEquals(8, CombatPlan.retreatHealth(3, 13));
    }

    @Test void blowsScaleWithDifficultyAndArmor() {
        assertEquals(0, CombatPlan.onDifficulty(3, 0));
        assertEquals(2.5, CombatPlan.onDifficulty(3, 1), 1e-9);
        assertEquals(3, CombatPlan.onDifficulty(3, 2), 1e-9);
        assertEquals(4.5, CombatPlan.onDifficulty(3, 3), 1e-9);
        assertEquals(12.17, CombatPlan.blow(13, 8, 0), 0.02, "an axe goes through half of it");
    }

    @Test void meleeTimingWaitsForChargeAndStrikesInReach() {
        assertEquals(STRIKE, CombatPlan.melee(2.6, true, 0, 0.1, false, false, false, false, 1.43));
        assertEquals(APPROACH, CombatPlan.melee(4.5, false, 0, 0, false, false, false, false, 1.43));
        // Recharging inside a zombie's reach: back away.
        assertEquals(BACK_OFF, CombatPlan.melee(1.5, true, 8, 0.1, false, false, false, false, 1.43));
        // Recharging at a comfortable gap: sidestep instead of trading blows.
        assertEquals(STRAFE, CombatPlan.melee(2.6, true, 8, 0, false, false, false, false, 1.43));
        // Far away and slow to charge: close in so the swing is ready on arrival.
        assertEquals(APPROACH, CombatPlan.melee(6, false, 5, 0, false, false, false, false, 1.43));
    }

    @Test void criticalHitsAreTimedOnTheDescent() {
        // A still target in reach and a charge about to complete: jump now.
        assertEquals(JUMP, CombatPlan.melee(2.2, true, 5, 0, true, false, false, false, 1.43));
        assertEquals(HOLD, CombatPlan.melee(2.2, true, 8, 0, true, false, false, false, 1.43));
        // A charging mob would land its hit during the jump. Strike from the ground.
        assertEquals(STRIKE, CombatPlan.melee(2.2, true, 0, 0.15, true, false, false, false, 1.43));
        // Rising: wait. Falling with a full charge in reach: swing.
        assertEquals(WAIT, CombatPlan.melee(2.2, true, 0, 0, true, true, true, false, 1.43));
        assertEquals(STRIKE, CombatPlan.melee(2.2, true, 0, 0, true, true, true, true, 1.43));
        assertEquals(WAIT, CombatPlan.melee(3.6, false, 0, 0, true, true, true, true, 1.43));
        // A jump is never planned without clearance or near another threat.
        assertEquals(STRIKE, CombatPlan.melee(2.2, true, 0, 0, false, false, false, false, 1.43));
    }

    @Test void freshAttackersAndCloseThreatsBeatAnOrdinaryTargetLock() {
        int previous = CombatPlan.priority(5, false, false);
        int fresh = CombatPlan.priority(12, true, false);
        int spider = CombatPlan.priority(3.5, false, false);
        assertTrue(CombatPlan.priority(3, true, false) < spider);
        assertTrue(spider < fresh, "do not turn away from a close attacker for a distant shot");
        assertTrue(fresh < previous);
        assertTrue(CombatPlan.priority(16, false, true) < previous);
        assertEquals(previous, CombatPlan.priority(16.01, false, true));
    }

    @Test void shieldWarmupAndExposedArcherThresholdsAreInclusive() {
        assertTrue(CombatPlan.lateToRaise(5, false));
        assertFalse(CombatPlan.lateToRaise(5.1, false));
        assertFalse(CombatPlan.lateToRaise(1, true));
        assertTrue(CombatPlan.exposedToArcher(6, 6, false, false, false));
        assertFalse(CombatPlan.exposedToArcher(6, 5, false, false, false));
        assertFalse(CombatPlan.exposedToArcher(6, 10, true, false, false));
        assertFalse(CombatPlan.exposedToArcher(6, 10, false, true, false));
        assertFalse(CombatPlan.exposedToArcher(7, 10, false, false, false));
        assertFalse(CombatPlan.exposedToArcher(4, 7, false, false, true), "continue after a successful counter");
    }

    @Test void earlierImpactWinsRegardlessOfQueryOrder() {
        var slow = new CombatPlan.Approach(.1, 8);
        var fast = new CombatPlan.Approach(.4, 5);
        assertTrue(CombatPlan.earlier(slow, null));
        assertTrue(CombatPlan.earlier(fast, slow));
        assertFalse(CombatPlan.earlier(slow, fast));
        assertTrue(CombatPlan.earlier(new CombatPlan.Approach(.1, 5), fast));
        assertFalse(CombatPlan.earlier(fast, fast));
    }

    @Test void arrowDragSlowsTheShotBeforeTheNextTick() {
        var path = CombatPlan.closest(3.98, 1, 0, -2, 0, 0, 0, .99, 0, 1, 0, 8);
        assertEquals(2, path.ticks(), 1e-9);
        assertEquals(0, path.distance(), 1e-9);
        assertFalse(CombatPlan.incoming(new CombatPlan.Approach(0, 0), 2));
        assertFalse(CombatPlan.incoming(new CombatPlan.Approach(.1, 4), .25));
    }

    @Test void shieldGuardsBetweenSwingsAndLowersToStrike() {
        assertFalse(CombatPlan.block(false, true, true, true, false, true), "no usable shield");
        assertTrue(CombatPlan.block(true, true, false, false, true, true), "an arrow outranks a swing");
        assertFalse(CombatPlan.block(true, false, true, true, true, true), "lower to strike");
        assertTrue(CombatPlan.block(true, false, false, true, false, true), "guard while recharging");
        assertTrue(CombatPlan.block(true, false, true, false, false, false), "an archer is drawing");
        assertFalse(CombatPlan.block(true, false, false, false, false, false));
    }

    @Test void projectilesAreJudgedByTheirObservedFlightPath() {
        // An arrow 10 blocks out flying straight at the chest at 2 blocks per tick.
        var straight = CombatPlan.closest(10, 1.2, 0, -2, 0, 0, 0, 0, 1.2, 0, 20);
        assertEquals(0, straight.distance(), 1e-9);
        assertEquals(5, straight.ticks(), 1e-9);
        assertTrue(CombatPlan.incoming(straight, 2));
        // The same arrow aimed three blocks to the side.
        var wide = CombatPlan.closest(10, 1.2, 3, -2, 0, 0, 0, 0, 1.2, 0, 20);
        assertFalse(CombatPlan.incoming(wide, 2));
        // Flying away, or lying still in the ground.
        assertFalse(CombatPlan.incoming(CombatPlan.closest(2, 1, 0, 2, 0, 0, 0, 0, 1, 0, 20), 2));
        assertFalse(CombatPlan.incoming(CombatPlan.closest(1, 1, 0, 0, 0, 0, 0, 0, 1, 0, 20), 0));
        // Still 20 ticks out: there is time to finish a swing first.
        assertFalse(CombatPlan.incoming(CombatPlan.closest(30, 1, 0, -1.5, 0, 0, 0, 0, 1, 0, 30), 1.5));
    }

    @Test void gravityBendsAnArrowIntoOrOutOfTheBody() {
        // Fired level from 12 blocks at 1.5 per tick, an arrow drops about a block and a half
        // before arrival: aimed at the head it hits the chest, aimed at the chest it hits the feet.
        var head = CombatPlan.closest(12, 2.6, 0, -1.5, 0, 0, 0.05, 0, 1.2, 0, 20);
        assertTrue(CombatPlan.incoming(head, 1.5), "drop into the chest " + head);
        var lofted = CombatPlan.closest(12, 1.2, 0, -1.5, 0.6, 0, 0.05, 0, 1.2, 0, 20);
        assertFalse(CombatPlan.incoming(lofted, 1.6), "a lob passes overhead " + lofted);
    }

    @Test void bowAimCompensatesForGravityAndDrag() {
        double flat = CombatPlan.elevation(20, 0, 3, 0.05, 0.99);
        assertTrue(flat > 0 && flat < Math.toRadians(8), "slight lift at 20 blocks: " + Math.toDegrees(flat));
        assertEquals(0, CombatPlan.heightAt(20, flat, 3, 0.05, 0.99), 0.01);
        double up = CombatPlan.elevation(20, 6, 3, 0.05, 0.99);
        assertTrue(up > flat);
        assertEquals(6, CombatPlan.heightAt(20, up, 3, 0.05, 0.99), 0.01);
        double down = CombatPlan.elevation(10, -4, 3, 0.05, 0.99);
        assertTrue(down < 0);
        // A half-drawn bow cannot reach 60 blocks.
        assertTrue(Double.isNaN(CombatPlan.elevation(60, 0, 1, 0.05, 0.99)));
        assertEquals(7, CombatPlan.flightTicks(20, flat, 3, 0.99));
    }

    @Test void aSteepLedgeCanBeInsideTheArchersRange() {
        for (int rise : new int[] {13, -13}) {
            double angle = CombatPlan.elevation(7, rise, 3, 0.05, 0.99);
            assertEquals(rise, CombatPlan.heightAt(7, angle, 3, 0.05, 0.99), 0.01);
            assertTrue(CombatPlan.flightTicks(7, angle, 3, 0.99) < 10);
        }
    }

    @Test void theWoundedLetAnAttackerCome() {
        assertTrue(CombatPlan.frail(6.5, 3), "a zombie needs three blows");
        assertFalse(CombatPlan.frail(6.5, 1.5), "in armor it takes five");
        assertFalse(CombatPlan.frail(10, 13), "an axe kills at any health, so distance is no help to wait for");
    }

    @Test void helpAndPursuitStayLocal() {
        assertTrue(CombatPlan.assist(24, 20, 18, true, false));
        assertFalse(CombatPlan.assist(30, 20, 18, true, false), "too far from own work");
        assertFalse(CombatPlan.assist(8, 12, 18, true, false), "too hurt to help");
        assertFalse(CombatPlan.assist(8, 20, 18, false, false), "unarmed");
        assertFalse(CombatPlan.assist(8, 20, 18, true, true), "already fighting");
        // Measured from where the mob was first seen: a zombie spotted 20 blocks away can be reached.
        assertTrue(CombatPlan.leashed(27, 22, 20, false, false));
        assertFalse(CombatPlan.leashed(29, 22, 20, false, false));
        assertTrue(CombatPlan.leashed(31, 22, 20, true, false), "an attacker is followed further");
        assertFalse(CombatPlan.leashed(10, 33, 20, false, false), "the mob itself ran off");
        // A fleeing or kiting mob that is still taking damage earns ten more blocks.
        assertTrue(CombatPlan.leashed(37, 30, 20, false, true));
        assertFalse(CombatPlan.leashed(39, 30, 20, false, true));
        assertEquals(46, CombatPlan.leash(24, true, true));
    }
}
