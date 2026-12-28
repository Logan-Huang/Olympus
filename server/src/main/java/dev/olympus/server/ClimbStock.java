package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What there is to climb on before anybody digs for it. At eight lodges of the 25th a trip for earth took 1,300 ticks on average and
 * brought four blocks. Meanwhile others stood at the site with earth and without work, or the wall had hundreds of boards too many. Pure.
 */
final class ClimbStock {
    private ClimbStock() {}

    /** Boards that stay in the pack for the wall while it still takes some. */
    static final int BOARDS = 16;

    /** How much of its earth somebody gives away. Whoever has no work does not climb either. */
    static int spare(int held, boolean free) { return free ? held : Math.max(0, held - CrewStock.COLUMN); }

    /** Blocks still short for a climb of this height, one at the least. @param held earth and rock in the pack that the plan does not take */
    static int lacks(int height, int held) { return Math.max(1, height - held); }

    /** Blocks that come out of the ground beside somebody sooner than a mate brings them. For more than that a mate with a load is worth the wait. */
    static final int SCOOP = 2, LAST = 3;

    /**
     * Whether somebody digs the rest of a climb out of the ground beside the feet and asks nobody. In seven lodges of the 26th there were 47 waits for a
     * mate with something to climb on, 142 ticks each, and 21 of them were by somebody beside the house.
     * @param standing on the ground and on no pillar, @param outside blocks between the feet and the house, 0 in it, on it and up on its walls
     * @param last for one of the last cells, where nobody has much time to bring anything
     */
    static boolean scoops(int lacks, boolean standing, int outside, boolean last) { return standing && outside > 0 && lacks <= (last ? LAST : SCOOP); }

    /**
     * Whether somebody up on the house goes down to the yard for the rest of such a climb and waits for no mate. The climb begins down there anyway. At
     * r7-n53a the only one with the last log waited up there for three blocks, went down at the wrong end of the house to be given them and got none.
     * @param up blocks between the ground and the feet
     */
    static boolean goesDown(int lacks, boolean standing, int outside, int up) { return standing && outside == 0 && up > 3 && lacks <= LAST; }

    /** Boards of one kind that a pillar for a planned place may take out of a pack, @param left still to be laid of them */
    static int boards(int held, int left) { return left > 0 ? Math.max(0, held - BOARDS) : held; }

    /**
     * How many logs of one kind may go under the saw for a climb. Among the last cells the wall comes first, whatever somebody is out for. At the lab
     * there were three logs for the last three cells, one became four boards to climb on, nobody found another one, and the house was never finished.
     * @param here in the packs at the site, @param left still to be laid of them
     */
    static int logs(int here, int left, boolean late) { return late ? Math.max(0, here - left) : Integer.MAX_VALUE; }

    /** The kinds of boards in this pack that a climb may use, with their numbers. */
    static Map<String, Integer> boards(Map<String, Integer> held, Map<String, Integer> left) {
        var found = new java.util.TreeMap<String, Integer>();
        held.forEach((item, count) -> {
            int spare = item.endsWith("_planks") ? boards(count, left.getOrDefault(item, 0)) : 0;
            if (spare > 0) found.put(item, spare);
        });
        return found;
    }

    /**
     * The steps for a climb out of one pack, from the foot up: the earth, and boards for the rest. {@link #BOARDS} of each kind stay for the wall. The house may
     * lack as much wood as it likes, for boards under somebody's feet count as here ({@link #standing}) and nobody fetches others instead. While that forbade
     * it, somebody at a lodge of the 26th with 84 boards waited 242 ticks for one block of earth, and then left the site with 48 cells free for them.
     * @param ground earth and rock that this pack has to spare, @param left still to be laid of each kind. Null when there is too little
     */
    static List<String> steps(Map<String, Integer> ground, Map<String, Integer> held, Map<String, Integer> left, int height) {
        var climb = ClimbSteps.of(ground, boards(held, left), Map.of(), height, log -> 0, taken -> true);
        return climb == null ? null : climb.steps();
    }

    /**
     * Wood of the house in the steps of the crew. It comes back with the pillar, so it is not gone. The boards for the last courses of a
     * lodge were counted to the piece, a few of them stood under feet, and somebody sawed 32 new ones out of the logs for the beams.
     * @param steps cells that the crew filled with something the house is made of
     */
    static Map<String, Integer> standing(Iterable<BlockPos> cells, Predicate<BlockPos> steps, Function<BlockPos, String> block) {
        var found = new java.util.TreeMap<String, Integer>();
        for (var cell : cells) if (steps.test(cell)) found.merge(block.apply(cell), 1, Integer::sum);
        found.remove("air");
        return found;
    }
}
