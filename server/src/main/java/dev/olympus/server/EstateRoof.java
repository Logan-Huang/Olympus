package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;

import java.util.Comparator;
import java.util.List;

/**
 * Keep a full-width staircase of paid roof courses open while setting the high
 * gables. Each side works independently, including when re-entering on a ladder.
 * The low legacy ridges retain their original order for journal compatibility.
 */
final class EstateRoof {
    private EstateRoof() {}

    static boolean applies(BuildLayout layout) {
        return layout.local().galleries() && layout.local().surveyTop() >= 8;
    }

    private static int edge(BuildLayout layout, int x) {
        return Math.min(x, layout.local().width() - x - 1);
    }

    /** Top solid course left accessible under the decorative surface of each wing. */
    private static int terrace(int edge) {
        return switch (edge) {
            case 0, 1, 2 -> edge + 2;
            case 3, 4, 5 -> 5;
            default -> 6;
        };
    }

    private enum Pass { DECK, STEPS, RIDGE, SHOULDER, TOWER, TIP, CAP, SLOPE, EAVE }

    private static Pass pass(BuildLayout layout, Block b) {
        int edge = edge(layout, b.x());
        if (edge == 0) return Pass.EAVE;
        if (b.y() == 3) return Pass.DECK;
        if (b.y() <= terrace(edge)) return Pass.STEPS;
        if (!layout.local().lodge()) return Pass.RIDGE;
        if (edge >= 5 || edge == 4 && b.z() >= 3) return Pass.RIDGE;
        // A solid cheek on the outer side carries us one step higher. The
        // back of the turret itself provides a temporary stance for its tip.
        if (edge == 3 && b.z() <= 2 && b.y() == 6) return Pass.SHOULDER;
        if (edge == 4) {
            if (b.y() >= 8 && b.z() == 1) return Pass.TIP;
            if (b.y() >= 8 && b.z() == 2) return Pass.CAP;
            return Pass.TOWER;
        }
        return Pass.SLOPE;
    }

    static List<Block> order(BuildLayout layout, int worker) {
        return layout.upper(worker).stream().sorted(Comparator
                .comparing((Block b) -> pass(layout, b))
                // Add each supporting course from the center out. The next
                // strip stays level as the builder lays the current one.
                .thenComparingInt(b -> pass(layout, b) == Pass.STEPS ? b.y() : 0)
                .thenComparingInt(b -> edge(layout, b.x()) * (pass(layout, b) == Pass.DECK ? 1 : -1))
                .thenComparingInt(b -> {
                    if (pass(layout, b) == Pass.SHOULDER) return b.z();
                    // Start beside the back window. Its header is paid from
                    // the neighboring solid beam rather than the pane below.
                    int rear = layout.local().depth() - 1;
                    if (b.x() == layout.center() && b.y() == 6 && b.z() == rear - 1) return -rear - 1;
                    return -b.z();
                })
                .thenComparingInt(Block::y)).toList();
    }

    record Stance(int x, int y, int z) {}

    /** The front shoulder is two higher than the outer work strip. Step
     * around it using the last full plank before the turret on either trip. */
    static Stance landing(BuildLayout layout, Block b, int feet) {
        if (!layout.local().lodge()) return null;
        if (pass(layout, b) == Pass.TOWER && feet == 5 || pass(layout, b) == Pass.SLOPE && feet == 7) {
            return new Stance(b.x() < layout.center() ? 3 : layout.local().width() - 4, 6, 3);
        }
        return null;
    }

    static Stance stance(BuildLayout layout, Block b, int adjacent) {
        // In the turret the exterior traverse is interrupted by two panes.
        // Set the adjoining uprights from the previous paid step instead.
        if (layout.local().lodge() && edge(layout, b.x()) == 5 && b.y() == 5
                && (b.z() == 2 || b.z() == 0)) return new Stance(b.x(), 6, b.z() + 1);
        int y = switch (pass(layout, b)) {
            case DECK -> edge(layout, adjacent) == 0 ? 3 : 4;
            case STEPS -> b.y();
            case TOWER, CAP -> 7;
            case TIP -> 8;
            case EAVE -> 3;
            default -> terrace(edge(layout, adjacent)) + 1;
        };
        return switch (pass(layout, b)) {
            case EAVE -> new Stance(b.x(), y, b.z() - 1);
            case TIP -> new Stance(b.x(), y, 2);
            default -> new Stance(adjacent, y, b.z());
        };
    }
}
