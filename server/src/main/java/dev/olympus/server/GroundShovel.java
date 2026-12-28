package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;

/**
 * A shovel for the ground of a plot, made of what is in the pack at the nearest bench or at one's own. At a lodge of the 25th 11 of 927
 * cells were cut with one, and 446 of them were sand and earth, which take a hand twice as long. The questions are pure and unit tested.
 */
final class GroundShovel implements Skill {
    /** Ticks a stroke by hand takes longer than one with a wooden or a stone shovel, in sand, earth and grass. */
    static final int WOOD = 8, STONE = 12;
    /** Ticks for the crafts, for setting up and packing a table of one's own, for each block of the way there and back, for a board
     * with its share of the way to the tree, and for boards from a mate, both together. */
    private static final int CRAFTS = 60, TABLE = 50, STEP = 10, BOARD = 10, GIFT = 200;
    /** Boards in a table. Crafts to a shovel from logs, at most: boards, sticks, a table, the shovel, and one again. */
    private static final int BENCH = 4, STEPS = 5;

    record Step(String recipe, int times) {}

    private final Tasks tasks;
    private Skill child;
    private int steps, ticks;
    private String detail = "making a shovel for the ground";

    GroundShovel(Tasks tasks) { this.tasks = tasks; }

    /**
     * Whether it pays: the time saved on one's share of the ground against the time at the bench. With a bench beside it from 12 cells
     * a head on, with a table to make from 23 on, and from 37 on when a mate has to come with the boards.
     * @param cells sand and earth that are still to go
     * @param diggers builders who clear it together
     * @param way blocks to a bench in sight, or -1 for one's own table
     */
    static boolean pays(int cells, int diggers, double way, Map<String, Integer> held, boolean gift) {
        return (double) cells / Math.max(1, diggers) * (stone(held) ? STONE : WOOD)
                > CRAFTS + (way < 0 ? TABLE : way * STEP) + whole(held, way >= 0) * BOARD + (gift ? GIFT : 0);
    }

    /** Sand counts like earth. Snow goes fast enough by hand. */
    static boolean soft(BlockState state) { return state.is(BlockTags.MINEABLE_WITH_SHOVEL) && !state.is(Blocks.SNOW); }

    static boolean stone(Map<String, Integer> held) { return held.getOrDefault("cobblestone", 0) > 0; }

    /**
     * Sand and earth that are still to go. Under the top of a hill lie three more of the same as a rule, and rock below that.
     * @param open sand and earth in sight, @param buried ground of any kind under what is in sight
     */
    static int cells(int open, int buried) { return open + Math.min(buried, 3 * open); }

    /** Boards that go into it, whether the pack has them or not. @param bench whether a crafting table stands in sight */
    private static int whole(Map<String, Integer> held, boolean bench) {
        return (stone(held) ? 0 : 1) + (held.getOrDefault("stick", 0) >= 2 ? 0 : 2) + (bench || held.containsKey("crafting_table") ? 0 : BENCH);
    }

    /** Boards that this pack lacks for one, with its logs counted as boards. */
    static int boards(Map<String, Integer> held, boolean bench) {
        return Math.max(0, whole(held, bench) - held.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum());
    }

    /**
     * The next craft from logs or boards to a shovel, or null when the pack does not pay for all of it.
     * @param bench whether a crafting table stands in sight
     */
    static Step next(Map<String, Integer> held, boolean bench) {
        if (boards(held, bench) > 0) return null;
        int sawn = held.entrySet().stream().filter(e -> e.getKey().endsWith("_planks")).mapToInt(Map.Entry::getValue).sum(), due = whole(held, bench);
        if (sawn < due) return new Step("planks", Math.ceilDiv(due - sawn, 4));
        boolean sticks = held.getOrDefault("stick", 0) >= 2, table = bench || held.containsKey("crafting_table");
        return new Step(!sticks ? "sticks" : !table ? "crafting_table" : stone(held) ? "stone_shovel" : "wooden_shovel", 1);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        if (child == null) {
            if (FieldTools.best(p, "shovel") >= 0) return end(p, Outcome.SUCCESS);
            var step = steps++ >= STEPS ? null : next(SchematicSupply.held(p), Workshop.visible(p, Blocks.CRAFTING_TABLE) != null);
            if (step == null) return end(p, Outcome.FAILED);
            child = Workshop.craft(tasks, p, p.getDirection(), step.recipe(), step.times());
        }
        var result = child.tick(p);
        if (result == Outcome.RUNNING) return result;
        detail = "making a shovel for the ground, " + child.detail();
        child.stop(p);
        child = null;
        return result == Outcome.FAILED ? end(p, result) : Outcome.RUNNING;
    }

    private Outcome end(EntityPlayerMPFake p, Outcome result) {
        Olympus.LOG.info("event=ground_shovel agent={} result={} ticks={} steps={} detail=\"{}\"", p.getScoreboardName(), result, ticks, steps, detail);
        return result;
    }

    @Override public String skillName() { return "craft"; }
    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { if (child != null) child.stop(p); }
}
