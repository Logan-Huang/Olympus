package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.KilnLoads.Kiln;
import net.minecraft.core.BlockPos;

/**
 * The way to one furnace of the site and one look into it. The furnace is this worker's from the first step on. Where a mate
 * stands in front of it or the way is built over by now the worker goes round to another side, see {@link KilnWay}.
 */
final class KilnVisit extends JobSteps {
    private final Tasks tasks;
    private final Kiln kiln;
    private final BlockPos at;
    private final KilnMenu menu;
    private final KilnWay way;
    private boolean there, failed;

    KilnVisit(Tasks tasks, Kiln kiln, KilnMenu menu) {
        this.tasks = tasks;
        this.kiln = kiln;
        this.menu = menu;
        at = SiteKiln.pos(kiln.at);
        way = new KilnWay(at);
        tasks.claims().loads.visit(kiln, this);
    }

    /** For a builder, whose house may stand in the way. */
    KilnVisit from(KilnWay.Yard yard) {
        way.yard = yard;
        return this;
    }

    /** What of this lies in the furnace. Nothing any more once it is emptied. */
    int pieces(String item) { return item.equals(kiln.product()) ? kiln.total() : 0; }

    @Override String name() { return "furnace"; }
    @Override public String skillName() { return "kiln"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!tasks.claims().loads.visit(kiln, this)) return fail("another worker is there");
        if (there) return null;
        if (!way.there(p, kiln.stance())) {
            var walk = way.next(p);
            return walk != null ? walk : fail("cannot get to it from any side");
        }
        there = true;
        return new AtBlock(tasks.claims(), at, menu);
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return way.again(p); }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (way.leaving(failed)) return way.again(p);
        if (!(failed instanceof AtBlock) || !menu.untouched() || !way.again(p)) return false;
        there = false;
        return way.round();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!there && way.late(p)) {
            fail("no way to it in time");
            failed = true;
            return Outcome.FAILED;
        }
        var outcome = super.tick(p);
        failed = outcome == Outcome.FAILED;
        return outcome;
    }

    /** A worker who is called away or has a full pack says nothing about the furnace. Somebody else comes for it. */
    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        var loads = tasks.claims().loads;
        if (!loads.leave(kiln, this) || !failed || menu.packed()) return;
        // Whoever ended in the house or on its roof says nothing about the furnace either. One builder up there gave up
        // six panes that were done, and a mate went for new sand.
        if (!there && way.shutIn(p)) {
            way.yard.shut(p);
            Olympus.LOG.info("event=kiln_shut_in agent={} from={} at={} pieces={} detail=\"{}\"", p.getScoreboardName(),
                    p.blockPosition().toShortString(), at.toShortString(), kiln.total(), detail());
            return;
        }
        Olympus.LOG.info("event=kiln_missed agent={} at={} pieces={} detail=\"{}\"", p.getScoreboardName(), at.toShortString(),
                kiln.total(), detail());
        loads.missed(kiln, p.level().getServer().getTickCount());
    }
}
