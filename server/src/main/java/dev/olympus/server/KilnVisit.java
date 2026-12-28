package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.KilnLoads.Kiln;
import net.minecraft.core.BlockPos;

/**
 * The way to one furnace of the site and one look into it. The furnace is this worker's from the first step on. Where a mate
 * stands in front of it or the way is built over by now the worker goes round to another side, see {@link KilnWay}.
 */
final class KilnVisit extends JobSteps implements KilnLoads.Visitor {
    private final Tasks tasks;
    private final Kiln kiln;
    private final BlockPos at;
    private final KilnMenu menu;
    private final KilnWay way;
    private boolean there, failed, stalls;
    private final FireWay headway = new FireWay();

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

    SchematicRoute.Cell cell() { return kiln.at; }

    /** In front of it. */
    boolean there() { return there; }

    @Override public boolean stalls() { return stalls; }

    /** Only for what is done, see {@link KilnMenu#empties}. */
    boolean empties() { return menu.empties(); }

    /** All of it is done, and the next load finds the furnace empty. */
    boolean frees(int now) { return kiln.raw(now) == 0; }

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
        int now = p.level().getServer().getTickCount();
        headway.at(at, Math.sqrt(at.distSqr(p.blockPosition())), now);
        stalls = !there && !headway.comes(now);
        if (!there && way.late(p)) {
            fail("no way to it in time");
            failed = true;
            return Outcome.FAILED;
        }
        // Four looks a second, and none before it is four blocks away.
        if (!there && p.onGround() && p.tickCount % 5 == 0 && way.near(p)) drop(p);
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
        Olympus.LOG.info("event=kiln_missed agent={} from={} at={} pieces={} detail=\"{}\"", p.getScoreboardName(), p.blockPosition().toShortString(),
                at.toShortString(), kiln.total(), detail());
        loads.missed(kiln, p.level().getServer().getTickCount());
    }
}
