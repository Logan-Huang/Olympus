package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * An upright log that is left until the whole house stands round it. It only turns out upright from the top of what is below or the underside of what is
 * above, so the question is whether somebody gets to see one of the two. "mossmere" is the lodge of the building tests.
 */
class PostClickTest {
    private static final List<String> EXAMPLES = List.of("mossmere", "cottage", "teahouse", "lodge", "keep", "lighthouse", "villa", "baths", "aurelia");

    /** Where the click was made from: a pillar on the ground outside the walls, one on a floor or roof, or a floor or roof itself. */
    enum From { YARD, FLOOR, STANDING }
    private record Click(From from, BlockPos feet, Direction side) {}

    @BeforeAll static void registries() { ClickBench.start(); }

    /**
     * Every corner post of the nine designs goes in last of all, and from a pillar in the yard. It fails too when hardly any was looked at. Of the posts
     * inside a wall or a room some have no click left: those have to go in before what stands beside them.
     */
    @Test void aCornerPostStillGoesInFromTheYardWhenAllElseStands() throws IOException {
        var none = new ArrayList<String>();
        var counted = new TreeMap<String, Integer>();
        for (var name : EXAMPLES) {
            var plan = plan(name);
            var bench = new ClickBench();
            for (var t : plan.targets) if (t.mode() == SchematicPlan.Mode.PLACE) bench.set(at(t.x(), t.y(), t.z()), plan.state(t));
            for (var foot : plan.targets) {
                var want = plan.state(foot);
                if (!upright(want) || bench.get(at(foot.x(), foot.y() - 1, foot.z())) == want) continue;
                int high = 0;
                while (bench.get(at(foot.x(), foot.y() + high, foot.z())) == want) high++;
                for (int y = 0; y < high; y++) bench.set(at(foot.x(), foot.y() + y, foot.z()), Blocks.AIR.defaultBlockState());
                for (int y = 0; y < high; y++) {
                    var cell = at(foot.x(), foot.y() + y, foot.z());
                    // The lowest log lies on the earth. One without anything over or under it needs a support first.
                    if (cell.getY() > 64 && !(bench.get(cell.below()).isAir() && bench.get(cell.above()).isAir())) {
                        var click = click(bench, cell, want);
                        boolean corner = corner(bench, cell);
                        counted.merge((corner ? "corner " : "inner ") + (click == null ? "none" : click.from), 1, Integer::sum);
                        if (corner && (click == null || click.from != From.YARD)) none.add(name + " " + foot.x() + "," + (foot.y() + y) + "," + foot.z() + " " + click);
                    }
                    bench.set(cell, want);
                }
            }
        }
        assertEquals(List.of(), none, counted.toString());
        assertTrue(counted.getOrDefault("corner YARD", 0) > 100, counted.toString());
    }

    /** Open to the yard on two sides that meet. */
    private static boolean corner(ClickBench bench, BlockPos cell) {
        for (var d : Direction.Plane.HORIZONTAL) if (from(bench, cell.relative(d)) == From.YARD && from(bench, cell.relative(d.getClockWise())) == From.YARD
                && bench.get(cell.relative(d)).isAir() && bench.get(cell.relative(d.getClockWise())).isAir()) return true;
        return false;
    }

    private static boolean upright(BlockState state) {
        return state.hasProperty(BlockStateProperties.AXIS) && state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y;
    }

    /** The first click that serves, the yard before a pillar indoors. */
    private static Click click(ClickBench bench, BlockPos cell, BlockState want) {
        var best = new Click[1];
        boolean yard = Direction.Plane.HORIZONTAL.stream().anyMatch(d -> from(bench, cell.relative(d)) == From.YARD);
        var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(BuiltInRegistries.BLOCK.getKey(want.getBlock())));
        bench.shots(stack, cell, want, 4, shot -> {
            if (shot.state() != want) return false;
            var from = from(bench, shot.feet());
            if (from != null && (best[0] == null || from.ordinal() < best[0].from.ordinal())) best[0] = new Click(from, shot.feet().subtract(cell), shot.side());
            return best[0] != null && (!yard || best[0].from == From.YARD);
        });
        return best[0];
    }

    private static From from(ClickBench bench, BlockPos feet) {
        if (!bench.get(feet.below()).isAir()) return feet.getY() > 64 ? From.STANDING : From.YARD;
        for (var at = feet.below(); at.getY() >= 64; at = at.below()) if (!bench.get(at).isAir()) return From.FLOOR;
        return From.YARD;
    }

    private static BlockPos at(int x, int y, int z) { return new BlockPos(x, 64 + y, z); }

    private static SchematicPlan plan(String name) throws IOException {
        try (var in = PostClickTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
            return SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), List.of(), Map.of());
        }
    }
}
