package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.level.Level;

import java.util.HashSet;
import java.util.Set;

/** Come home from the Nether: through a portal in view, or back to one the crew remembers, over safe floor or through rock. */
final class NetherReturn extends JobSteps {
    private static final int REMEMBERED = 256;
    private final Tasks tasks;
    private final Set<PortalBook.Spot> gone = new HashSet<>();
    private PortalBook.Spot known;
    private boolean look = true, escaping;
    private int troubles;

    NetherReturn(Tasks tasks) { this.tasks = tasks; }

    /** For somebody who must get out, also hurt or burning. */
    NetherReturn escape() {
        escaping = true;
        return this;
    }

    @Override String name() { return known == null ? "looking for the way home" : "walking back to the portal"; }
    @Override public String skillName() { return "overworld"; }
    @Override public boolean canResumeAway() { return true; }
    @Override public boolean leavesHoles() { return true; }
    /** Every step of it starts from wherever the traveller stands. */
    @Override public boolean displaced(EntityPlayerMPFake p) { return p.level().dimension() == Level.NETHER; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (p.level().dimension() == Level.OVERWORLD) return null;
        if (p.level().dimension() != Level.NETHER) return fail("only a Nether portal leads home this way");
        if (look) {
            look = false;
            return escaping ? new PortalTrip(tasks, false).escape() : new PortalTrip(tasks, false);
        }
        known = Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, REMEMBERED, spot -> !gone.contains(spot));
        return known == null ? fail("no lit portal in view, and none I remember nearby") : new NetherHome(tasks.claims(), LandmarkSight.block(known.close() ? known.front() : known.at()), known.close() ? 1.5 : 5);
    }

    @Override void completed(EntityPlayerMPFake p, Skill done) { look = done instanceof NetherHome; }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (known != null) {
            gone.add(known);
            if (failed instanceof PortalTrip trip && trip.unseen() && known.close()) tasks.portals.forget(known);
            known = null;
            return true;
        }
        if (failed instanceof PortalTrip trip && trip.unseen()) return true;
        // In view, but across a pit or behind rock: once more, and then the slow way that digs and lays stones.
        look = ++troubles == 1;
        return troubles <= 4;
    }
}
