package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class SiteCallTest {
    @BeforeAll static void registry() { ClickBench.start(); }

    /** Four walls of stone, five high, and a first crew of so many that has not set out yet. */
    private static SchematicBuild house(int side, int crew) {
        int height = 5;
        short[] cells = new short[side * side * height];
        int walls = 0;
        for (int i = 0; i < cells.length; i++) {
            int x = i % side, z = i / side % side;
            boolean wall = x == 0 || z == 0 || x == side - 1 || z == side - 1;
            cells[i] = (short) (wall ? 1 : 0);
            if (wall) walls++;
        }
        var plan = SchematicPlan.analyze("walls", new SchematicFile.Model("schem", side, height, side,
                List.of("minecraft:air", "minecraft:cobblestone"), cells, walls, 0, 0, 0, 1), List.of(), Map.of());
        var hands = IntStream.range(0, crew).mapToObj(i -> new Agent("slot" + i, "Member" + i)).toList();
        var build = new SchematicBuild(plan, new BlockPos(100, 64, 200), hands, null, null, List.of(), null);
        hands.forEach(build::member);
        return build;
    }

    /** At the moment of the order nobody has seen the ground. The large house takes all twenty-five, the small one only as many as fit. */
    @Test void aHouseThatAPlayerWaitsForHasRoomBeforeAnybodyIsThere() {
        var lodge = house(20, 5);
        lodge.awaited = true;
        assertEquals(20, lodge.need().room());
        var cottage = house(7, 5);
        cottage.awaited = true;
        assertEquals(2, cottage.need().room(), "The first five are on the way and count");
        assertEquals(0, house(7, 7).need().hands(), "Without a player waiting only those who stand there count");
    }

    @Test void nobodyIsCalledToAFullCrew() {
        var lodge = house(20, 25);
        lodge.awaited = true;
        assertEquals(0, lodge.need().room());
    }

    /** Out of a protected spawn everybody may walk, but only for a house that a player waits for. */
    @Test void theProtectedSpawnKeepsNobodyFromAnOrder() {
        var ordered = house(7, 5);
        ordered.awaited = true;
        var own = house(7, 5);
        assertTrue(SiteCall.reaches(false, ordered));
        assertFalse(SiteCall.reaches(false, own));
        assertTrue(SiteCall.reaches(true, own));
    }

    /** Twenty residents stand at the spawn. All of them are on the way within a second, and never two in one tick. */
    @Test void oneATickAsLongAsSomebodyComes() {
        var call = new SiteCall();
        Object house = "house";
        int came = 0, last = -1;
        for (int now = 700; now < 740; now++) if (call.due(house, now)) {
            boolean comes = came < 20;
            call.called(comes, now);
            if (comes) { came++; last = now; }
        }
        assertEquals(20, came);
        assertEquals(719, last);
    }

    /** Whoever is up in a tree or at a meal at the first call is asked again soon, but not in every tick. */
    @Test void asksAgainAfterAWhileWhenNobodyCould() {
        var call = new SiteCall();
        Object house = "house";
        int asked = 0;
        for (int now = 0; now < 200; now++) if (call.due(house, now)) {
            asked++;
            call.called(false, now);
        }
        assertEquals(200 / SiteCall.PAUSE, asked);
    }

    /** Later on the decision rounds send whoever is needed, as before. */
    @Test void endsAfterTheFirstMinuteAndBeginsAnewWithTheNextOrder() {
        var call = new SiteCall();
        Object house = "house", barn = "barn";
        assertFalse(call.due(null, 10));
        assertTrue(call.due(house, 10));
        assertFalse(call.due(house, 10 + SiteCall.FRESH));
        assertTrue(call.due(barn, 11 + SiteCall.FRESH));
        assertFalse(call.due(null, 12 + SiteCall.FRESH));
    }

    private static Skill plan(String name) {
        return new Skill() {
            @Override public String skillName() { return name; }
            @Override public String detail() { return name; }
            @Override public Outcome tick(carpet.patches.EntityPlayerMPFake player) { return Outcome.RUNNING; }
            @Override public void stop(carpet.patches.EntityPlayerMPFake player) {}
        };
    }

    /** Whoever fills a hole somewhere comes at once. Somebody with a meal for others or on the way out of a hole does not. */
    @Test void aHoleInTheGroundWaitsForTheHouse() {
        for (var name : List.of("crater", "gather", "survey")) assertFalse(SiteCall.kept(plan(name)), name);
        for (var name : List.of("mealrun", "foodtrip", "share", "sleep", "descent", "exit", "hole_exit", "watch")) assertTrue(SiteCall.kept(plan(name)), name);
    }

    /** The hole that somebody has left for the house is on offer again, with all the cells that are still open, for whoever is free first. */
    @Test void theHoleIsFilledLater() {
        var hole = new Craters.Crater(new BlockPos(0, 64, 0), CraterPlan.Kind.BLAST, 0);
        hole.cells.put(new BlockPos(0, 64, 0), "minecraft:dirt");
        hole.cells.put(new BlockPos(1, 64, 0), "minecraft:dirt");
        hole.worker = java.util.UUID.randomUUID();
        hole.lease = 1_100;
        hole.free(1_000, false);
        assertNull(hole.worker);
        assertEquals(2, hole.cells.size());
        assertTrue(hole.lease <= 1_100 && hole.retryAt <= 1_100, "after five seconds, not after the wait for a job that failed");
        assertEquals(0, hole.failures);
    }
}
