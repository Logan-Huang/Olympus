package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import dev.olympus.server.SchematicRoute.Step;
import java.util.List;

/** A funded builder can look over a grade one witnessed tread at a time. Never plan through the gap. */
final class StairSurvey {
    private Cell last;
    private int next, attempts;

    /** A sealed edge or failed walk gets two short retries, then one look per 400 ticks. */
    boolean begin(Cell here, int now) {
        if (here.equals(last) && now < next) return false;
        attempts = here.equals(last) ? Math.min(3, attempts + 1) : 1;
        last = here;
        next = now + (attempts == 1 ? 20 : attempts == 2 ? 80 : 400);
        return true;
    }

    /** Only a cardinal step closer to the lower course. Never follow a bearing away from it. */
    static Cell toward(Cell here, Cell target) {
        int dx = target.x() - here.x(), dz = target.z() - here.z();
        if (here.y() <= target.y() || dx == 0 && dz == 0) return null;
        return Math.abs(dx) > Math.abs(dz) ? here.offset(Integer.signum(dx), 0, 0)
                : here.offset(0, 0, Integer.signum(dz));
    }

    private static boolean dry(Ground ground, Cell feet) {
        return ground.known(feet.offset(0, -1, 0)) && ground.known(feet) && ground.known(feet.offset(0, 1, 0))
                && ground.floor(feet) && ground.clear(feet) && ground.stand(feet) == feet.y();
    }

    static boolean intact(Ground ground, Cell from, Cell to) {
        int down = from.y() - to.y();
        return down >= 0 && down <= 1 && Math.abs(to.x() - from.x()) + Math.abs(to.z() - from.z()) == 1
                && dry(ground, from) && dry(ground, to)
                && (down == 0 || ground.known(to.offset(0, 2, 0)) && ground.clear(to.offset(0, 2, 0)));
    }

    static List<Step> step(Ground ground, Cell here, Cell column) {
        if (column == null || column.y() != here.y()) return List.of();
        var landing = column;
        if (!intact(ground, here, landing)) {
            landing = column.offset(0, -1, 0);
            if (!intact(ground, here, landing)) return List.of();
        }
        return List.of(new Step(here, here.y(), null), new Step(landing, landing.y(), null));
    }
}
