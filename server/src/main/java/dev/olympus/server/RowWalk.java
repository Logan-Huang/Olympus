package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.KilnLoads.Kiln;
import dev.olympus.server.SchematicRoute.Cell;

/**
 * To where the furnaces of the site stand together, for somebody with one more in the pack and no ground for it here. It is set
 * down there in the next step. The walk ends as well when a furnace that is nearer has room by now, or this one is gone.
 */
final class RowWalk extends JobSteps {
    /** Ticks between two looks at the furnaces of the site. */
    private static final int LOOK = 20;

    private final KilnLoads loads;
    private final Cell site;
    private final Kiln kiln;
    private final KilnWay way;
    private int ticks;

    RowWalk(KilnLoads loads, Cell site, Kiln kiln) {
        this.loads = loads;
        this.site = site;
        this.kiln = kiln;
        way = new KilnWay(SiteKiln.pos(kiln.at));
    }

    /** For a builder, whose house may stand in the way. */
    RowWalk from(KilnWay.Yard yard) {
        way.yard = yard;
        return this;
    }

    @Override String name() { return "to the furnaces of the site"; }
    @Override public String skillName() { return "kiln"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (way.there(p, kiln.stance())) return null;
        var walk = way.next(p);
        return walk != null ? walk : fail("cannot get to them from any side");
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return way.again(p); }
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) { return way.leaving(failed) && way.again(p); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (way.late(p)) {
            fail("no way to them in time");
            return Outcome.FAILED;
        }
        if (++ticks % LOOK == 0 && loads.better(site, SiteKiln.cell(p.blockPosition()), kiln, p.level().getServer().getTickCount())) return Outcome.SUCCESS;
        return super.tick(p);
    }
}
