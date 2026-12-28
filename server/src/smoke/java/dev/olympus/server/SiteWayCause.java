package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.player.Player;

import java.util.List;

/**
 * Why somebody on a way over the building site does not run in this tick: what brakes the feet, and what lies ahead of them. It
 * reads the way and changes nothing.
 */
final class SiteWayCause {
    private SiteWayCause() {}

    /**
     * @param wanted whether the feet wanted to run, {@code pressed} whether they pressed any key
     * @param ran whether the feet left the ground at a run
     */
    static String of(Object follow, EntityPlayerMPFake p, boolean pressed, boolean wanted, boolean runs, boolean ran) {
        List<SchematicRoute.Step> steps = WayCount.get(follow, "steps");
        int index = Math.min(WayCount.<Integer>get(follow, "index"), steps.size() - 1);
        if (steps.get(index).ladder() != null || index > 0 && steps.get(index - 1).ladder() != null) return "on a ladder";
        boolean cells = WayCount.get(follow, "course") == null;
        String how = !WayCount.<Boolean>get(follow, "swift") ? "own keys given up, " : cells ? "from cell to cell, " : "";
        if (!p.onGround()) return how + "in the air " + jump(steps, index) + (ran ? " from a run" : " from a walk");
        if (!YardPace.plain(p)) return "slow or slippery ground";
        if (cells && YardPace.drifts(p)) return "uneven snow";
        if (!pressed) return how + (p.isShiftKeyDown() ? "lets somebody by" : "no keys");
        if (wanted) return how + (runs ? "getting up speed" : "head still turning") + mate(p);
        if (p.getHealth() < 12) return "hurt";
        if (p.getFoodData().getFoodLevel() < 10) return "hungry";
        if (p.horizontalCollision) return how + "against something" + mate(p);
        if (p.isUsingItem()) return "eating";
        return how + "before " + ahead(steps, index, p) + mate(p);
    }

    /** What the next step of the way is. */
    private static String ahead(List<SchematicRoute.Step> steps, int index, EntityPlayerMPFake p) {
        var step = steps.get(index);
        double rise = step.y() - p.getY(), gap = Math.hypot(step.feet().x() + 0.5 - p.getX(), step.feet().z() + 0.5 - p.getZ());
        String far = gap < 0.8 ? "" : gap < 1.6 ? " a block off" : " farther off";
        if (rise > 0.6) return "a step up" + (turns(steps, index - 1) ? " behind a corner" : "") + far;
        if (rise < -0.6) return "a step down" + far;
        return (index == steps.size() - 1 ? "the end" : turns(steps, index) ? "a corner" : "a level cell") + far;
    }

    private static String jump(List<SchematicRoute.Step> steps, int index) {
        if (index < 1) return "level";
        double rise = steps.get(index).y() - steps.get(index - 1).y();
        if (rise < -0.6) return "down";
        if (rise <= 0.6) return "level";
        boolean again = index > 1 && steps.get(index - 1).y() - steps.get(index - 2).y() > 0.6;
        return "up" + (again ? " right after another" : "") + (index < 2 ? " at the start" : turns(steps, index - 1) ? " behind a corner" : "");
    }

    /** Whether the way changes its direction by more than a third of a right angle in this step. */
    private static boolean turns(List<SchematicRoute.Step> steps, int index) {
        if (index < 1 || index + 1 >= steps.size()) return false;
        SchematicRoute.Cell a = steps.get(index - 1).feet(), b = steps.get(index).feet(), c = steps.get(index + 1).feet();
        double ax = b.x() - a.x(), az = b.z() - a.z(), bx = c.x() - b.x(), bz = c.z() - b.z(), size = Math.hypot(ax, az) * Math.hypot(bx, bz);
        return size > 0 && (ax * bx + az * bz) / size < 0.87;
    }

    /** Somebody else close enough to push. */
    static String mate(EntityPlayerMPFake p) {
        for (Player other : p.level().players())
            if (other != p && !other.isSpectator() && other.getBoundingBox().inflate(0.05).intersects(p.getBoundingBox())) return ", a mate in the way";
        return "";
    }
}
