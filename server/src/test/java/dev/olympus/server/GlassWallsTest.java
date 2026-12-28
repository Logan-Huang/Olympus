package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GlassWallsTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    /** Four corner posts, walls of one kind between them, and a roof. */
    private static Map<BlockPos, String> house(String posts, String walls) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 4; y++) for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
            boolean ends = x == 0 || x == 4, sides = z == 0 || z == 4;
            if (y == 3) blocks.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (ends && sides) blocks.put(new BlockPos(x, y, z), posts);
            else if (ends || sides) blocks.put(new BlockPos(x, y, z), walls);
        }
        return blocks;
    }

    @Test void aRoofOnGlassAloneWaitsForIt() {
        assertEquals(25, GlassWalls.borne(plan(house("minecraft:glass", "minecraft:glass"))));
        assertEquals(0, GlassWalls.borne(plan(house("minecraft:oak_log", "minecraft:glass"))), "over the posts it goes on without the panes");
        assertEquals(0, GlassWalls.borne(plan(house("minecraft:oak_log", "minecraft:glass_pane[east=true,west=true]"))));
        assertEquals(0, GlassWalls.borne(plan(house("minecraft:oak_planks", "minecraft:oak_planks"))));
        assertTrue(GlassWalls.carry(plan(house("minecraft:glass", "minecraft:glass"))));
    }

    /** Blocks hanging in the air stand on nothing, and that is no reason to hurry with the glass. */
    @Test void whatHangsInTheAirDoesNotStandOnGlass() {
        var blocks = house("minecraft:oak_log", "minecraft:glass");
        blocks.put(new BlockPos(2, 5, 2), "minecraft:stone_bricks");
        assertEquals(0, GlassWalls.borne(plan(blocks)));
    }

    /** A bath with a hall of glass is the only one that waits for it. */
    @Test void mostHousesGoOnWithoutTheirPanes() throws IOException {
        var out = new java.util.TreeMap<String, Boolean>();
        for (var name : List.of("cottage", "teahouse", "lodge", "lighthouse", "villa", "baths")) try (var in = GlassWallsTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
            out.put(name, GlassWalls.carry(SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), List.of(), Map.of())));
        }
        assertEquals(Map.of("baths", true, "cottage", false, "lighthouse", false, "lodge", false, "teahouse", false, "villa", false), out);
    }

    private static SchematicPlan plan(Map<BlockPos, String> blocks) {
        var palette = new ArrayList<>(List.of("minecraft:air"));
        palette.addAll(new LinkedHashSet<>(blocks.values()));
        var cells = new short[5 * 6 * 5];
        blocks.forEach((at, id) -> cells[(at.getY() * 5 + at.getZ()) * 5 + at.getX()] = (short) palette.indexOf(id));
        return SchematicPlan.analyze("glass", new SchematicFile.Model("schem", 5, 6, 5, palette, cells, blocks.size(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1), List.of(), Map.of());
    }
}
