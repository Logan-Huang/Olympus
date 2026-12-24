package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.KilnLoads.Kiln;
import net.minecraft.core.BlockPos;

/** The way to one furnace of the site and one look into it. The furnace is this worker's from the first step on. */
final class KilnVisit extends JobSteps {
    private final Tasks tasks;
    private final Kiln kiln;
    private final BlockPos at;
    private final KilnMenu menu;
    private int step;
    private boolean failed;

    KilnVisit(Tasks tasks, Kiln kiln, KilnMenu menu) {
        this.tasks = tasks;
        this.kiln = kiln;
        this.menu = menu;
        at = SiteKiln.pos(kiln.at);
        tasks.claims().loads.visit(kiln, this);
    }

    @Override String name() { return "furnace"; }
    @Override public String skillName() { return "kiln"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!tasks.claims().loads.visit(kiln, this)) return fail("another worker is there");
        if (step == 0) {
            step++;
            // The station itself is only looked for from close by, so go back to where somebody used it before.
            if (at.distSqr(p.blockPosition()) > 16 || !Sight.sees(p, at) && !UseBlock.seesFurnaceTop(p, at))
                return new Walk(SiteKiln.pos(kiln.stance()), 1.2).surfaceTrip(p.blockPosition());
        }
        return step++ == 1 ? new AtBlock(tasks.claims(), at, menu) : null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var outcome = super.tick(p);
        failed = outcome == Outcome.FAILED;
        return outcome;
    }

    /** A worker who is called away or has a full pack says nothing about the furnace. Somebody else comes for it. */
    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        var loads = tasks.claims().loads;
        if (!loads.leave(kiln, this) || !failed || menu.packed()) return;
        Olympus.LOG.info("event=kiln_missed agent={} at={} pieces={} detail=\"{}\"", p.getScoreboardName(), at.toShortString(),
                kiln.total(), detail());
        loads.missed(kiln, p.level().getServer().getTickCount());
    }
}
