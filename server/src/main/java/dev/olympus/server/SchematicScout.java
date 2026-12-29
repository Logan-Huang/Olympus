package dev.olympus.server;

import java.util.List;
import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import dev.olympus.server.SchematicRoute.Step;

/**
 * The way back into a room nobody has seen since a restart, for example through a door on the far side of the house.
 * Where the crew has not looked yet, its own drawing says what should be there, and open ground is taken to be level.
 * That only picks a direction: {@link #sure} cuts the way off where it leaves what the crew has seen. Pure.
 */
final class SchematicScout implements Ground {
    interface Drawing {
        /** Somebody of this crew has seen the cell. */
        boolean seen(Cell cell);
        /** The finished house has something solid there. A door is none. */
        boolean solid(Cell cell);
        /** The lower half of a door of the house. The plan names no upper one. The crew remembers it from its receipt, and can open it. */
        boolean door(Cell cell);
        /** A gate of the house, one block high. */
        boolean gate(Cell cell);
        /** Inside the box of the house. */
        boolean within(Cell cell);
    }

    private final Ground real;
    private final Drawing drawing;
    private final int level;

    /** @param level feet height on the ground round the house */
    SchematicScout(Ground real, Drawing drawing, int level) {
        this.real = real;
        this.drawing = drawing;
        this.level = level;
    }

    /** Either half of a door, or a gate. */
    private static boolean opens(Drawing drawing, Cell cell) {
        return drawing.gate(cell) || drawing.door(cell) || drawing.door(cell.offset(0, -1, 0));
    }

    @Override public boolean clear(Cell cell) { return opens(drawing, cell) || (drawing.seen(cell) ? real.clear(cell) : !drawing.solid(cell)); }

    @Override public double stand(Cell feet) {
        var below = feet.offset(0, -1, 0);
        var head = feet.offset(0, 1, 0);
        if (drawing.seen(feet) && drawing.seen(below) && drawing.seen(head) && !opens(drawing, feet) && !opens(drawing, head)) return real.stand(feet);
        if (!clear(feet) || !clear(head)) return Double.NaN;
        boolean footing = drawing.seen(below) ? real.floor(feet) : drawing.within(below) ? drawing.solid(below) : feet.y() == level;
        return footing ? feet.y() : Double.NaN;
    }

    @Override public boolean floor(Cell feet) { return real.floor(feet); }
    @Override public SchematicRoute.Facing rung(Cell cell) { return real.rung(cell); }
    @Override public boolean plannedRung(Cell cell) { return real.plannedRung(cell); }
    @Override public boolean planted(Cell soil) { return drawing.seen(soil) && real.planted(soil); }

    /** The cell behind the first door, when the rest of the way leads straight through it. Otherwise nothing. */
    static Cell behindDoor(Drawing drawing, List<Step> way) {
        return way.size() > 2 && opens(drawing, way.get(1).feet()) ? way.get(2).feet() : null;
    }

    /** The first part of a way, as far as every stride of it stands on ground the crew knows. */
    static List<Step> sure(Ground real, List<Step> way) {
        int end = Math.min(1, way.size());
        while (end < way.size() && way.get(end).ladder() == null && SchematicRoute.intact(real, way.get(end - 1), way.get(end))) end++;
        return way.subList(0, end);
    }
}
