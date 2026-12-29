package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.function.Supplier;

/** One build's short-lived planting receipts. A visit holds a slot, never a claim on the land. */
final class SpruceNursery {
    static final int PAUSE = 600, LIFETIME = 24000;
    private final ArrayList<Root> roots = new ArrayList<>(3);
    private int nextVisit;

    enum Check { UNSEEN, SAPLING, GROWN, GONE, CUT }

    static Check check(String wood, boolean visible, Supplier<String> read) {
        if (!visible) return Check.UNSEEN;
        var block = read.get();
        if (block.equals(wood + "_log")) return Check.GROWN;
        return block.equals(wood + "_sapling") ? Check.SAPLING : Check.GONE;
    }

    static final class Root {
        private BlockPos pos;
        private int since, due, misses;
        private boolean busy = true;

        private Root(int now) { since = now; }
        BlockPos pos() { return pos; }
    }

    // Count planting attempts against the limit, but never revisit a proposed patch.
    Root start(int now) {
        expire(now);
        if (roots.size() >= 3) return null;
        var root = new Root(now);
        roots.add(root);
        return root;
    }

    boolean visitPending(int now) {
        if (now < nextVisit) return false;
        for (var root : roots) if (!root.busy && now >= root.due) return true;
        return false;
    }

    Root due(int now, BlockPos feet) {
        if (now < nextVisit) return null;
        expire(now);
        Root first = null;
        for (var root : roots) {
            if (root.busy || now < root.due || !root.pos.closerThan(feet, 64)) continue;
            if (first == null || root.due < first.due) first = root;
        }
        if (first != null) {
            nextVisit = now + PAUSE;
            first.busy = true;
        }
        return first;
    }

    private void expire(int now) {
        roots.removeIf(root -> now - root.since >= LIFETIME);
    }

    void finish(Root root, int now, Check check, BlockPos confirmedPlanting) {
        if (!root.busy || !roots.contains(root)) return;
        if (confirmedPlanting != null && check != Check.GONE) {
            // A successful replant may be beside the stump. Only the new receipt counts.
            roots.removeIf(old -> old != root && confirmedPlanting.equals(old.pos));
            root.pos = confirmedPlanting.immutable();
            root.since = now;
            root.misses = 0;
        } else if (root.pos == null || check == Check.GONE || check == Check.CUT) {
            roots.remove(root);
            return;
        } else if (check == Check.SAPLING) {
            root.misses = 0;
        } else if (++root.misses >= 3) {
            // A walk can fail, or the worker can see a grown tree but never start cutting.
            roots.remove(root);
            return;
        }
        root.due = now + PAUSE;
        root.busy = false;
    }
}
