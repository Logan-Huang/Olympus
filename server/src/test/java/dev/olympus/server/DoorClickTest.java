package dev.olympus.server;

import static net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT;
import static net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * What vanilla does with a door in a wall, for the points on the floor that the builder aims at. It turns with the player
 * and hangs on the wall beside it. Between equal sides the half of the floor that was clicked decides, so every door of a
 * closed wall has a click. The upper half always follows the lower one.
 */
final class DoorClickTest {
    private static final String WALL = "stone", LEAF = "spruce_door[facing=%s,half=%s,hinge=%s,open=false,powered=false]";

    @BeforeAll static void registry() { ClickBench.start(); }

    private static BlockState door(Direction facing, DoorHingeSide hinge) {
        return ClickBench.state(LEAF.formatted(facing.getName(), "lower", hinge.getSerializedName()));
    }

    /** The hinges to be had from behind the door, where the player looks the way it faces, with these blocks on both sides of it. */
    private static Set<DoorHingeSide> hinges(Direction facing, String left, String right) {
        var bench = new ClickBench();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) bench.set(ClickBench.CELL.offset(x, -1, z), ClickBench.state(WALL));
        for (int up = 0; up < 2; up++) {
            String half = up == 0 ? "lower" : "upper";
            bench.set(ClickBench.CELL.relative(facing.getCounterClockWise()).above(up), ClickBench.state(left.replace("lower", half)));
            bench.set(ClickBench.CELL.relative(facing.getClockWise()).above(up), ClickBench.state(right.replace("lower", half)));
        }
        var out = EnumSet.noneOf(DoorHingeSide.class);
        bench.shots(new ItemStack(Items.SPRUCE_DOOR), ClickBench.CELL, shot -> {
            int ahead = shot.feet().subtract(ClickBench.CELL).get(facing.getAxis()) * facing.getAxisDirection().getStep();
            for (var hinge : DoorHingeSide.values()) if (ahead < 0 && shot.state() == door(facing, hinge)) out.add(hinge);
            return out.size() == 2;
        });
        return out;
    }

    @Test void inAClosedWallEveryDoorHasAClick() {
        for (var facing : Direction.Plane.HORIZONTAL) assertEquals(EnumSet.of(LEFT, RIGHT), hinges(facing, WALL, "spruce_planks"), facing.getName());
    }

    @Test void withAnOpenSideOnlyTheWallCarriesTheHinge() {
        for (var facing : Direction.Plane.HORIZONTAL) for (var open : Set.of("air", "glass_pane")) {
            assertEquals(EnumSet.of(LEFT), hinges(facing, WALL, open), facing + " " + open);
            assertEquals(EnumSet.of(RIGHT), hinges(facing, open, WALL), facing + " " + open);
        }
    }

    @Test void theSecondLeafOpensAwayFromTheFirst() {
        for (var facing : Direction.Plane.HORIZONTAL) {
            assertEquals(EnumSet.of(RIGHT), hinges(facing, LEAF.formatted(facing.getName(), "lower", "left"), WALL), facing.getName());
            assertEquals(EnumSet.of(LEFT), hinges(facing, WALL, LEAF.formatted(facing.getName(), "lower", "right")), facing.getName());
        }
    }

    /** What a drawing asks for once DoorSwing has read it has a click, and where the player may choose the drawing stands. */
    @Test void everyDoorOfAPlanCanBePlaced() {
        for (var facing : List.of(Direction.SOUTH, Direction.WEST)) {
            var beside = List.of(WALL, "air", "glass_pane", LEAF.formatted(facing.getName(), "lower", "left"), LEAF.formatted(facing.getName(), "lower", "right"));
            for (var left : beside) for (var right : beside) {
                var possible = hinges(facing, left, right);
                assertFalse(possible.isEmpty(), left + " | " + right);
                for (var drawn : DoorHingeSide.values()) {
                    var planned = planned(facing, left, right, drawn);
                    assertTrue(possible.contains(planned), facing + " " + left + " | " + right + " drawn " + drawn + " planned " + planned);
                    if (possible.size() == 2) assertEquals(drawn, planned, left + " | " + right);
                }
            }
        }
    }

    /** The hinge of the door in the middle of a wall three wide after DoorSwing has read the plan. */
    private static DoorHingeSide planned(Direction facing, String left, String right, DoorHingeSide drawn) {
        // Cells run to the east and to the south. The left of who looks south is in the east, of who looks west in the south.
        String door = LEAF.formatted(facing.getName(), "lower", drawn.getSerializedName());
        var row = List.of(right, door, left);
        var texts = new ArrayList<String>();
        for (var half : List.of("lower", "upper")) for (var block : row) texts.add("minecraft:" + block.replace("lower", half));
        boolean along = facing.getAxis() == Direction.Axis.Z;
        var model = new SchematicFile.Model("schem", along ? 3 : 1, 2, along ? 1 : 3, texts, new short[]{0, 1, 2, 3, 4, 5}, 6, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        var fitted = DoorSwing.fit(model, i -> ClickBench.state(texts.get(i).substring("minecraft:".length())));
        return fitted.palette().get(fitted.cells()[1]).contains("hinge=left") ? LEFT : RIGHT;
    }
}
