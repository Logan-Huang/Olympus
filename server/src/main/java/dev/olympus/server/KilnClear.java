package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.function.Supplier;

/** Fetch the last load out of a furnace whose building site has ended, then take the furnace along. */
final class KilnClear extends JobSteps {
    private final Tasks tasks;
    private final KilnArchive.Stand stand;
    private final Supplier<Skill> pack;
    private final Runnable ended;
    /** Where to stand: the place somebody used before, and the other sides in case that one is built up or dug away by now. */
    private final java.util.ArrayDeque<BlockPos> ways = new java.util.ArrayDeque<>();
    private boolean emptied, packed, round;

    /** @param ended whoever sent for it hears that nobody is on the way any more */
    KilnClear(Tasks tasks, KilnArchive.Stand stand, Supplier<Skill> pack, Runnable ended) {
        this.tasks = tasks;
        this.stand = stand;
        this.pack = pack;
        this.ended = ended;
        ways.add(stand.stance());
        for (var side : Direction.Plane.HORIZONTAL) {
            var way = stand.at().relative(side);
            if (!way.equals(stand.stance())) ways.add(way);
        }
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return !ways.isEmpty(); }

    /** A mate in front of it keeps the hand away. The furnace still stands as it was, so go round to the next side. */
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!packed || ways.isEmpty() || !FieldKilns.crews(p.level(), stand.at())) return false;
        packed = false;
        return round = true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        ended.run();
    }

    @Override String name() { return "clearing away a furnace ·"; }
    @Override public String skillName() { return "kiln"; }

    @Override Skill next(EntityPlayerMPFake p) {
        BlockPos at = stand.at();
        if (packed) return null;
        if (round || at.distSqr(p.blockPosition()) > 16 || !Sight.sees(p, at) && !UseBlock.seesFurnaceTop(p, at)) {
            if (ways.isEmpty()) return fail("cannot get to the furnace");
            round = false;
            return new Walk(ways.poll(), 1.2).surfaceTrip(p.blockPosition());
        }
        if (!FieldKilns.crews(p.level(), at)) {
            // Somebody took it or put their own there. Either way it is not ours to look after.
            KilnArchive.of(p.level()).remove(at);
            return null;
        }
        var loads = tasks.claims().loads;
        var cell = SiteKiln.cell(at);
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
