package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.function.Supplier;

/** Fetch the last load out of a furnace whose building site has ended, then take the furnace along. */
final class KilnClear extends JobSteps {
    private final Tasks tasks;
    private final KilnArchive.Stand stand;
    private final Supplier<Skill> pack;
    private final Runnable ended;
    /** As for any other visit. The builder is out of the house already. */
    private final KilnWay way;
    private boolean emptied, packed;

    /** @param ended whoever sent for it hears that nobody is on the way any more */
    KilnClear(Tasks tasks, KilnArchive.Stand stand, Supplier<Skill> pack, Runnable ended) {
        this.tasks = tasks;
        this.stand = stand;
        this.pack = pack;
        this.ended = ended;
        way = new KilnWay(stand.at());
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return way.again(p); }

    /** A mate in front of it keeps the hand away. The furnace still stands as it was, so go round to the next side. */
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!packed || way.empty() || !FieldKilns.crews(p.level(), stand.at())) return false;
        packed = false;
        return way.afresh(p);
    }

    /** A mate may take it along while this one is still on the way. The crew's own record says so, one look a second. */
    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!packed && p.tickCount % 20 == 0 && KilnArchive.of(p.level()).at(stand.at()) == null) return Outcome.SUCCESS;
        // Nobody else sets out while this one is on the way, and a finished house waits for it.
        if (!emptied && way.late(p)) {
            fail("no way to it in time");
            return Outcome.FAILED;
        }
        return super.tick(p);
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        ended.run();
    }

    BlockPos at() { return stand.at(); }

    @Override String name() { return "clearing away a furnace ·"; }
    @Override public String skillName() { return "kiln"; }

    @Override Skill next(EntityPlayerMPFake p) {
        BlockPos at = stand.at();
        if (packed) return null;
        var cell = SiteKiln.cell(at);
        if (!way.there(p, tasks.claims().loads.stance(cell, SiteKiln.cell(stand.stance())))) {
            var walk = way.next(p);
            return walk != null ? walk : fail("cannot get to the furnace");
        }
        if (!FieldKilns.crews(p.level(), at)) {
            // Somebody took it or put their own there. Either way it is not ours to look after.
            KilnArchive.of(p.level()).remove(at);
            return null;
        }
        var loads = tasks.claims().loads;
        int now = p.level().getServer().getTickCount();
        if (!emptied) {
            emptied = true;
            var kiln = loads.known(cell) ? loads.at(cell) : loads.learn(cell, SiteKiln.cell(stand.site()), SiteKiln.cell(stand.stance()),
                    FieldKilns.left(p.level(), at), now);
            if (kiln.loaded()) return new KilnVisit(tasks, kiln, KilnMenu.empty(loads, kiln));
        }
        if (loads.loaded(cell)) return fail("the furnace is still burning");
        packed = true;
        return pack.get();
    }
}
