package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * One cell of a passage through the plain rock of the Nether, level or one up or down. Each block is looked at when the one
 * before it is gone. Lava behind a fresh face is walled up again at once, before it runs, and the step is refused.
 */
final class NetherStep implements Skill {
    private static final int LIMIT = 260;
    private final Claims claims;
    private final BlockPos from, to;
    private final List<BlockPos> open = new ArrayList<>();
    private final Navigator tread = new Navigator(true);
    private Excavate cut;
    private Skill stone;
    private boolean lava, floored, bridging;
    private Handiwork others;
    private final Direction side;
    private int at, ticks, settled;
    private String detail;

    NetherStep(Claims claims, BlockPos from, Direction side, int rise) {
        this.claims = claims;
        this.from = from.immutable();
        this.side = side;
        to = from.relative(side).above(rise);
        if (rise > 0) open.add(from.above(2));
        if (rise < 0) open.add(to.above(2));
        open.add(to.above());
        open.add(to);
        detail = "digging toward " + to.toShortString();
    }

    BlockPos to() { return to; }

    /** Lay a stone over a gap as well, crouched at the edge. For ways that lead somewhere, not for a gallery that came out in a cavern. */
    NetherStep bridging() {
        bridging = true;
        return this;
    }
    /** Leave what somebody built. The caller keeps this look round up to date, once a tick. */
    NetherStep beside(Handiwork others) {
        this.others = others;
        return this;
    }

    /** Refused because lava was behind it. */
    boolean lava() { return lava; }

    /** Rock and ground that nobody needs a reason to dig through. Never brick, obsidian or anything a structure is made of. */
    static boolean plain(BlockState state) {
        return state.is(Blocks.NETHERRACK) || state.is(Blocks.CRIMSON_NYLIUM) || state.is(Blocks.WARPED_NYLIUM) || state.is(Blocks.BASALT)
                || state.is(Blocks.BLACKSTONE) || state.is(Blocks.SOUL_SAND) || state.is(Blocks.SOUL_SOIL) || state.is(Blocks.GRAVEL)
                || state.is(Blocks.NETHER_QUARTZ_ORE) || state.is(Blocks.NETHER_WART_BLOCK) || state.is(Blocks.WARPED_WART_BLOCK)
                || state.is(Blocks.SMOOTH_BASALT);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LIMIT || p.isInLiquid()) return fail(p, "the passage is not getting anywhere");
        if (stone != null) {
            var result = stone.tick(p);
            if (result == Outcome.RUNNING) return result;
            stone = null;
            if (lava) return fail(p, "lava behind the rock");
            return result == Outcome.SUCCESS ? Outcome.RUNNING : fail(p, "no floor to stand on");
        }
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            var done = cut.target();
            cut = null;
            if (result == Outcome.FAILED && ++settled > 5) return fail(p, "the rock keeps coming down");
            if (result == Outcome.SUCCESS && LavaWatch.exposed(p, done) != null) return wall(p, done);
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        for (; at < open.size(); at++) {
            var pos = open.get(at);
            var hit = Sight.ray(p, Vec3.atCenterOf(pos), 6, ClipContext.Fluid.ANY);
            if (hit == null) return fail(p, "cannot see the face");
            if (hit.getType() == HitResult.Type.MISS) {
                if (p.level().getBlockState(pos).isAir()) continue;
                // Fire, a fungus or roots. A walker is stopped by the first and not by the others.
                if (p.level().getBlockState(pos).is(net.minecraft.tags.BlockTags.FIRE)) return fail(p, "fire in the passage");
                continue;
            }
            var state = p.level().getBlockState(hit.getBlockPos());
            if (!state.getFluidState().isEmpty()) return fail(p, "lava in the way");
            if (!hit.getBlockPos().equals(pos)) return fail(p, "something is in the way");
            if (!plain(state)) return fail(p, "not rock to dig through");
            if (others != null && !others.ready(p)) return Outcome.RUNNING;
            if (others != null && others.keeps(p, pos, state)) return fail(p, "somebody built here");
            cut = Excavate.netherPassage(claims, pos, state);
            return Outcome.RUNNING;
        }
        if (p.blockPosition().equals(to)) {
            tread.stop(p);
            return Outcome.SUCCESS;
        }
        if (!floored) {
            floored = true;
            var under = to.below();
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(to).add(0, -0.2, 0), 6, ClipContext.Fluid.ANY);
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && !p.level().getBlockState(hit.getBlockPos()).getFluidState().isEmpty())
                return fail(p, "lava under the floor");
            if (hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(under).isAir()) {
                stone = FacePlace.against(p, under);
                String filler = stone == null && bridging && to.getY() == from.getY() ? filler(p) : null;
                // One slip there is the end, and somebody has slipped.
                if (filler != null && lavaBelow(p, under)) return fail(p, "lava below the gap");
                if (filler != null) stone = new BridgeReach(claims, under, side, filler);
                return stone == null ? fail(p, "no floor to stand on") : Outcome.RUNNING;
            }
        }
        var step = tread.tick(p, Vec3.atBottomCenterOf(to), 0.3);
        if (step == Navigator.Result.WALKING) return Outcome.RUNNING;
        tread.stop(p);
        return step == Navigator.Result.ARRIVED && p.blockPosition().equals(to) ? Outcome.SUCCESS : fail(p, "cannot step into the passage");
    }

    /** Lava is the first thing the eye meets anywhere down that gap. */
    private static boolean lavaBelow(EntityPlayerMPFake p, BlockPos gap) {
        for (int down = 1; down <= 8; down++) {
            var hit = Sight.ray(p, Vec3.atCenterOf(gap.below(down)), 12, ClipContext.Fluid.ANY);
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && p.level().getBlockState(hit.getBlockPos()).is(Blocks.LAVA)) return true;
        }
        return false;
    }

    /** What was just dug out serves as a bridge over there. */
    static String filler(EntityPlayerMPFake p) { return Progression.count(p, net.minecraft.world.item.Items.NETHERRACK) > 0 ? "netherrack" : NightHole.material(p); }

    /** The cell was rock a moment ago, and rock it is again. */
    private Outcome wall(EntityPlayerMPFake p, BlockPos opening) {
        lava = true;
        stone = FacePlace.against(p, opening);
        return stone == null ? fail(p, "lava behind the rock") : Outcome.RUNNING;
    }

    private Outcome fail(EntityPlayerMPFake p, String why) {
        stop(p);
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { stop(p); return true; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        if (stone != null) stone.stop(p);
        cut = null;
        stone = null;
        tread.stop(p);
    }
}
