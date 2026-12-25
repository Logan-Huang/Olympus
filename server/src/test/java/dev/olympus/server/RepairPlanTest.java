package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class RepairPlanTest {
    private static final BlockPos CORNER = new BlockPos(100, 64, 200);

    private final Map<BlockPos, BlockState> world = new HashMap<>();
    private final Map<BlockPos, BlockState> drawing = new HashMap<>();
    private final Map<BlockPos, BlockState> lost = new LinkedHashMap<>();

    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** A hut of 7 by 7: floor, walls three high, flat roof at row 4. */
    private void hut() {
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) for (int y = 0; y < 5; y++)
            if (y == 0 || y == 4 || x == 0 || z == 0 || x == 6 || z == 6) build(x, y, z, Blocks.STONE_BRICKS.defaultBlockState());
    }

    private static BlockPos at(int x, int y, int z) { return CORNER.offset(x, y, z); }

    private void build(int x, int y, int z, BlockState state) {
        world.put(at(x, y, z), state);
        drawing.put(at(x, y, z), state);
    }

    private void lose(int x, int y, int z) { lost.put(at(x, y, z), world.remove(at(x, y, z))); }

    private BlockState now(BlockPos pos) { return world.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }

    private RepairPlan.Draft draft(Set<BlockPos> wait, List<BlockPos> steps) {
        return RepairPlan.draft("Hut", CORNER, lost, wait::contains, steps, this::now, drawing::containsKey);
    }

    private static String cell(RepairPlan.Draft d, BlockPos pos) {
        var p = pos.subtract(d.origin());
        return d.model().state(p.getX(), p.getY(), p.getZ());
    }

    /** The repairs look after a crew from the tick on in which it is called, and its first step may be a tick later. */
    @Test void aCrewThatHasNotBegunYetCanBeAskedEverything() {
        hut();
        build(1, 1, 1, Blocks.FURNACE.defaultBlockState());
        for (int y = 1; y < 4; y++) lose(3, y, 0);
        lose(1, 1, 1);
        var c = new RepairCase("hut@100", "Hut.schem");
        c.look(new SiteDamage.Site(c.id, c.name, CORNER, 7, 5, 7, lost, 0, true, Set.of(), Map.of()));
        c.draft = draft(Set.of(), List.of());
        c.job = new SchematicBuild(c.draft.plan(List.of()), List.of(new Agent("Iris", "Iris")), null, List.of(), c);
        c.movedAt = 1000;
        assertTrue(c.job.active());
        assertNull(c.job.vacancy(1000));
        assertFalse(c.moved(1000) && c.moved(1000));
        assertFalse(c.job.fetching());
        assertNull(c.job.blocker());
        assertFalse(c.stale(1000, c.job.idle(), c.job.fetching()));
        assertEquals("Hut: 0 of 4 damaged blocks repaired", c.report());
        // A player puts the furnace back at once.
        lost.remove(at(1, 1, 1));
        c.look(new SiteDamage.Site(c.id, c.name, CORNER, 7, 5, 7, lost, 0, true, Set.of(), Map.of()));
        c.job.waive(c::dropped);
        assertEquals("Hut: 1 of 4 damaged blocks repaired", c.report());
        assertEquals(List.of(), c.job.temporary());
    }

    @Test void onlyTheGapIsWorkAndItsNeighboursHoldIt() {
        hut();
        for (int y = 1; y < 4; y++) lose(3, y, 0);
        var d = draft(Set.of(), List.of());
        assertEquals(CORNER.getY(), d.origin().getY());
        assertEquals(3, d.work().size());
        assertEquals("minecraft:stone_bricks", cell(d, at(3, 2, 0)));
        assertTrue(d.beside().get(at(2, 2, 0)).is(Blocks.STONE_BRICKS));
        assertNull(cell(d, at(2, 2, 0)), "it stands and is no work");
        // The room behind and the yard in front are nobody's business.
        assertNull(cell(d, at(3, 2, 1)));
        assertNull(cell(d, at(3, 2, -1)));
        var plan = d.plan(List.of());
        assertEquals(3, plan.targets.size());
        assertTrue(plan.temps.isEmpty(), "no column under a gap between standing walls");
    }

    @Test void aRoofEdgeHangsOnTheStandingRoof() {
        hut();
        for (int x = 2; x < 5; x++) for (int z = 2; z < 5; z++) lose(x, 4, z);
        var plan = draft(Set.of(), List.of()).plan(List.of());
        assertTrue(plan.temps.isEmpty());
        assertEquals(0, plan.report.impossible());
    }

    @Test void whatSlidIntoTheHoleIsCleared() {
        hut();
        lose(3, 0, 3);
        world.put(at(3, 0, 3), Blocks.SAND.defaultBlockState());
        world.put(at(3, 1, 3), Blocks.SAND.defaultBlockState());
        var d = draft(Set.of(), List.of());
        assertEquals("minecraft:stone_bricks", cell(d, at(3, 0, 3)));
        assertEquals("minecraft:air", cell(d, at(3, 1, 3)));
        for (int y = 2; y < 4; y++) world.put(at(3, y, 3), Blocks.SAND.defaultBlockState());
        assertEquals("minecraft:air", cell(draft(Set.of(), List.of()), at(3, 3, 3)), "a whole heap of it");
        for (int y = 2; y < 4; y++) world.remove(at(3, y, 3));
        // A gravel path that belongs to the building stays.
        build(3, 1, 3, Blocks.GRAVEL.defaultBlockState());
        assertNull(cell(draft(Set.of(), List.of()), at(3, 1, 3)));
    }

    @Test void snowUnderAHoleInTheRoofIsSwept() {
        hut();
        lose(3, 4, 3);
        world.put(at(3, 1, 3), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3));
        var d = draft(Set.of(), List.of());
        assertEquals("minecraft:stone_bricks", cell(d, at(3, 0, 3)));
        assertEquals("minecraft:air", cell(d, at(3, 1, 3)));
        var plan = d.plan(List.of());
        assertEquals(1, plan.indoorAir.length);
        // Under an eave there is no room, whatever lies on the grass.
        lost.clear();
        world.put(at(3, 4, 3), Blocks.STONE_BRICKS.defaultBlockState());
        build(7, 4, 3, Blocks.STONE_BRICKS.defaultBlockState());
        world.put(at(7, -1, 3), Blocks.DIRT.defaultBlockState());
        lose(7, 4, 3);
        assertEquals(0, draft(Set.of(), List.of()).plan(List.of()).indoorAir.length);
    }

    @Test void aDoorGoesInWhole() {
        hut();
        var door = Blocks.SPRUCE_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
        build(3, 1, 0, door);
        build(3, 2, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        lose(3, 2, 0);
        lose(3, 1, 0);
        var d = draft(Set.of(at(3, 1, 0)), List.of());
        assertEquals(Set.of(at(3, 1, 0), at(3, 2, 0)), Set.copyOf(d.work()));
        var plan = d.plan(List.of());
        assertEquals(1, plan.targets.stream().filter(t -> t.item().equals("spruce_door")).count());
    }

    @Test void statesAreKeptAndStandingBlocksAreTakenAsTheyAre() {
        hut();
        var stair = Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST);
        build(6, 4, 3, stair);
        lose(6, 4, 3);
        // Somebody has put glass beside it since. It holds the stair as well as the wall did, and nobody puts the wall back.
        world.put(at(6, 4, 2), Blocks.GLASS.defaultBlockState());
        var d = draft(Set.of(), List.of());
        assertTrue(cell(d, at(6, 4, 3)).contains("facing=west"));
        assertTrue(d.beside().get(at(6, 4, 2)).is(Blocks.GLASS));
        assertNull(cell(d, at(6, 4, 2)));
    }

    @Test void waitingCellsAndLeftoverSteps() {
        hut();
        lose(3, 1, 0);
        lose(3, 2, 0);
        var d = draft(Set.of(at(3, 1, 0)), List.of());
        assertEquals(List.of(at(3, 2, 0)), d.work());
        assertNull(cell(d, at(3, 1, 0)));
        assertNull(draft(Set.copyOf(lost.keySet()), List.of()));
        lost.clear();
        assertNull(draft(Set.of(), List.of()));
        // Nothing is missing any more, but a column still stands before the wall.
        var left = draft(Set.of(), List.of(at(3, 1, -1), at(3, 2, -1)));
        assertNotNull(left);
        assertTrue(left.work().isEmpty());
        assertNotNull(left.plan(List.of()));
    }

    @Test void largeDamageIsDoneInTurns() {
        for (int x = 0; x < 60; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < 3; z++) {
            build(x, y, z, Blocks.STONE_BRICKS.defaultBlockState());
            if (x > 2) lose(x, y, z);
        }
        var d = draft(Set.of(), List.of());
        assertTrue(d.work().size() <= RepairPlan.CELLS);
        assertTrue(d.model().width() <= 2 * RepairPlan.SPAN + 3);
    }

    @Test void countsWhatIsBackAndWhatIsNewlyGone() {
        var c = new RepairCase("schematic:1,2,3:abc", "Frostpine-Lodge");
        var state = Blocks.STONE.defaultBlockState();
        assertTrue(c.look(site(Map.of(at(0, 0, 0), state, at(1, 0, 0), state, at(2, 0, 0), state))));
        assertFalse(c.look(site(Map.of(at(2, 0, 0), state))));
        assertEquals("Frostpine-Lodge: 2 of 3 damaged blocks repaired", c.report());
        assertTrue(c.look(site(Map.of(at(2, 0, 0), state, at(5, 0, 0), state))));
        assertEquals(4, c.total());
        assertFalse(c.look(null));
        assertEquals(0, c.missing());
        assertEquals(4, new RepairCase(c.save()).repaired());
        assertTrue(c.key().matches("[0-9a-f]{16}"));
        c.why = "nobody has glass";
        assertTrue(c.report().endsWith("Waiting: nobody has glass"));
    }

    private static SiteDamage.Site site(Map<BlockPos, BlockState> lost) {
        return new SiteDamage.Site("schematic:1,2,3:abc", "Frostpine-Lodge", CORNER, 9, 9, 9, lost, 0, true, Set.of(), Map.of());
    }

    @Test void moreDamageGetsMoreHands() {
        assertEquals(1, SiteRepairs.hands(3));
        assertEquals(2, SiteRepairs.hands(23));
        assertEquals(3, SiteRepairs.hands(100));
        assertEquals(4, SiteRepairs.hands(400));
    }
}
