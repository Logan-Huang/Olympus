package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Out of an unfinished house through its own recorded door, closing it behind. A walk never opens a door, so somebody
 * who dropped inside over a low wall or was indoors when the crew stopped would otherwise stay there for good.
 * The crew of a drawing also goes in like this, to what is left behind a door that is shut already.
 */
final class SiteExit extends JobSteps {
    /** Ticks for one click, also while two others go through first. */
    private static final int WAIT = 200;

    private final Claims claims;
    final BlockPos door;
    private final String name;
    private Iterator<Supplier<Skill>> steps;
    private boolean opened;
    private String failed;

    /** @param beside the last step before the door, after waiting for one's turn, or null where nobody else goes through */
    private SiteExit(Claims claims, BlockPos door, String name, Supplier<Skill> near, Supplier<Skill> beside, Supplier<Skill> past) {
        this.claims = claims;
        this.door = door;
        this.name = name;
        var all = new ArrayList<Supplier<Skill>>(List.of(near));
        if (beside != null) all.addAll(List.of(Turn::new, beside));
        all.addAll(List.of(() -> new Swing(false), past, () -> new Swing(true)));
        steps = all.iterator();
    }

    /**
     * From the cell on this side of a door to the one on the other. The caller knows the door for one the crew has hung.
     * Only the way up to it is searched. Then one after the other goes straight on, also past somebody who stands there.
     *
     * @param footing where one stands in or next to such a cell, as far as it has been seen
     */
    static SiteExit through(Claims claims, BlockPos door, BlockPos from, BlockPos to, UnaryOperator<BlockPos> footing) {
        return new SiteExit(claims, door, "going through the door", () -> new Walk(footing.apply(from), 1.6),
                () -> new Stride(List.of(footing.apply(from)), p -> p.blockPosition().equals(door)), () -> new Stride(List.of(door, footing.apply(to))));
    }

    /** Null unless this player stands on the ground floor behind the closed, recorded door of an unfinished house. */
    static SiteExit plan(EntityPlayerMPFake p, ProjectJournal.Entry site, Claims claims) {
        if (site == null || site.state().equals("built") || !p.onGround() || p.level() != p.level().getServer().overworld()
                || !site.indoors(p.getBlockX(), p.getBlockY(), p.getBlockZ())) return null;
        var entrance = site.entrance();
        if (entrance == null) return null;
        var door = new BlockPos(site.x() + entrance.x(), site.y(), site.z() + entrance.z());
        var state = p.level().getBlockState(door);
        if (!state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.OPEN)) return null;
        var inward = site.inward(entrance);
        var landing = door.offset(inward[0], 0, inward[1]);
        var outside = door.offset(-inward[0], 0, -inward[1]);
        return new SiteExit(claims, door, "leaving the unfinished house", () -> new Walk(landing, 0.2), null, () -> new Walk(outside, 0.3));
    }

    @Override public String skillName() { return "exit"; }
    @Override String name() { return name; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (steps.hasNext()) return steps.next().get();
        if (failed != null) return fail(failed);
        Olympus.LOG.info("event=site_exit agent={} door={}", p.getScoreboardName(), door.toShortString());
        return null;
    }

    /** Something is in the way behind the door. It is shut again before this builder gives up. */
    @Override boolean recover(EntityPlayerMPFake p, Skill step) {
        if (!opened || failed != null) return false;
        failed = step.detail();
        steps = List.<Supplier<Skill>>of(() -> new Swing(true)).iterator();
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        // Called off halfway. The door does not stay open for that, as far as one more click reaches it.
        if (opened && fit(p) && !Place.occupied(p, door) && claims.acquire(p, door, this)) DoorCheck.toggle(p, door, true, null);
        claims.release(this);
    }

    private boolean inFrame(EntityPlayerMPFake p) { return p.blockPosition().equals(door); }

    /**
     * Whoever stands in the frame goes first. The one behind cannot click past them, and with its turn it kept the other one in there: 1,500 ticks at a house of the 26th.
     */
    private boolean givesWay(EntityPlayerMPFake p) {
        if (inFrame(p) || !Place.occupied(p, door)) return false;
        claims.release(this);
        return true;
    }

    private boolean fit(EntityPlayerMPFake p) {
        return p.isAlive() && p.onGround() && !p.isShiftKeyDown() && MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu
                && Protection.permits(p, door) && Protection.permits(p, door.above());
    }

    /** A few straight steps beside a door over footing that is known, one up or down included. */
    private static final class Stride implements Skill {
        private final List<BlockPos> cells;
        private final Predicate<EntityPlayerMPFake> stays;
        private int index, ticks;

        Stride(List<BlockPos> cells) { this(cells, p -> false); }

        /** @param stays who need not take these steps any more */
        Stride(List<BlockPos> cells, Predicate<EntityPlayerMPFake> stays) {
            this.cells = cells;
            this.stays = stays;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var feet = cells.get(index);
            // Something of the crew's own can stand right behind the door. Nobody runs against it.
            for (var cell : cells) if (!open(p, cell) || !open(p, cell.above())) return Outcome.FAILED;
            if (stays.test(p)) return Outcome.SUCCESS;
            if (++ticks > 80 || !p.isAlive() || p.isPassenger() || p.isInLiquid() || !Protection.canWalk(p, feet) || !Protection.canWalk(p, feet.above())) return Outcome.FAILED;
            var gap = Vec3.atBottomCenterOf(feet).subtract(p.position());
            boolean last = index == cells.size() - 1;
            if (p.onGround() && Math.abs(gap.y) < 0.6 && gap.horizontalDistance() < (last ? 0.25 : 0.35)) {
                if (last) return Outcome.SUCCESS;
                index++;
                return Outcome.RUNNING;
            }
            if (gap.y > 0.6) YardPace.up(p, Vec3.atBottomCenterOf(feet));
            else YardPace.level(p, Vec3.atBottomCenterOf(feet), last);
            return Outcome.RUNNING;
        }

        private static boolean open(EntityPlayerMPFake p, BlockPos cell) {
            var state = p.level().getBlockState(cell);
            var shape = state.getCollisionShape(p.level(), cell);
            return state.getBlock() instanceof DoorBlock || shape.isEmpty() || shape.max(Direction.Axis.Y) < 0.6;
        }

        @Override public String detail() { return "stepping to " + cells.get(index).toShortString() + " in " + ticks + " ticks"; }
        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).setForward(0).setStrafing(0); }
    }

    /** Two in one doorway keep each other out of it. */
    private final class Turn implements Skill {
        private int ticks;

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!givesWay(p) && claims.acquire(p, door, SiteExit.this) && claims.acquire(p, door.above(), SiteExit.this)) return Outcome.SUCCESS;
            return ++ticks > WAIT ? Outcome.FAILED : Outcome.RUNNING;
        }

        @Override public String detail() { return "waiting for the door"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }

    /** One click on the door with a free hand or a held item that a door ignores. */
    private final class Swing implements Skill {
        private final boolean close;
        private int ticks;

        Swing(boolean close) { this.close = close; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > WAIT) return Outcome.FAILED;
            if (!p.onGround()) return Outcome.RUNNING;
            if (!fit(p)) return Outcome.FAILED;
            var state = p.level().getBlockState(door);
            if (!state.is(BlockTags.WOODEN_DOORS)) return Outcome.FAILED;
            if (state.getValue(DoorBlock.OPEN) != close) {
                opened = false;
                return Outcome.SUCCESS;
            }
            // Somebody else is in the doorway or using it. Wait a moment.
            if (!close && givesWay(p)) return Outcome.RUNNING;
            if (!claims.acquire(p, door, SiteExit.this) || !claims.acquire(p, door.above(), SiteExit.this)
                    || close && Place.occupied(p, door)) return Outcome.RUNNING;
            if (!DoorCheck.toggle(p, door, close, null)) return Outcome.RUNNING;
            opened = !close;
            return Outcome.SUCCESS;
        }

        @Override public String detail() { return close ? "closing the door" : "opening the door"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
