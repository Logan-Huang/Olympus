package dev.olympus.server;

import static net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT;
import static net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.function.IntFunction;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DoorSwingTest {
    @BeforeAll static void registry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static BlockState state(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException error) {
            throw new AssertionError(text, error);
        }
    }

    private static final String DOOR = "minecraft:spruce_door[facing=%s,half=%s,hinge=%s,open=false,powered=false]";

    /** A wall three wide and two high with the door in the middle, seen from the south or from the west. */
    private static SchematicFile.Model wall(String facing, String hinge, String first, String last) {
        boolean along = facing.equals("north") || facing.equals("south");
        var palette = List.of("minecraft:air", DOOR.formatted(facing, "lower", hinge), DOOR.formatted(facing, "upper", hinge), first, last, first.replace("lower", "upper"), last.replace("lower", "upper"));
        return new SchematicFile.Model("schem", along ? 3 : 1, 2, along ? 1 : 3, palette, new short[]{3, 1, 4, 5, 2, 6}, 6, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
    }

    private static String hinge(SchematicFile.Model model) {
        var fitted = DoorSwing.fit(model, i -> state(model.palette().get(i)));
        String lower = fitted.palette().get(fitted.cells()[1]), upper = fitted.palette().get(fitted.cells()[4]);
        assertEquals(lower.replace("lower", "upper"), upper);
        assertTrue(lower.contains("facing=") && lower.contains("open=false"));
        return lower.replaceAll(".*hinge=(\\w+).*", "$1");
    }

    /** All sixteen halves of a door in a finished wall stay as they are drawn. */
    @Test void aDoorBetweenTwoWallsHangsAsDrawn() {
        for (var facing : List.of("north", "south", "west", "east")) for (var hinge : List.of("left", "right")) {
            var model = wall(facing, hinge, "minecraft:stone", "minecraft:spruce_planks");
            assertSame(model, DoorSwing.fit(model, i -> state(model.palette().get(i))));
            assertEquals(hinge, hinge(model));
        }
    }

    /** The first cell of the wall is the one to the west or to the north. */
    @Test void besideAWindowOrAGapItHangsOnTheWall() {
        for (var open : List.of("minecraft:glass_pane", "minecraft:air", "minecraft:spruce_fence")) for (var drawn : List.of("left", "right")) {
            assertEquals("right", hinge(wall("south", drawn, "minecraft:stone", open)), open);
            assertEquals("left", hinge(wall("south", drawn, open, "minecraft:stone")), open);
            assertEquals("left", hinge(wall("north", drawn, "minecraft:stone", open)), open);
            assertEquals("right", hinge(wall("west", drawn, "minecraft:stone", open)), open);
            assertEquals("left", hinge(wall("east", drawn, "minecraft:stone", open)), open);
        }
    }

    @Test void theLeavesOfADoubleDoorOpenAwayFromEachOther() {
        var leaf = DOOR.formatted("south", "lower", "left");
        assertEquals("right", hinge(wall("south", "left", "minecraft:stone", leaf)));
        assertEquals("left", hinge(wall("south", "right", leaf, "minecraft:stone")));
    }

    @Test void theSidesOfTheGame() {
        assertNull(DoorSwing.forced(0, false, 0, false));
        assertNull(DoorSwing.forced(2, false, 2, false));
        assertNull(DoorSwing.forced(1, false, 1, false));
        assertEquals(LEFT, DoorSwing.forced(2, false, 1, false));
        // A window at eye height over a low wall, as in the lodge of the blast scenes.
        assertEquals(RIGHT, DoorSwing.forced(1, false, 2, false));
        assertEquals(RIGHT, DoorSwing.forced(0, false, 1, false));
        assertEquals(RIGHT, DoorSwing.forced(0, true, 0, false));
        assertEquals(LEFT, DoorSwing.forced(0, false, 0, true));
        assertNull(DoorSwing.forced(0, true, 0, true));
    }

    /** Beside the edge of the plan stands ground that the plan does not know. */
    @Test void atTheEdgeOfThePlanNothingIsChanged() {
        var model = new SchematicFile.Model("schem", 2, 2, 1, List.of(DOOR.formatted("south", "lower", "left"), DOOR.formatted("south", "upper", "left"), "minecraft:stone"),
                new short[]{2, 0, 2, 1}, 4, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        IntFunction<BlockState> states = i -> state(model.palette().get(i));
        assertSame(model, DoorSwing.fit(model, states));
    }

    /** What the drawing leaves open can be the wall of the next section. */
    @Test void besideAnOpenCellNothingIsChanged() {
        for (int open : new int[]{0, 2, 3, 5}) for (var drawn : List.of("left", "right")) {
            var model = wall("south", drawn, "minecraft:stone", "minecraft:stone");
            model.cells()[open] = -1;
            assertSame(model, DoorSwing.fit(model, i -> state(model.palette().get(i))));
        }
    }

    /** A megabase stays one when a door in it is turned. */
    @Test void theMasterPlanStaysWithTheDrawing() {
        var model = wall("south", "left", "minecraft:stone", "minecraft:glass_pane").withSections("plan", 3);
        var fitted = DoorSwing.fit(model, i -> state(model.palette().get(i)));
        assertNotSame(model, fitted);
        assertEquals("plan", fitted.sections());
        assertEquals(3, fitted.ground());
    }

    @Test void theTextOfTheFileIsKept() {
        assertEquals("minecraft:oak_door[hinge=left]", DoorSwing.hung("minecraft:oak_door", LEFT));
        assertEquals("minecraft:oak_door[facing=west,hinge=right]", DoorSwing.hung("minecraft:oak_door[facing=west]", RIGHT));
        assertEquals("oak_door[hinge=right,half=upper]", DoorSwing.hung("oak_door[hinge=left,half=upper]", RIGHT));
    }
}
