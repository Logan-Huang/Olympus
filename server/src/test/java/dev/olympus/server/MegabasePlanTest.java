package dev.olympus.server;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MegabasePlanTest {
    static final List<String> PALETTE = List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:dirt");

    static String row(String name, String kind, int phase, int x, int y, int z, int w, int h, int d, String more) {
        return "{\"name\":\"" + name + "\",\"kind\":\"" + kind + "\",\"phase\":" + phase + ",\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z
                + ",\"width\":" + w + ",\"height\":" + h + ",\"depth\":" + d + more + "}";
    }

    /** A drawing full of air with solid boxes of stone bricks: x, y, z, width, height, depth. */
    static SchematicFile.Model model(int w, int h, int l, String sections, int[]... boxes) {
        var cells = new short[w * h * l];
        int blocks = 0;
        for (var b : boxes) for (int y = b[1]; y < b[1] + b[4]; y++) for (int z = b[2]; z < b[2] + b[5]; z++)
            for (int x = b[0]; x < b[0] + b[3]; x++) { cells[(y * l + z) * w + x] = 1; blocks++; }
        return new SchematicFile.Model("schem", w, h, l, PALETTE, cells, blocks, 0, 0, 5136, 1, sections, 0);
    }

    private static MegabasePlan base() {
        return MegabasePlan.of(model(80, 20, 40, "[" + String.join(",",
                row("Rose garden", "garden", 7, 60, 0, 0, 10, 3, 10, ""),
                row("Keep", "keep", 3, 0, 0, 0, 16, 20, 16, ""),
                row("North tower", "tower", 3, 30, 0, 0, 8, 20, 8, ""),
                row("Sky bridge", "bridge", 4, 16, 6, 4, 14, 3, 3, ""),
                row("Store", "storage", 2, 0, 0, 20, 12, 8, 10, ""),
                row("Main road", "road", 2, 16, 0, 20, 30, 2, 3, "")) + "]",
                new int[]{60, 0, 0, 10, 1, 10}, new int[]{0, 0, 0, 16, 12, 16}, new int[]{30, 0, 0, 8, 15, 8}, new int[]{16, 6, 4, 14, 1, 3},
                new int[]{0, 0, 20, 12, 6, 10}, new int[]{16, 0, 20, 30, 1, 3}, new int[]{50, 0, 33, 5, 1, 5}));
    }

    private static List<String> order(MegabasePlan plan) {
        return plan.steps.stream().map(s -> (s.ground() ? "floor of " : "") + plan.sections.get(s.section()).name()).toList();
    }

    @Test void theStoreComesFirstThenFloorsThenBuildingsAndGardensLast() {
        assertEquals(List.of("floor of Store", "Store", "floor of Keep", "floor of North tower", "Main road", "Keep", "North tower",
                "Sky bridge", "Rose garden", "Grounds 1"), order(base()));
    }

    @Test void aBridgeWaitsForWhatItLeansOn() {
        var plan = base();
        assertEquals(Set.of(1, 2), plan.before(3));
        assertEquals(Set.of(), plan.before(1));
    }

    @Test void blocksOutsideEveryBoxBecomeGroundsAndTheirAirIsLeftAlone() {
        var plan = base();
        var ground = plan.sections.get(6);
        assertEquals("grounds", ground.kind());
        assertEquals(List.of(50, 0, 33, 5, 1, 5), List.of(ground.x(), ground.y(), ground.z(), ground.width(), ground.height(), ground.depth()));
        assertEquals(25, plan.blocks(6));
        for (short c : plan.cut(new MegabasePlan.Step(6, false, MegabasePlan.Phase.GROUNDS)).cells()) assertEquals(1, c);
    }

    @Test void theFirstVisitLaysTheFloorAndClearsTheAirAboveIt() {
        var plan = base();
        var floor = plan.cut(new MegabasePlan.Step(1, true, MegabasePlan.Phase.FOUNDATIONS));
        for (int i = 0; i < floor.cells().length; i++) assertEquals(i < 256 ? 1 : 0, floor.cells()[i], "cell " + i);
        var whole = plan.cut(new MegabasePlan.Step(1, false, MegabasePlan.Phase.SHELLS));
        assertEquals(16 * 16 * 12, java.util.stream.IntStream.range(0, whole.cells().length).filter(i -> whole.cells()[i] == 1).count());
    }

    @Test void everyBlockBelongsToExactlyOneSection() {
        // Two boxes overlap, a third block lies outside.
        var plan = MegabasePlan.of(model(20, 6, 10, "[" + row("Hall", "hall", 3, 0, 0, 0, 12, 6, 10, "") + ","
                + row("Gate", "gate", 3, 8, 0, 0, 8, 6, 10, "") + "]", new int[]{0, 0, 0, 16, 5, 10}, new int[]{19, 0, 9, 1, 1, 1}));
        var seen = new int[20 * 6 * 10];
        for (int i = 0; i < plan.sections.size(); i++) {
            var s = plan.sections.get(i);
            var cut = plan.cut(new MegabasePlan.Step(i, false, s.phase()));
            for (int y = 0; y < s.height(); y++) for (int z = 0; z < s.depth(); z++) for (int x = 0; x < s.width(); x++)
                if (cut.cells()[cut.index(x, y, z)] >= 0) seen[plan.model.index(s.x() + x, s.y() + y, s.z() + z)]++;
        }
        assertTrue(Arrays.stream(seen).allMatch(n -> n <= 1));
        for (int i = 0; i < seen.length; i++) if (plan.model.cells()[i] == 1) assertEquals(1, seen[i]);
        assertEquals(801, plan.blocks(0) + plan.blocks(1) + plan.blocks(2));
        assertEquals(400, plan.blocks(0));
    }

    @Test void anOrdinaryDrawingHasNoMasterPlan() { assertNull(MegabasePlan.of(model(4, 4, 4, null))); }

    @Test void refusesWhatIsNotAPlan() {
        for (var bad : List.of("", "{}", "[]", "[1]", "[{}]", "[" + row("A", "castle", 3, 0, 0, 0, 5, 5, 5, "") + "]",
                "[" + row("A", "hall", 8, 0, 0, 0, 5, 5, 5, "") + "]", "[" + row("A", "hall", 3, 8, 0, 0, 5, 5, 5, "") + "]",
                "[" + row("A", "hall", 3, -1, 0, 0, 5, 5, 5, "") + "]", "[" + row("A", "hall", 3, 0, 0, 0, 0, 5, 5, "") + "]",
                "[" + row("A", "hall", 3, 0, 0, 0, 5, 5, 5, ",\"command\":\"stop\"") + "]",
                "[" + row("A/../b", "hall", 3, 0, 0, 0, 5, 5, 5, "") + "]",
                "[" + row("A", "hall", 3, 0, 0, 0, 5, 5, 5, "") + "," + row("A", "hall", 3, 5, 0, 0, 5, 5, 5, "") + "]",
                "[" + row("A", "hall", 3, 0, 0, 0, 5, 5, 5, ",\"after\":[\"B\"]") + "]",
                "[" + row("A", "hall", 3, 0, 0, 0, 5, 5, 5, ",\"after\":[\"B\"]") + "," + row("B", "hall", 3, 5, 0, 0, 5, 5, 5, ",\"after\":[\"A\"]") + "]"))
            assertThrows(IllegalArgumentException.class, () -> MegabasePlan.parse(bad, 10, 10, 10), bad);
        assertThrows(IllegalArgumentException.class, () -> MegabasePlan.parse("[" + "[".repeat(5000), 10, 10, 10));
        var many = new StringBuilder("[");
        for (int i = 0; i < 65; i++) many.append(i == 0 ? "" : ",").append(row("S" + i, "road", 2, 0, 0, 0, 1, 1, 1, ""));
        assertThrows(IllegalArgumentException.class, () -> MegabasePlan.parse(many + "]", 10, 10, 10));
    }

    @Test void theSectionsTravelInTheFile() throws Exception {
        String plan = "[" + row("Hall", "hall", 3, 0, 0, 0, 2, 2, 2, "") + "]";
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.DataOutputStream(new java.util.zip.GZIPOutputStream(bytes))) {
            out.writeByte(10); out.writeUTF("");
            out.writeByte(10); out.writeUTF("Schematic");
            out.writeByte(3); out.writeUTF("Version"); out.writeInt(3);
            out.writeByte(3); out.writeUTF("DataVersion"); out.writeInt(5136);
            for (var side : List.of("Width", "Height", "Length")) { out.writeByte(2); out.writeUTF(side); out.writeShort(2); }
            out.writeByte(10); out.writeUTF("Metadata");
            out.writeByte(4); out.writeUTF("Date"); out.writeLong(1);
            out.writeByte(8); out.writeUTF("OlympusSections"); out.writeUTF(plan);
            out.writeByte(0);
            out.writeByte(10); out.writeUTF("Blocks");
            out.writeByte(10); out.writeUTF("Palette"); out.writeByte(3); out.writeUTF("minecraft:stone"); out.writeInt(0); out.writeByte(0);
            out.writeByte(7); out.writeUTF("Data"); out.writeInt(8); out.write(new byte[8]);
            out.writeByte(0); out.writeByte(0); out.writeByte(0);
        }
        var model = SchematicFile.read(new java.io.ByteArrayInputStream(bytes.toByteArray()), "schem");
        assertEquals(plan, model.sections());
        assertFalse(MegabasePlan.of(model).staged(0));
    }
}
