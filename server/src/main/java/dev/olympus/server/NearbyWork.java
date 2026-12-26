package dev.olympus.server;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Which open block of a site a builder should lay next, when none can be clicked from where they stand (see
 * {@code SchematicBuild.direct}). What the pack pays for first, from the lowest band up: whoever carries planks lays planks
 * and leaves the missing bricks below to a load. Without anything ready the lowest band, then what costs least.
 * Pure: the site hands in what it knows and says what is on offer at all.
 */
final class NearbyWork {
    private NearbyWork() {}

    /** After this many misses a block counts one band higher, so that one bad cell never holds up the house. */
    static final int PATIENCE = 3;

    /**
     * Whether a click on the block on this side of the cell can give the wanted state. A log lies the way it is clicked, so
     * the post under a beam is no use to it. The upper half of a slab or stair never comes from the top of the block below,
     * the lower half never from the underside of the block above.
     */
    static boolean serves(BlockState want, Direction side) {
        return ClickSpots.sides(want).contains(side);
    }

    /**
     * Ticks a cell without a reachable click rests, whoever carries its material: 300 at first, doubled with every further
     * miss, 2,400 at most. A change beside it ends the pause, see {@code SchematicBuild.stir}.
     */
    static int pause(int misses) { return 300 << Math.clamp(misses - 1, 0, 3); }

    /**
     * Whether so many of the crew are at work in one band that the next builder should look at the others first. Two of three
     * at most: a band where nothing goes on must never hold everybody.
     */
    static boolean crowded(int there, int crew) { return there * 3 >= crew * 2; }

    /**
     * Whether a builder leaves a block to a free teammate who has it in the pack: always without one of its own, otherwise
     * only if the other stands more than three blocks closer to it by height, on the roof for example. Whoever has missed
     * the block twice since anything changed there does not count any more.
     */
    static boolean leaves(boolean paid, int blockY, int feet, int others, int misses) {
        return misses < 2 && (!paid || Math.abs(others - blockY) + 3 < Math.abs(feet - blockY));
    }

    /** Far behind every band of any house. */
    private static final int LATER = 1_000;

    /** Behind everything else that has to be fetched: flowers and lamps, when nothing of the house itself is left to go for. */
    static final int LAST = 4_000;

    /** Ticks somebody may stand where a block belongs before the site asks a resident from outside the crew to go. */
    static final int ROOM = 200;

    /** Ticks an occupied cell rests, for everybody: the body is in the way of each of them. Short while it may just be passing. */
    static int room(int waited) { return waited <= ROOM ? 60 : ROOM; }

    /** @param ready the block can be laid out of this builder's pack now; everything else comes after all of that */
    static int band(int y, int tries, boolean ready) { return y / SchematicOrder.BAND + tries / PATIENCE + (ready ? 0 : LATER); }

    /** Misses already move a carried block back among its peers. They must not turn it into a supply trip. */
    static int priority(boolean stocked, boolean craft, boolean equipped, boolean accessible) {
        if (stocked) return 3;
        if (!accessible) return 0;
        return craft ? 2 : equipped ? 1 : 0;
    }

    /** Only plain, recoverable floor material. No containers, machines, gravity blocks or attachments. */
    static boolean floorTile(String item) {
        return item.equals("cobblestone") || item.equals("andesite") || item.equals("mossy_cobblestone")
                || item.endsWith("_planks");
    }

    /** @param supply how ready the material is, more is better; {@code cost} compares only within one band and supply */
    static boolean better(int band, int supply, double cost, int bestBand, int bestSupply, double bestCost) {
        if (band != bestBand) return band < bestBand;
        return supply != bestSupply ? supply > bestSupply : cost < bestCost;
    }
}
