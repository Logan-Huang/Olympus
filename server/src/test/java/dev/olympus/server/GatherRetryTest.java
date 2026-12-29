package dev.olympus.server;

import dev.olympus.server.Skill.Outcome;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GatherRetryTest {
    private static final String CLAY = "clay_ball";
    private static final int MISS = 100, DELIVERY = MISS + 1;
    private SchematicBuild build;
    private Skill worker, peer;
    private SiteErrand errand;

    @BeforeAll static void registry() { ClickBench.start(); }

    @BeforeEach void start() {
        var a = new Agent("Hephaestus", "Hephaestus");
        var b = new Agent("Apollo", "Apollo");
        var model = new SchematicFile.Model("schem", 1, 1, 1, List.of("minecraft:bricks"), new short[1], 1, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("Yard.schem", model, List.of(), Map.of());
        build = new SchematicBuild(plan, BlockPos.ZERO, List.of(a, b), null, null, List.of(), null);
        worker = build.member(a);
        peer = build.member(b);
        errand = new SiteErrand(null, a, new SupplyPlan.Load(SupplyPlan.Work.GATHER, CLAY, 16),
                List.of(), BlockPos.ZERO, BlockPos.ZERO, null);
    }

    private static Field field(Object owner, String name) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static int until(Object owner, String name) throws Exception {
        var deadline = ((Map<?, ?>) field(owner, name).get(owner)).get(CLAY);
        return deadline == null ? 0 : (int) deadline;
    }

    /** report() calls closed while the trip is still nested. The outer errand ends on the following shift. */
    private void searched() throws Exception {
        field(worker, "child").set(worker, errand);
        var closed = worker.getClass().getDeclaredMethod("closed", String.class, int.class);
        closed.setAccessible(true);
        closed.invoke(worker, CLAY, MISS);
        assertEquals(MISS + 4800, until(worker, "shunned"));
    }

    private void deliver(Outcome outcome) throws Exception {
        field(worker, "child").set(worker, null);
        field(worker, "lastTurn").setInt(worker, DELIVERY);
        var delivered = worker.getClass().getDeclaredMethod("delivered", SiteErrand.class, Outcome.class);
        delivered.setAccessible(true);
        assertEquals(Outcome.RUNNING, delivered.invoke(worker, errand, outcome));
    }

    @Test void failedHandoffPreservesSearchersLongMissAndPeersShortSiteDelay() throws Exception {
        searched();
        deliver(Outcome.FAILED);
        assertEquals(MISS + 4800, until(worker, "shunned"));
        assertEquals(MISS + 400, until(build, "supplyRetry"));
        assertEquals(0, until(peer, "shunned"));
    }

    @Test void failureBeforeSearchingOnlyPausesThisWorkerBriefly() throws Exception {
        deliver(Outcome.FAILED);
        assertEquals(DELIVERY + 400, until(worker, "shunned"));
        assertEquals(0, until(build, "supplyRetry"));
    }

    @Test void idleCrewCanStillReopenThePersonalMiss() throws Exception {
        searched();
        deliver(Outcome.FAILED);
        var retry = SchematicBuild.class.getDeclaredMethod("retryAll", int.class);
        retry.setAccessible(true);
        retry.invoke(build, MISS + 400);
        assertEquals(0, until(worker, "shunned"));
    }

    @Test void successfulWorkStillRecordsProgressAndNoMiss() throws Exception {
        field(errand, "worked").setBoolean(errand, true);
        deliver(Outcome.SUCCESS);
        assertEquals(DELIVERY, field(worker, "gained").getInt(worker));
        assertEquals(0, until(worker, "shunned"));
    }
}
