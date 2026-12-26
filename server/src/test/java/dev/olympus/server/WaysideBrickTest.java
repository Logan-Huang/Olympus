package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class WaysideBrickTest {
    private static final BlockPos SITE = new BlockPos(104, -51, 100);
    private final KilnLoads loads = new KilnLoads();
    private final SchematicBuild build;
    private final Skill worker;

    @BeforeAll static void registry() { ClickBench.start(); }

    WaysideBrickTest() {
        var model = new SchematicFile.Model("schem", 3, 1, 1, List.of("minecraft:bricks", "minecraft:brick_wall"),
                new short[]{0, 0, 1}, 3, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("yard-brick.schem", model, VanillaBook.RECIPES, Map.of());
        var scout = new Agent("Atlas", "Atlas");
        build = new SchematicBuild(plan, SITE, List.of(scout), null, null, VanillaBook.RECIPES, null);
        worker = build.member(scout);
    }

    private KilnLoads.Kiln load(BlockPos site, int offset, String product, int ready, int cooking) {
        var at = SiteKiln.cell(site.north(4).east(offset));
        var kiln = loads.learn(at, SiteKiln.cell(site), at, false, 0);
        loads.closed(kiln, product, ready, cooking, at, 0);
        return kiln;
    }

    private void expect(int clay, Map<String, Integer> pack) throws ReflectiveOperationException {
        var method = worker.getClass().getDeclaredMethod("wayside", String.class, Map.class, KilnLoads.class, Predicate.class);
        method.setAccessible(true);
        Predicate<String> equipped = item -> true;
        var wants = method.invoke(worker, "spruce_log", new HashMap<>(pack), loads, equipped);
        assertEquals(clay == 0 ? List.of() : List.of(new WayWant("clay_ball", clay)), wants);
        assertEquals(Map.of("bricks", 2, "brick_wall", 1), build.due());
        assertEquals(0, build.verified());
    }

    @Test void priceTwoBlocksAndOneBenchWallThroughBothPaidFires() throws ReflectiveOperationException {
        expect(8, Map.of()); // 32 outstanding exceeds the handful limit.
        expect(16, Map.of("clay_ball", 16));
        var first = load(SITE, 1, "brick", 6, 10);
        expect(16, Map.of());
        expect(12, Map.of("clay_ball", 4));
        expect(0, Map.of("clay_ball", 16));
        load(SITE, 2, "brick", 0, 16);
        assertTrue(loads.visit(first, "collector"));
        expect(0, Map.of());
        assertEquals(32, loads.holding(SiteKiln.cell(SITE), "brick"));
    }

    @Test void noSecondBankDuringBothFiringsEvenWithAnotherScoutsReservation() throws ReflectiveOperationException {
        load(SITE, 1, "brick", 10, 6);
        load(SITE, 2, "brick", 4, 12);
        // Held includes other scouts' open wayside reservations as well as real stacks.
        expect(0, Map.of("clay_ball", 16));
        expect(0, Map.of());
    }

    @Test void onlyCurrentLocalBrickLoadsCoverTheScout() throws ReflectiveOperationException {
        load(SITE.east(100), 1, "brick", 16, 0);
        load(SITE, 2, "glass", 0, 16);
        expect(8, Map.of());
        var first = load(SITE, 3, "brick", 16, 0);
        expect(16, Map.of());
        loads.closed(first, "brick", 0, 0, first.at, 100);
        expect(16, Map.of("brick", 16));
        expect(8, Map.of());
        var retry = load(SITE, 4, "brick", 0, 16);
        for (int tick : List.of(200, 400, 600)) loads.missed(retry, tick);
        expect(8, Map.of());
    }
}
