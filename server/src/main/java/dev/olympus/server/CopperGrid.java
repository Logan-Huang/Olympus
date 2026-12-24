package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Where copper blocks lie to weather. One that has another within four steps waits for it, so they lie five steps apart,
 * and each of them turns after about half an hour. Plain numbers and names, without any Minecraft class.
 */
final class CopperGrid {
    private CopperGrid() {}

    record Cell(int x, int z) {}

    static final int SPAN = 8;
    /** Room for this many at least, or the ground is not worth it. */
    static final int LEAST = 12;
    /** When to look at them first, and how often after that. */
    static final int FIRST = 24_000, AGAIN = 8000;
    /** Lane by lane and back and forth. */
    static final List<Cell> CELLS = cells();
    /** What may lie there. Chests would be taken for somebody's store, and rods call the lightning. */
    static final List<String> BASES = List.of("copper_block", "copper_bars", "copper_chain", "copper_lantern", "copper_door", "copper_trapdoor");
    /** An axe takes a block one step back in this list. */
    private static final List<String> AGES = List.of("", "exposed_", "weathered_", "oxidized_");

    private static List<Cell> cells() {
        var cells = new ArrayList<Cell>();
        for (int x = -SPAN; x <= SPAN; x++) for (int z = -SPAN; z <= SPAN; z++) if (Math.floorMod(x + 5 * z, 13) == 0) cells.add(new Cell(x, z));
        cells.sort(Comparator.comparingInt((Cell c) -> lane(c)).thenComparingInt(c -> (lane(c) & 1) == 0 ? c.z() : -c.z()));
        return List.copyOf(cells);
    }

    private static int lane(Cell cell) { return (cell.x() + SPAN) / 6; }

    /** The green ones, all of them. */
    static java.util.Set<String> aged() {
        var all = new java.util.HashSet<String>();
        for (var age : AGES.subList(1, AGES.size())) for (var base : BASES) all.add(age + (base.equals("copper_block") ? "copper" : base));
        return java.util.Collections.unmodifiableSet(all);
    }

    /** The bright block that this one was, or null for anything else. */
    static String base(String block) {
        int age = age(block);
        String rest = block.substring(AGES.get(age).length()), base = age > 0 && rest.equals("copper") ? "copper_block" : rest;
        return BASES.contains(base) ? base : null;
    }

    private static int age(String block) {
        for (int age = 1; age < AGES.size(); age++) if (block.startsWith(AGES.get(age))) return age;
        return 0;
    }

    /** Below zero for anything that does not weather there. */
    static int stage(String block) { return base(block) == null ? -1 : age(block); }

    /** What is worth picking up for an order: the same thing at that stage or a later one. */
    static boolean ripe(String block, String wanted) {
        return stage(wanted) > 0 && base(wanted).equals(base(block)) && stage(block) >= stage(wanted);
    }

    static int yards(int blocks) { return Math.clamp(Math.ceilDiv(blocks, CELLS.size()), 1, 3); }
}
