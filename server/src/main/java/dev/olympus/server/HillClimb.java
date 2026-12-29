package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.DescentPlan.Rise;
import dev.olympus.server.DescentPlan.Seen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * Cut a straight one-wide stair up a bank the walker cannot climb: clear the headroom, the next foot cell and the
 * next head cell, then step up onto the block ahead. Every cell is classified from what the climber sees. A fluid
 * touching an opened cell is sealed with carried stone. It stops once the ground ahead is no higher than its feet.
 */
final class HillClimb implements Skill {
    static final int MAX_RISE = 24;
    private final Claims claims;
    private final boolean hauling;
    private int dx, dz;
    private final int startY;
    private Skill child;
    private Rise pending;
    private int rises, turns, looks, ticks, cuts, seals;
    private BlockPos sealing;
    private final Set<BlockPos> opened = new HashSet<>();
    private String detail = "cutting steps up the bank";

    HillClimb(Claims claims, int dx, int dz, int startY) {
        this(claims, dx, dz, startY, false);
    }

    static HillClimb forHaul(Claims claims, int dx, int dz, int startY) {
        return new HillClimb(claims, dx, dz, startY, true);
    }

    private HillClimb(Claims claims, int dx, int dz, int startY, boolean hauling) {
        if (Math.abs(dx) + Math.abs(dz) != 1) throw new IllegalArgumentException("Expected a cardinal heading");
        this.claims = claims;
        this.hauling = hauling;
        this.dx = dx;
        this.dz = dz;
        this.startY = startY;
    }

    /** A natural, seen bank rises right ahead at foot height and the height above it: too tall to step up. */
    static boolean bankAhead(EntityPlayerMPFake p, int dx, int dz) {
        var here = p.blockPosition();
        for (int up = 0; up <= 1; up++) {
            var cell = here.offset(dx, up, dz);
            var seen = StrongholdDescent.look(p, cell, face(cell, dx, dz));
            if (!DescentPlan.mineable(seen, false)) return false;
        }
        return true;
    }

    /** A surface errand has no authority to breach masonry, mine ore or open a loose bank. */
    static boolean naturalBank(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || Excavate.stairRock(state);
    }

    static boolean haulBank(EntityPlayerMPFake p, Claims claims, int dx, int dz) {
        var base = p.blockPosition().offset(dx, 0, dz);
        if (claims.nearSettlement(base)) return false;
        for (var cell : new BlockPos[]{base, base.above()}) {
            if (!Protection.permits(p, cell) || claims.building(cell) || claims.inYard(cell)
                    || !Sight.hits(Sight.ray(p, face(cell, dx, dz), Sight.RANGE, ClipContext.Fluid.ANY), cell)
                    || !naturalBank(p.level().getBlockState(cell))) return false;
        }
        return true;
    }

    // On a vertical face the top of the lower block is behind the
    // upper block. Sight the exposed side, including from up close.
    private static Vec3 face(BlockPos pos, int dx, int dz) {
        return Vec3.atCenterOf(pos).add(-.49 * dx, 0, -.49 * dz);
    }

    int rises() { return rises; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 6000) return fail("the climb took too long");
        // Hand a flooded step back to ordinary survival immediately. A haul
        // owns the escape controls only while it can actually work the bank.
        if (hauling && !Farm.ready(p)) return fail("unsafe to climb the bank");
        if (hauling && (claims.nearSettlement(p.blockPosition())
                || claims.nearSettlement(p.blockPosition().offset(dx, 0, dz)))) return fail("at the settlement boundary");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            var done = child;
            child = null;
            if (result == Outcome.FAILED) {
                if (done instanceof Place) return turn(p, "could not seal: " + done.detail());
                if (done instanceof Walk) return turn(p, "step refused: " + done.detail());
                if (++cuts > 6) return fail("cannot cut the climb: " + done.detail());
                return turn(p, done.detail());
            }
            if (done instanceof Excavate) cuts = 0;
            if (done instanceof Place) {
                seals++;
                opened.clear();
                return Outcome.RUNNING;
            }
            if (done instanceof Walk) {
                opened.clear();
                turns = 0;
                rises = p.getBlockY() - startY;
                detail = "climbing the bank, " + rises + " up";
            }
            return Outcome.RUNNING;
        }
        if (!p.onGround() || p.isInLiquid()) return Outcome.RUNNING;
        if (p.getBlockY() - startY >= MAX_RISE) return fail("the bank is higher than " + MAX_RISE + " blocks");
        if (p.getHealth() <= 8) return fail("too hurt to keep climbing");
        if (Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0) return fail("need a pickaxe to cut steps");
        var here = p.blockPosition();
        var base = here.offset(dx, 0, dz);
        var feet = base.above();
        var head = feet.above();
        var roof = here.above(2);
        for (var cell : new BlockPos[]{roof, feet, head, base})
            if (!Protection.permits(p, cell) || claims.building(cell) || claims.inYard(cell)) return turn(p, "protected ground");
        Seen sRoof = StrongholdDescent.look(p, roof, Vec3.atCenterOf(roof).add(0, -0.43, 0));
        Seen sFeet = StrongholdDescent.look(p, feet, face(feet, dx, dz));
        Seen sHead = StrongholdDescent.look(p, head, face(head, dx, dz));
        Seen sBase = StrongholdDescent.look(p, base, face(base, dx, dz));
        var step = DescentPlan.climb(sRoof, sFeet, sHead, sBase, hazard(p));
        if (hauling && step != Rise.SEAL && DescentPlan.solid(sBase) && !naturalBank(p.level().getBlockState(base)))
            return fail("not a natural bank");
        if (step != pending) looks = 0;
        pending = step;
        return switch (step) {
            case TOP -> {
                detail = "over the bank after " + rises + " steps up";
                if (!hauling) Olympus.LOG.info("event=stronghold stage=climbed agent={} at={} rises={} seals={}",
                        p.getScoreboardName(), here.toShortString(), rises, seals);
                yield Outcome.SUCCESS;
            }
            case CUT_ROOF -> cut(p, roof, Vec3.atCenterOf(roof).add(0, -0.43, 0));
            case CUT_FEET -> cut(p, feet, face(feet, dx, dz));
            case CUT_HEAD -> cut(p, head, face(head, dx, dz));
            case LOOK -> {
                if (++looks > 20) yield turn(p, "cannot see the next step");
                EnderGaze.avert(p);
                yield Outcome.RUNNING;
            }
            case SEAL -> seal(p);
            case TURN -> turn(p, "hard rock or fluid ahead");
            case CLIMB -> {
                detail = "stepping up to " + feet.toShortString();
                child = new Walk(feet, 0.3);
                yield Outcome.RUNNING;
            }
        };
    }

    private Outcome cut(EntityPlayerMPFake p, BlockPos pos, Vec3 point) {
        var state = p.level().getBlockState(pos);
        if (hauling && !naturalBank(state) || !Excavate.breachable(state) || Excavate.masonry(state)
                || !Excavate.soil(state) && !Excavate.loose(state) && !Excavate.brush(state) && Excavate.pick(p, state) < 0)
            return turn(p, "cannot cut " + BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
        opened.add(pos.immutable());
        detail = "cutting a step: " + BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath() + " at " + pos.toShortString();
        child = hauling ? Excavate.haul(claims, pos, state, point) : Excavate.breach(claims, pos, state, point);
        return Outcome.RUNNING;
    }

    /** A fluid face showing next to a cell this tread opened. */
    private boolean hazard(EntityPlayerMPFake p) {
        var level = p.level();
        for (var cell : opened) {
            if (!level.getBlockState(cell).getFluidState().isEmpty()) {
                sealing = cell;
                return true;
            }
            if (!level.getBlockState(cell).isAir()) continue;
            for (var side : Direction.values()) {
                var next = cell.relative(side);
                if (opened.contains(next) || next.equals(p.blockPosition()) || next.equals(p.blockPosition().above())) continue;
                var point = Vec3.atCenterOf(next).subtract(side.getUnitVec3().scale(0.45));
                var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(next)) continue;
                if (DescentPlan.fluid(StrongholdDescent.classify(level.getBlockState(next)))) {
                    sealing = cell;
                    return true;
                }
            }
        }
        return false;
    }

    private Outcome seal(EntityPlayerMPFake p) {
        String stone = Progression.count(p, Items.COBBLESTONE) > 0 ? "cobblestone"
                : Progression.count(p, Items.COBBLED_DEEPSLATE) > 0 ? "cobbled_deepslate" : null;
        var cell = sealing;
        opened.clear();
        if (stone == null || cell == null || !p.level().getBlockState(cell).isAir()) return turn(p, "fluid ahead and nothing to seal it with");
        detail = "sealing a fluid at " + cell.toShortString();
        child = new Place(claims, stone, cell);
        return Outcome.RUNNING;
    }

    /** Try each side once, then give up: a climb that wanders is not a climb. */
    private Outcome turn(EntityPlayerMPFake p, String why) {
        opened.clear();
        // A surface walk only checked this heading. Let it survey any alternate face afresh.
        if (hauling || ++turns > 2) return fail("cannot climb the bank: " + why);
        // First a quarter turn clockwise, then the opposite side of the original heading.
        var next = turns == 1 ? new int[]{-dz, dx} : new int[]{-dx, -dz};
        dx = next[0];
        dz = next[1];
        detail = "turning the climb: " + why;
        return Outcome.RUNNING;
    }

    private Outcome fail(String why) {
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null && !child.yieldForRetreat(p)) return false;
        if (child != null) child.stop(p);
        child = null;
        opened.clear();
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        Survival.inputs(p).stopMovement();
    }
}
