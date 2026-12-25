package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CreeperAlarmTest {
    private static final double SWORD = CreeperAlarm.fit(6, false, true, 0, 20, 20), ARCHER = CreeperAlarm.fit(6, true, true, 6, 20, 20);

    private static UUID id(int n) { return new UUID(0, n); }

    private static CreeperAlarm.Hand hand(int n, double x, double fit, boolean bow, boolean busy) {
        return new CreeperAlarm.Hand(id(n), "R" + n, new Vec3(x, 64, 0), fit, bow, busy, 100);
    }

    private static CreeperAlarm.Threat threat(int n, double x, double wall, boolean charged) {
        return new CreeperAlarm.Threat(n, new Vec3(x, 64, 0), wall, charged);
    }

    @Test void onlySomebodyArmedFedAndHealthyGoes() {
        assertEquals(0, CreeperAlarm.fit(1, false, true, 20, 20, 20), "bare hands");
        assertEquals(0, CreeperAlarm.fit(6, true, true, 20, 12, 20), "wounded");
        assertEquals(0, CreeperAlarm.fit(6, true, true, 20, 20, 7), "hungry");
        assertTrue(CreeperAlarm.fit(1, true, false, 0, 20, 20) > 0, "a bow alone will do");
        assertTrue(ARCHER > SWORD);
    }

    @Test void oneDefenderForEachCreeper() {
        var hands = List.of(hand(1, 0, SWORD, false, false), hand(2, 3, SWORD, false, false), hand(3, 6, SWORD, false, false));
        var sent = CreeperAlarm.assign(List.of(threat(7, 20, 12, false), threat(8, 22, 15, false)), hands, Map.of());
        assertEquals(2, sent.size());
        assertEquals(java.util.Set.of(7, 8), java.util.Set.copyOf(sent.values()));
        assertEquals(7, sent.get(id(3)), "the one nearest to a building gets the best placed");
    }

    @Test void closeToAWallASecondOneAtLeisureComesToo() {
        var near = List.of(threat(7, 20, 6, false));
        assertEquals(Map.of(id(1), 7, id(2), 7), CreeperAlarm.assign(near, List.of(hand(1, 0, SWORD, false, false), hand(2, 4, SWORD, false, false)), Map.of()));
        assertEquals(1, CreeperAlarm.assign(near, List.of(hand(1, 0, SWORD, false, true), hand(2, 4, SWORD, false, true)), Map.of()).size(), "builders go on building");
        var two = CreeperAlarm.assign(List.of(threat(7, 20, 6, false), threat(8, 24, 8, false)),
                List.of(hand(1, 0, SWORD, false, false), hand(2, 4, SWORD, false, false)), Map.of());
        assertEquals(java.util.Set.of(7, 8), java.util.Set.copyOf(two.values()), "every creeper has somebody before one has two");
    }

    @Test void theFreeOneGoesBeforeTheBuilder() {
        var sent = CreeperAlarm.assign(List.of(threat(7, 20, 5, false)),
                List.of(hand(1, 12, SWORD, false, true), hand(2, 6, SWORD, false, false)), Map.of());
        assertEquals(Map.of(id(2), 7), sent);
    }

    @Test void anOfferCanBeTakenBack() {
        var alarm = new CreeperAlarm();
        alarm.report(id(1), hand(1, 0, SWORD, false, false));
        alarm.report(id(1), null);
        assertFalse(alarm.on(7, id(1)));
        assertFalse(alarm.taken(7, id(2)));
    }

    @Test void whoeverIsOnTheWayKeepsIt() {
        var hands = List.of(hand(1, 0, SWORD, false, false), hand(2, 4, SWORD, false, false));
        assertEquals(Map.of(id(2), 7), CreeperAlarm.assign(List.of(threat(7, 20, 12, false)), hands, Map.of()));
        assertEquals(Map.of(id(1), 7), CreeperAlarm.assign(List.of(threat(7, 20, 12, false)), hands, Map.of(id(1), 7)));
    }

    @Test void nobodyIsSentTooFarOrAtAChargedOneWithoutABow() {
        assertTrue(CreeperAlarm.assign(List.of(threat(7, 60, 5, false)), List.of(hand(1, 0, ARCHER, true, false)), Map.of()).isEmpty());
        assertTrue(CreeperAlarm.assign(List.of(threat(7, 20, 5, true)), List.of(hand(1, 0, SWORD, false, false)), Map.of()).isEmpty());
        assertEquals(1, CreeperAlarm.assign(List.of(threat(7, 20, 5, true)), List.of(hand(1, 0, ARCHER, true, false)), Map.of()).size());
        assertTrue(CreeperAlarm.assign(List.of(threat(7, 20, 5, false)), List.of(hand(1, 0, 0, true, false)), Map.of()).isEmpty());
    }
}
