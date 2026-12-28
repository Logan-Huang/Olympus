package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Which blocks of a house could go in now, by kind, next to what the crew carries of them. At a lodge of the 25th the packs held
 * 290 planks for minutes, and nobody could say whether a place for them was free. Counters for the log, nothing here decides
 * anything. Pure.
 */
final class LayableLog {
    enum Cell {
        /** Nothing is in the way. */ FREE,
        /** Ground lies in it or over it. */ UNDER,
        /** Nothing beside it gives a click yet. */ BARE,
        /** Somebody is at it. */ BUSY,
        /** It was put off for a while. */ RESTS,
        /** What it stands on or needs is missing. */ WAITS
    }

    private static final class Kind {
        final int[] cells = new int[Cell.values().length];
        int here, away, lowest;
    }

    private final Map<String, Kind> kinds = new TreeMap<>();
    private final Map<String, List<BlockPos>> free = new HashMap<>();
    private final StringJoiner carriers = new StringJoiner(" | ");
    /** Earth in the packs of the crew, and how many have none, less than eight blocks, or eight and more of it. */
    private int earth, bare, few, enough;

    /** @param lowest in the bottom layer of the house, which carries the rest */
    void cell(String item, Cell cell, boolean lowest) {
        var kind = kinds.computeIfAbsent(item, key -> new Kind());
        kind.cells[cell.ordinal()]++;
        if (lowest) kind.lowest++;
    }

    /** What one builder carries. Only kinds that the house still wants count, so the cells come first. */
    void pack(Map<String, Integer> held, boolean here) {
        int dirt = held.getOrDefault("dirt", 0);
        earth += dirt;
        if (dirt == 0) bare++;
        else if (dirt < 8) few++;
        else enough++;
        held.forEach((item, count) -> {
            var kind = kinds.get(item);
            if (kind == null) return;
            if (here) kind.here += count;
            else kind.away += count;
        });
    }

    /** Where a cell lies that is {@link Cell#FREE}. */
    void free(String item, BlockPos at) { free.computeIfAbsent(item, key -> new ArrayList<>()).add(at); }

    /** Somebody at the site and what keeps them. Counts when a block in the pack fits a free cell, with the nearest of those cells. */
    void carrier(String who, Map<String, Integer> held, BlockPos feet, String doing) {
        String kind = null;
        double nearest = Double.MAX_VALUE;
        for (var item : held.keySet()) for (var at : free.getOrDefault(item, List.of())) {
            double far = Math.sqrt(at.distSqr(feet));
            if (far >= nearest) continue;
            nearest = far;
            kind = item;
        }
        if (kind != null) carriers.add(who + " " + kind + "=" + held.get(kind) + " far=" + Math.round(nearest) + " " + doing);
    }

    /** One for each {@link #carrier}, or nothing. */
    String carriers() { return carriers.toString(); }

    /** Free cells that the packs on the site have a block for. */
    int fits() { return kinds.values().stream().mapToInt(kind -> Math.min(kind.cells[Cell.FREE.ordinal()], kind.here)).sum(); }

    /** Each kind as free/under/bare/busy/rests/waits, and what is in the packs on the site and away from it. Then what is still open of
     * the bottom layer, and the earth of the crew with how many have none/a little/eight blocks and more. */
    String line() {
        return "fits=" + fits() + " kinds=" + kinds.entrySet().stream().map(e -> e.getKey() + ":"
                + Arrays.stream(e.getValue().cells).mapToObj(Integer::toString).collect(Collectors.joining("/"))
                + "=" + e.getValue().here + "+" + e.getValue().away).collect(Collectors.joining(",", "[", "]"))
                + " low=" + kinds.entrySet().stream().filter(e -> e.getValue().lowest > 0).map(e -> e.getKey() + ":" + e.getValue().lowest)
                .collect(Collectors.joining(",", "[", "]")) + " earth=" + earth + ":" + bare + "/" + few + "/" + enough;
    }
}
