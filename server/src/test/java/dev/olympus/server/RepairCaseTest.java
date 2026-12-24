package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class RepairCaseTest {
    private static final BlockPos CORNER = new BlockPos(100, 64, 200);

    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static SiteDamage.Site site(Map<BlockPos, BlockState> lost) {
        return new SiteDamage.Site("lodge@100", "Studio-Frostpine-Lodge.schem", CORNER, 9, 7, 9, lost, 0, true, Set.of(), Map.of());
    }

    private static Map<BlockPos, BlockState> wall(int cells) {
        var lost = new LinkedHashMap<BlockPos, BlockState>();
        for (int i = 0; i < cells; i++) lost.put(CORNER.offset(i, 1, 0), Blocks.SPRUCE_PLANKS.defaultBlockState());
        return lost;
    }

    @Test void countsWhatIsBackInTheOwnersWords() {
        var c = new RepairCase("lodge@100", "Studio-Frostpine-Lodge.schem");
        assertTrue(c.look(site(wall(23))));
        assertEquals("Frostpine Lodge: 0 of 23 damaged blocks repaired", c.report());
        var left = wall(23);
        for (int i = 0; i < 14; i++) left.remove(CORNER.offset(i, 1, 0));
        assertFalse(c.look(site(left)), "nothing is newly missing");
        assertEquals("Frostpine Lodge: 14 of 23 damaged blocks repaired", c.report());
        c.why = "not enough spruce planks";
        assertEquals("Frostpine Lodge: 14 of 23 damaged blocks repaired. Waiting: not enough spruce planks", c.report());
        c.stopped = true;
        assertEquals("Frostpine Lodge: 14 of 23 damaged blocks repaired. Stopped by the owner", c.report());
        left.put(CORNER.offset(0, 1, 0), Blocks.SPRUCE_PLANKS.defaultBlockState());
        assertTrue(c.look(site(left)), "a second blast");
        assertEquals(24, c.total());
    }

    @Test void aRestartKeepsTheStopTheStepsAndTheChests() {
        var c = new RepairCase("lodge@100", "Studio-Frostpine-Lodge.schem");
        c.look(site(wall(3)));
        c.look(site(wall(1)));
        c.stopped = true;
        c.plugged(CORNER.above());
        var box = new RepairCase.Box(CORNER.offset(2, 1, 2));
        box.ours.put("coal", 5);
        box.owed.put("coal", 12);
        c.boxes.put(box.at, box);
        var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var back = new RepairCase(gson.fromJson(gson.toJson(c.save()), RepairCase.Saved.class));
        assertEquals(c.save(), back.save());
        assertEquals(2, back.repaired());
        assertTrue(back.stopped);
        assertEquals(List.of(CORNER.above()), back.stepCells());
        assertEquals(c.key(), back.key());
        // A record from before the chests were kept.
        var old = new RepairCase(gson.fromJson("{\"id\":\"a\",\"name\":\"b\",\"repaired\":1,\"stopped\":false}", RepairCase.Saved.class));
        assertTrue(old.boxes.isEmpty() && old.steps.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new RepairCase.SavedBox(0, 0, 0, Map.of("coal", -1), Map.of()));
    }

    @Test void onlyHolesSomebodyCouldWalkThroughAreClosed() {
        var world = new HashMap<BlockPos, BlockState>();
        for (int x = 0; x < 9; x++) world.put(CORNER.offset(x, 0, 0), Blocks.STONE_BRICKS.defaultBlockState());
        var lost = new LinkedHashMap<BlockPos, BlockState>();
        for (int y = 1; y <= 4; y++) lost.put(CORNER.offset(3, y, 0), Blocks.SPRUCE_PLANKS.defaultBlockState());
        lost.put(CORNER.offset(5, 1, 0), Blocks.LANTERN.defaultBlockState());
        lost.put(CORNER.offset(6, 1, 0), Blocks.TORCH.defaultBlockState());
        lost.put(CORNER.offset(7, 1, 0), Blocks.SPRUCE_PLANKS.defaultBlockState());
        world.put(CORNER.offset(7, 1, 0), Blocks.DIRT.defaultBlockState());
        var open = BreachPlug.openings(pos -> world.getOrDefault(pos, Blocks.AIR.defaultBlockState()), lost);
        assertTrue(open.containsAll(List.of(CORNER.offset(3, 1, 0), CORNER.offset(3, 2, 0))), open.toString());
        assertFalse(open.contains(CORNER.offset(3, 4, 0)), "too high to walk in");
        assertFalse(open.contains(CORNER.offset(6, 1, 0)), "a torch closes nothing");
        assertFalse(open.contains(CORNER.offset(7, 1, 0)), "closed already");
        assertEquals(CORNER.getY() + 1, open.getFirst().getY(), "the lowest first");
    }

    @Test void aCrewWithNothingToDoDoesNotStandThereForEver() {
        var c = new RepairCase("lodge@1", "Lodge.schem");
        c.movedAt = 1000;
        for (int now = 1000; now < 1000 + RepairCase.IDLE; now += 20) assertFalse(c.stale(now, true, false));
        assertTrue(c.stale(1000 + RepairCase.IDLE, true, false));
        // One who still does something may take longer, and one who is away for sand longer than that.
        assertFalse(c.stale(2000, false, false));
        assertFalse(c.stale(2000 + RepairCase.IDLE - 20, true, false));
        assertTrue(c.stale(1000 + RepairCase.PATIENCE, false, false));
        assertFalse(c.stale(1000 + RepairCase.PATIENCE, false, true));
        assertTrue(c.stale(1000 + RepairCase.ERRAND, false, true));
    }

    /** The world is saved after the repairs have closed. */
    @Test void oneBrokenRepairKeepsNothingElseFromBeingSaved() {
        var broken = new RepairCase("lodge@1", "Lodge.schem");
        var box = new RepairCase.Box(CORNER);
        box.owed.put("coal", 0);
        broken.boxes.put(CORNER, box);
        assertThrows(IllegalArgumentException.class, broken::save);
        var fine = new RepairCase("mill@2", "Mill.schem");
        assertEquals(List.of("mill@2"), SiteRepairs.book(List.of(broken, fine)).repairs().stream().map(RepairCase.Saved::id).toList());
        var after = new java.util.ArrayList<String>();
        SiteRepairs.quietly("a step", () -> { throw new IllegalStateException("no"); });
        SiteRepairs.quietly("the next", () -> after.add("done"));
        assertEquals(List.of("done"), after);
    }

    /** Both halves of a chest full of planks, and one resident with an empty pack who walks through the pile. */
    @Test void moreThanOneChestHoldsCanStillBeWritten() {
        var lying = new java.util.ArrayList<CraftPlan.Stack>();
        for (int i = 0; i < 54; i++) lying.add(new CraftPlan.Stack("oak_planks", 64));
        var box = new RepairCase.Box(CORNER);
        box.thrown = ChestLoss.thrown(lying, null, List.of());
        ChestLoss.taken(box.thrown, box.owed, Map.of("oak_planks", 54 * 64), Map.of("oak_planks", 18 * 64), Map.of(), Map.of("oak_planks", 36 * 64));
        assertEquals(Map.of("oak_planks", 36 * 64), box.owed);
        var c = new RepairCase("lodge@100", "Studio-Frostpine-Lodge.schem");
        c.boxes.put(CORNER, box);
        assertEquals(box.owed, new RepairCase(c.save()).boxes.get(CORNER).owed);
    }
}
