package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

/**
 * Trees that somebody stood in front of and could not cut, and reported places that somebody could not get to. One lodge crew walked
 * to the same trunk eighteen times, ten residents one after the other, because each had to find out alone. A note fades, since the
 * land changes, and goes at the first cut. Only what a member has told: no block is read here. Pure, unit tested.
 */
final class GivenUpTrees {
    /** Notes kept, and ticks for which one counts after the last try. */
    static final int MAX = 64, LASTING = 2400;
    /** So many residents have to fail before the others believe it. */
    static final int BELIEVED = 2;
    /** A bank shows another log of the same trunk from below than from above. */
    private static final int SAME = 2;

    private record Note(Set<UUID> who, int until) {}
    private final LinkedHashMap<BlockPos, Note> notes = new LinkedHashMap<>();
    private final int lasting;

    GivenUpTrees() { this(LASTING); }

    /** @param lasting ticks for which a note counts */
    GivenUpTrees(int lasting) { this.lasting = lasting; }

    /** This resident went away from here without a cut, or never got here. */
    void add(BlockPos at, int now, UUID who) {
        var all = who(at, now, SAME);
        all.add(who);
        cut(at);
        notes.putLast(at.immutable(), new Note(all, now + lasting));
        if (notes.size() > MAX) notes.pollFirstEntry();
    }

    /** Somebody has cut it, or got there, after all. */
    void cut(BlockPos at) { cut(at, SAME); }

    /** The same for all notes that {@link #closed(BlockPos, int, UUID, int)} would find from here, whoever wrote them. */
    void cut(BlockPos at, int within) { notes.keySet().removeIf(noted -> near(noted, at, within)); }

    /** How many residents gave it up lately. One who fails twice counts once. */
    int times(BlockPos at, int now) { return who(at, now, SAME).size(); }

    /** Nothing to walk to for this resident: it has just failed here itself, or two others have. */
    boolean closed(BlockPos at, int now, UUID resident) { return closed(at, now, resident, SAME); }

    /**
     * The same for everything within so many blocks in x and z: a whole wood on a rock that nobody can climb. Only for places nobody
     * could get to. One bad tree says nothing about the wood it stands in, so those notes belong in a book of their own.
     */
    boolean closed(BlockPos at, int now, UUID resident, int within) {
        var all = who(at, now, within);
        return all.size() >= BELIEVED || all.contains(resident);
    }

    /** Whether anybody at all gave something up within so many blocks. For a look round, which says the same whoever took it. */
    boolean noted(BlockPos at, int now, int within) { return !who(at, now, within).isEmpty(); }

    /** At most {@link #MAX} notes are looked at. */
    private Set<UUID> who(BlockPos at, int now, int within) {
        var all = new HashSet<UUID>();
        for (var note : notes.entrySet()) if (note.getValue().until() > now && near(note.getKey(), at, within)) all.addAll(note.getValue().who());
        return all;
    }

    private static boolean near(BlockPos a, BlockPos b, int within) {
        return Math.abs(a.getX() - b.getX()) <= within && Math.abs(a.getZ() - b.getZ()) <= within;
    }
}
