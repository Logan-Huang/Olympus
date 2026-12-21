package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** Come home from the Nether: through a portal in view, or back along safe floor to one the crew remembers. */
final class NetherReturn extends JobSteps {
    private static final int REMEMBERED = 256;
    private final Tasks tasks;
    private final Set<PortalBook.Spot> gone = new HashSet<>();
    private PortalBook.Spot known;
    private boolean look = true;
    private int troubles;

    NetherReturn(Tasks tasks) { this.tasks = tasks; }

    @Override String name() { return known == null ? "looking for the way home" : "walking back to the portal"; }
    @Override public String skillName() { return "overworld"; }
    @Override public boolean canResumeAway() { return true; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (p.level().dimension() == Level.OVERWORLD) return null;
        if (p.level().dimension() != Level.NETHER) return fail("only a Nether portal leads home this way");
        if (look) {
            look = false;
            return new PortalTrip(tasks, false);
        }
        known = Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, REMEMBERED, spot -> !gone.contains(spot));
        return known == null ? fail("no lit portal in view, and none I remember nearby") : new Hike(LandmarkSight.block(known.close() ? known.front() : known.at()), known.close() ? 1.5 : 5);
    }

    @Override void completed(EntityPlayerMPFake p, Skill done) { look = done instanceof Hike; }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (known != null) {
            gone.add(known);
            if (failed instanceof PortalTrip trip && trip.unseen() && known.close()) tasks.portals.forget(known);
            known = null;
            return true;
        }
        if (failed instanceof PortalTrip trip && trip.unseen()) return true;
        look = ++troubles <= 2;
        return look;
    }

    /** The blaze job's own walk: short legs over seen floor, a cell away from lava. */
    private static final class Hike implements Skill {
        private final NetherWalk walk = new NetherWalk();
        private final Vec3 goal;
        private int ticks;

        private final double radius;

        Hike(net.minecraft.core.BlockPos goal, double radius) {
            this.goal = Vec3.atBottomCenterOf(goal);
            this.radius = radius;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 20 * 60 * 5) return Outcome.FAILED;
            return switch (walk.toward(p, goal, radius)) {
                case WALKING -> Outcome.RUNNING;
                case ARRIVED -> Outcome.SUCCESS;
                case BLOCKED -> Outcome.FAILED;
            };
        }

        @Override public String detail() { return "no safe floor toward it"; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            walk.stop(p);
            return true;
        }
        @Override public boolean canResumeAway() { return true; }
        @Override public void stop(EntityPlayerMPFake p) { walk.stop(p); }
    }
}
