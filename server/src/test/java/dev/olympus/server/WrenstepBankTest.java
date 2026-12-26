package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WrenstepBankTest {
    private static final BlockPos ORIGIN = new BlockPos(96, -64, 96);
    private static final BlockPos GAP = ORIGIN.offset(34, 4, 22);

    @BeforeAll static void registry() { ClickBench.start(); }

    // WrenstepBankProbe's terraces. Even seeing every surface as far east as the 16-block
    // sweep permits on arrival at x12 cannot show footing low enough for the last lawn tile.
    private static SiteWays ways(BlockPos feet, int east) {
        var ground = new SchematicRoute.Ground() {
            private int top(Cell c) {
                int x = c.x() - ORIGIN.getX();
                if (c.x() == GAP.getX() && c.z() == GAP.getZ()) return GAP.getY() - 1;
                return ORIGIN.getY() + (x >= 34 ? 4 : 14 - Math.clamp(Math.floorDiv(x - 15, 2), 0, 9));
            }
            @Override public boolean known(Cell c) {
                return c.x() <= ORIGIN.getX() + east || c.x() == feet.getX() && c.z() == feet.getZ();
            }
            @Override public boolean clear(Cell c) { return known(c) && c.y() > top(c); }
            @Override public double stand(Cell c) { return known(c) && c.y() == top(c) + 1 ? c.y() : Double.NaN; }
        };
        return SiteWays.walking(ground, null, new Cell(feet.getX(), feet.getY(), feet.getZ()), feet.getY(), 0,
                new Cell(90, -64, 104), new Cell(136, -38, 122));
    }

    private static void set(Object owner, String key, Object value) throws Exception {
        var field = owner.getClass().getDeclaredField(key);
        field.setAccessible(true);
        field.set(owner, value);
    }

    @Test void aFundedLawnCanBeOutsideTheWholeObservedWalk() throws Exception {
        var cells = new short[37 * 26 * 29];
        Arrays.fill(cells, (short) -1);
        cells[(4 * 29 + 22) * 37 + 34] = 1;
        cells[(4 * 29 + 21) * 37 + 34] = 1;
        cells[(4 * 29 + 22) * 37 + 33] = 2;
        cells[(5 * 29 + 22) * 37 + 33] = 1;
        var model = new SchematicFile.Model("schem", 37, 26, 29,
                List.of("minecraft:air", "minecraft:grass_block[snowy=false]", "minecraft:dirt"),
                cells, 4, 0, 0, 0, 1).withSections(null, 13);
        var plan = SchematicPlan.analyze("Studio-Site-EastBank.schem", model, List.of(), Map.of(),
                (x, y, z) -> y == 3 && (x == 34 && z == 21 || (x == 33 || x == 34) && z == 22)
                        ? ClickBench.state("stone") : null);
        int t = 2;
        assertEquals(5140, plan.targets.get(t).cell());
        assertEquals(0, plan.deps[t].length);
        assertTrue(plan.temps.isEmpty());
        assertTrue(NearbyWork.serves(plan.state(plan.targets.get(t)), Direction.NORTH));
        var agent = new Agent("Atlas", "Atlas");
        var build = new SchematicBuild(plan, ORIGIN, List.of(agent), null, null, List.of(), null);
        var sight = new SchematicSight(ORIGIN, ORIGIN.offset(36, 25, 28));
        set(build, "sight", sight);
        var mark = SchematicBuild.class.getDeclaredMethod("markDone", int.class);
        mark.setAccessible(true);
        for (int i : new int[]{0, 1, 3}) mark.invoke(build, i);
        sight.learn(GAP); // Stale receipt, just as on resume.
        assertTrue(sight.known(GAP.north()));
        var ready = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
        ready.setAccessible(true);
        var worker = build.member(agent);
        var blocked = worker.getClass().getDeclaredMethod("cutOff", BlockPos.class, BlockPos.class, int.class);
        blocked.setAccessible(true);
        set(worker, "reachUntil", 200);
        for (var feet : List.of(ORIGIN.offset(12, 15, 14), ORIGIN.offset(-6, 15, 18))) {
            assertEquals(Map.of("grass_block", 1), build.due());
            assertEquals(true, ready.invoke(build, t, 100));
            var partial = ways(feet, 28);
            assertTrue(partial.whole());
            assertFalse(partial.near(GAP.getX(), GAP.getY(), GAP.getZ()));
            set(worker, "reach", partial);
            assertEquals(true, blocked.invoke(worker, GAP, feet, 100));
            var seen = ways(feet, 40);
            assertNotNull(seen.to(129, -58, 116)); // (33,6,20)
            set(worker, "reach", seen);
            assertEquals(false, blocked.invoke(worker, GAP, feet, 100));
            var pack = Map.of("dirt", 2);
            assertFalse(build.surveyInset(t, feet, pack, partial));
            assertTrue(build.surveyBank(t, feet, pack, partial));
            assertFalse(build.surveyBank(t, feet, Map.of(), partial));
            assertFalse(build.surveyBank(t, feet.above(), pack, partial));
            var ledge = ways(feet, -7);
            assertEquals(1, ledge.places());
            assertFalse(build.surveyBank(t, feet, pack, ledge));

            // Losing the already verified tile reopens the same rank without teaching the descent.
            mark.invoke(build, t);
            assertEquals(GAP, build.checkTargets(pos -> ClickBench.state(pos.equals(GAP) ? "air"
                    : pos.equals(GAP.west()) ? "dirt" : "grass_block")));
            assertTrue(build.surveyBank(t, feet, pack, partial));
        }
        var floor = ORIGIN.offset(12, 15, 14);
        sight.learn(GAP.above());
        assertFalse(build.surveyBank(t, floor, Map.of("dirt", 1), ways(floor, 28)));
    }
}
