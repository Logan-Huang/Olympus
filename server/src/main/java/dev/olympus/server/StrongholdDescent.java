package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.DescentPlan.Seen;
import dev.olympus.server.DescentPlan.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A square spiral stair dug down over the point where an eye of ender sank, until stronghold masonry shows and
 * the stair opens into it. Every cell is classified only from what the digger sees: the next cell's face, the
 * faces exposed around each opened cell and the floor through the opening. Fluids touching an opening are
 * sealed with carried stone and the stair turns away. It never steps down more than three blocks.
 */
final class StrongholdDescent implements Skill {
    private static final int RUN = 4;
    private final double targetX, targetZ;
    private final Claims claims;
    private int dx, dz;
    private Skill child;
    private Step pending;
    private boolean breach, inside, cavity;
    private int treads, turns, seals, looks, ticks, dropTicks, cuts, peeks, centers, caveWalks;
    private Skill centering, cave, retreat;
    private int drift, drifts, retreatIndex, retreatLeft, lastDriftDepth, firstBlockedY;
    private static final int DRIFT = 10;
    private BlockPos caveFrom;
    private EdgePeek.Seen peeked;
    private BlockPos dropFrom, sealing;
    private final Set<BlockPos> opened = new HashSet<>();
    private final List<BlockPos> trail = new ArrayList<>();
    private String detail = "starting a stair down";
    private String found;
    private String seen = "";

    StrongholdDescent(Claims claims, int dx, int dz, double targetX, double targetZ) {
        if (Math.abs(dx) + Math.abs(dz) != 1) throw new IllegalArgumentException("Expected a cardinal heading");
        this.claims = claims;
        this.targetX = targetX;
        this.targetZ = targetZ;
        this.dx = dx;
        this.dz = dz;
    }

    List<BlockPos> trail() { return List.copyOf(trail); }
    int treads() { return treads; }
    String found() { return found; }

    static Seen classify(BlockState state) {
        if (state.isAir()) return Seen.AIR;
        if (state.is(Blocks.LAVA)) return Seen.LAVA;
        if (!state.getFluidState().isEmpty()) return Seen.WATER;
        if (Excavate.masonry(state) || state.is(Blocks.END_PORTAL_FRAME) || state.is(Blocks.OAK_DOOR)
                || state.is(Blocks.IRON_DOOR) || state.is(Blocks.SPAWNER) || state.is(Blocks.BOOKSHELF)) return Seen.BRICK;
        if (state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return Seen.AIR;
        if (Excavate.soil(state) || Excavate.loose(state)) return Seen.SOFT;
        if (Excavate.breachable(state)) return Seen.ROCK;
        return Seen.HARD;
    }

    /** What the digger sees at a cell: its own face, or that the line of sight passes through it. */
    static Seen look(EntityPlayerMPFake p, BlockPos pos, Vec3 point) {
        var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null) return Seen.UNSEEN;
        if (hit.getType() == HitResult.Type.MISS) return Seen.AIR;
        if (hit.getBlockPos().equals(pos)) return classify(p.level().getBlockState(pos));
        // The ray stopped short. A non-colliding outline (grass, a torch) does not hide an open cell.
        var stop = p.level().getBlockState(hit.getBlockPos());
        if (hit.getLocation().distanceToSqr(point) < 0.36 && classify(stop) == Seen.AIR) return Seen.AIR;
        return Seen.UNSEEN;
    }

    static Vec3 near(BlockPos pos, Vec3 eye) {
        // Aim just inside the face nearest the eye, so a solid cell is hit on its visible side.
        var center = Vec3.atCenterOf(pos);
        var d = eye.subtract(center);
        double ax = Math.abs(d.x), ay = Math.abs(d.y), az = Math.abs(d.z);
        if (ay >= ax && ay >= az) return center.add(0, Math.signum(d.y) * 0.43, 0);
        if (ax >= az) return center.add(Math.signum(d.x) * 0.43, 0, 0);
        return center.add(0, 0, Math.signum(d.z) * 0.43);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 16000) return fail("the stair took too long");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            var done = child;
            child = null;
            if (done == centering) {
                centering = null;
                return Outcome.RUNNING;
            }
            if (done == retreat) {
                retreat = null;
                if (result != Outcome.SUCCESS) return fail("blocked on every side and could not step back up the stair: " + done.detail());
                // One tread at a time, each a single step up onto a block the stair already stood on.
                if (--retreatLeft > 0 && retreatIndex > 0) {
                    retreatIndex--;
                    retreat = new Nudge(trail.get(retreatIndex));
                    child = retreat;
                    return Outcome.RUNNING;
                }
                opened.clear();
                // The old tail is below the new branch. It is no longer a route back up.
                trail.subList(retreatIndex + 1, trail.size()).clear();
                turns = 0;
                drift = DRIFT;
                lastDriftDepth = p.getBlockY();
                Olympus.LOG.info("event=stronghold stage=drift agent={} from={} heading={},{} drifts={}", p.getScoreboardName(),
                        p.blockPosition().toShortString(), dx, dz, drifts);
                return Outcome.RUNNING;
            }
            if (done == cave) {
                cave = null;
                if (result == Outcome.SUCCESS || p.getBlockY() < caveFrom.getY()) {
                    opened.clear();
                    turns = 0;
                    trail.add(p.blockPosition().immutable());
                    Olympus.LOG.info("event=stronghold stage=cave agent={} from={} to={} outcome={}", p.getScoreboardName(),
                            caveFrom.toShortString(), p.blockPosition().toShortString(), result);
                    return Outcome.RUNNING;
                }
                return blocked(p, "no way down the cave: " + done.detail());
            }
            if (result == Outcome.FAILED) {
                if (done instanceof Place) {
                    seals++;
                    return turn(p, "could not seal: " + done.detail());
                }
                if (done instanceof Walk) return turn(p, "step refused: " + done.detail());
                if (++cuts > 6) return fail("cannot cut the stair: " + done.detail());
                return turn(p, done.detail());
            }
            if (done instanceof Excavate) cuts = 0;
            if (done instanceof EdgePeek peek) {
                peeked = peek.seen();
                Olympus.LOG.info("event=stronghold stage=peek agent={} at={} drop={} landing={}", p.getScoreboardName(),
                        p.blockPosition().toShortString(), peeked.drop(), peeked.landing() < 0 ? "UNSEEN" : Seen.values()[peeked.landing()]);
                return Outcome.RUNNING;
            }
            if (done instanceof Walk) return stepped(p);
            if (done instanceof Place) {
                seals++;
                return turn(p, "sealed a fluid at " + (sealing == null ? "?" : sealing.toShortString()));
            }
            return Outcome.RUNNING;
        }
        if (dropFrom != null) return dropping(p);
        if (!p.onGround() || p.isInLiquid()) return Outcome.RUNNING;
        if (p.getBlockY() <= p.level().getMinY() + 6) return fail("reached bedrock without finding the stronghold");
        if (p.getHealth() <= 8) return fail("too hurt to keep digging");
        if (Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0) return fail("need a pickaxe to dig down");
        var here = p.blockPosition();
        // Cut from the middle of the tread: off-centre, the body overhangs the cells to be cut.
        if (Math.hypot(p.getX() - here.getX() - 0.5, p.getZ() - here.getZ() - 0.5) > 0.22 && centers < 40) {
            centers++;
            centering = new Walk(here, 0.12);
            child = centering;
            return Outcome.RUNNING;
        }
        var ahead = here.offset(dx, 0, dz);
        var top = ahead.above();
        var low = ahead.below();
        var floor = low.below();
        // A turn at a flooded landing can point straight back up the stair. Cutting the
        // "ahead" block there destroys our last dry exit before the drift can begin.
        if (trail.size() >= 2 && trail.get(trail.size() - 2).below().equals(ahead))
            return drift > 0 ? driftTurn(p, "keep the previous tread") : turn(p, "keep the previous tread");
        if (drift > 0) return drift(p, here, ahead, top);
        for (var cell : List.of(top, ahead, low, floor))
            if (!Protection.permits(p, cell) || claims.building(cell) || claims.inYard(cell)) return turn(p, "protected ground");
        var eye = p.getEyePosition();
        Seen sTop = look(p, top, near(top, eye)), sMid = look(p, ahead, near(ahead, eye)), sLow = look(p, low, near(low, eye));
        Seen sFloor = sLow == Seen.AIR ? look(p, floor, Vec3.atCenterOf(floor).add(0, 0.43, 0)) : Seen.UNSEEN;
        int drop = -1;
        Seen landing = Seen.UNSEEN;
        if (sFloor == Seen.AIR) {
            var seenDrop = drop(p, low);
            if (seenDrop[0] < 0 && peeked != null && peeked.low().equals(low)) seenDrop = new int[]{peeked.drop(), peeked.landing()};
            drop = seenDrop[0];
            landing = seenDrop[1] < 0 ? Seen.UNSEEN : Seen.values()[seenDrop[1]];
            if (drop < 0 && (peeked == null || !peeked.low().equals(low)) && peeks < 8) {
                // The tread hides the bottom of the opening from the middle of the block: sneak to the edge and look down.
                peeks++;
                detail = "looking over the edge into the opening";
                child = new EdgePeek(here, dx, dz, low);
                return Outcome.RUNNING;
            }
        }
        boolean hazard = hazard(p);
        var step = DescentPlan.next(sTop, sMid, sLow, sFloor, drop, landing, hazard, breach);
        seen = "top=" + sTop + " mid=" + sMid + " low=" + sLow + " floor=" + sFloor + " drop=" + drop + " landing=" + landing;
        if (step != pending) looks = 0;
        pending = step;
        switch (step) {
            case ARRIVED -> {
                breach = true;
                found = "masonry beside the stair at " + here.toShortString();
                Olympus.LOG.info("event=stronghold stage=masonry agent={} at={} treads={}", p.getScoreboardName(), here.toShortString(), treads);
                detail = "stronghold masonry in sight; breaking in";
                return Outcome.RUNNING;
            }
            case MINE_TOP -> { return cut(p, top, near(top, eye)); }
            case MINE_MID -> { return cut(p, ahead, near(ahead, eye)); }
            case MINE_LOW -> { return cut(p, low, Vec3.atCenterOf(low).add(0, 0.43, 0)); }
            case LOOK -> {
                if (++looks > 20) return turn(p, "cannot see the next tread");
                EnderGaze.avert(p);
                return Outcome.RUNNING;
            }
            case SEAL -> { return seal(p); }
            case TURN -> { return turn(p, "blocked or fluid ahead"); }
            case STEP -> {
                detail = "stepping down to " + low.toShortString();
                // Only a tread into space that was already open counts as being inside, not one cut through a roof.
                cavity = opened.isEmpty();
                child = new Walk(low, 0.18);
                return Outcome.RUNNING;
            }
            case DROP -> {
                if (!breach) return turn(p, "an open shaft below, not the stronghold");
                dropFrom = here;
                dropTicks = 0;
                detail = "dropping " + drop + " into the stronghold";
                Olympus.LOG.info("event=stronghold stage=drop agent={} from={} drop={}", p.getScoreboardName(), here.toShortString(), drop);
                return Outcome.RUNNING;
            }
        }
        return Outcome.RUNNING;
    }

    /**
     * How far the open column under {@code low} falls before a floor, read with rays aimed at the far side of the
     * column so the digger's own tread does not hide it. Returns {drop, landing ordinal}; {-1, -1} if no ray reached
     * the column, {7, AIR} if the column was seen open six blocks down.
     */
    private int[] drop(EntityPlayerMPFake p, BlockPos low) {
        var level = p.level();
        int clearTo = 0;
        for (int depth = 1; depth <= 7; depth++) {
            var cell = low.below(depth);
            // Just under the top face, at the far side: a solid cell is hit on top, an open one is passed through.
            var point = Vec3.atBottomCenterOf(cell).add(dx * 0.42, 0.98, dz * 0.42);
            var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null) break;
            if (hit.getType() == HitResult.Type.MISS) {
                clearTo = depth;
                continue;
            }
            var at = hit.getBlockPos();
            if (at.getX() != low.getX() || at.getZ() != low.getZ()) break;
            // The first solid top face in the column is the landing; the drop counts the open cells above it.
            if (hit.getDirection() == Direction.UP) return new int[]{low.getY() - at.getY() - 1, classify(level.getBlockState(at)).ordinal()};
            break;
        }
        return clearTo >= 6 ? new int[]{7, Seen.AIR.ordinal()} : new int[]{-1, -1};
    }

    private Outcome cut(EntityPlayerMPFake p, BlockPos pos, Vec3 point) {
        var state = p.level().getBlockState(pos);
        if (!Excavate.breachable(state) || !Excavate.soil(state) && !Excavate.loose(state) && !Excavate.brush(state)
                && Excavate.pick(p, state) < 0)
            return turn(p, "cannot cut " + BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
        if (Excavate.masonry(state) && !breach) breach = true;
        opened.add(pos.immutable());
        detail = "digging down: " + BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath() + " at " + pos.toShortString();
        child = Excavate.breach(claims, pos, state, point);
        return Outcome.RUNNING;
    }

    /** A fluid face showing next to a cell this step opened. Masonry showing there means the stronghold. */
    private boolean hazard(EntityPlayerMPFake p) {
        var level = p.level();
        for (var cell : opened) {
            if (!level.getBlockState(cell).isAir() && level.getBlockState(cell).getFluidState().isEmpty()) continue;
            if (!level.getBlockState(cell).getFluidState().isEmpty()) {
                sealing = cell;
                return true;
            }
            for (var side : Direction.values()) {
                var next = cell.relative(side);
                if (opened.contains(next) || next.equals(p.blockPosition()) || next.equals(p.blockPosition().above())) continue;
                var point = Vec3.atCenterOf(next).subtract(side.getUnitVec3().scale(0.45));
                var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(next)) continue;
                var seen = classify(level.getBlockState(next));
                if (DescentPlan.fluid(seen)) {
                    sealing = cell;
                    Olympus.LOG.info("event=stronghold stage=hazard agent={} fluid={} at={} opening={}", p.getScoreboardName(),
                            seen, next.toShortString(), cell.toShortString());
                    return true;
                }
                if (seen == Seen.BRICK && !breach) {
                    breach = true;
                    found = "masonry at " + next.toShortString();
                    Olympus.LOG.info("event=stronghold stage=masonry agent={} at={} treads={}", p.getScoreboardName(),
                            next.toShortString(), treads);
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

    private Outcome turn(EntityPlayerMPFake p, String why) {
        opened.clear();
        if (++turns > 4) return blocked(p, why);
        var next = DescentPlan.turn(dx, dz);
        dx = next[0];
        dz = next[1];
        detail = "turning the stair: " + why;
        Olympus.LOG.info("event=stronghold stage=turn agent={} at={} heading={},{} seen=\"{}\" reason=\"{}\"", p.getScoreboardName(),
                p.blockPosition().toShortString(), dx, dz, seen, why);
        return Outcome.RUNNING;
    }

    /** One level step of a drift that moves the stair sideways, away from water or a drop under it. */
    private Outcome drift(EntityPlayerMPFake p, BlockPos here, BlockPos ahead, BlockPos top) {
        var eye = p.getEyePosition();
        var floor = ahead.below();
        for (var cell : List.of(top, ahead, floor))
            if (!Protection.permits(p, cell) || claims.building(cell) || claims.inYard(cell)) return driftTurn(p, "protected ground");
        Seen sTop = look(p, top, near(top, eye)), sMid = look(p, ahead, near(ahead, eye));
        Seen sFloor = sMid == Seen.AIR ? look(p, floor, Vec3.atCenterOf(floor).add(0, 0.43, 0)) : Seen.UNSEEN;
        var step = DescentPlan.level(sTop, sMid, sFloor, hazard(p));
        seen = "drift top=" + sTop + " mid=" + sMid + " floor=" + sFloor;
        if (step != pending) looks = 0;
        pending = step;
        return switch (step) {
            case ARRIVED -> {
                // Masonry beside the drift: dig down here into it.
                breach = true;
                drift = 0;
                found = "masonry beside the drift at " + here.toShortString();
                Olympus.LOG.info("event=stronghold stage=masonry agent={} at={} treads={}", p.getScoreboardName(), here.toShortString(), treads);
                yield Outcome.RUNNING;
            }
            case MINE_TOP -> cut(p, top, near(top, eye));
            case MINE_MID -> cut(p, ahead, near(ahead, eye));
            case LOOK -> {
                if (++looks > 20) yield driftTurn(p, "cannot see the drift ahead");
                yield Outcome.RUNNING;
            }
            case SEAL -> seal(p);
            case STEP -> {
                detail = "drifting sideways, " + drift + " to go";
                child = new Walk(ahead, 0.18);
                yield Outcome.RUNNING;
            }
            default -> driftTurn(p, "water, a drop or hard rock ahead");
        };
    }

    private Outcome driftTurn(EntityPlayerMPFake p, String why) {
        opened.clear();
        if (++turns > 3) {
            drift = 0;
            turns = 0;
            return fail("blocked on every side: the drift found no way through: " + why);
        }
        var next = DescentPlan.turn(dx, dz);
        dx = next[0];
        dz = next[1];
        detail = "turning the drift: " + why;
        return Outcome.RUNNING;
    }

    /**
     * Every side refused. In a cave the stair can carry on from its floor: walk down to the lowest seen floor below
     * that the walker will route to, then dig on. Over water, step back up a few treads and drift sideways before
     * digging down again. Otherwise the stair is blocked.
     */
    private Outcome blocked(EntityPlayerMPFake p, String why) {
        var floor = caveWalks < 6 ? caveFloor(p) : null;
        if (floor == null) {
            if (drifts == 0) firstBlockedY = p.getBlockY();
            if (trail.size() < 4 || !DescentPlan.branch(drifts, firstBlockedY, p.getBlockY()))
                return fail("blocked on every side: " + why);
            drifts++;
            turns = 0;
            retreatIndex = trail.size() - 2;
            retreatLeft = 3;
            var tread = trail.get(trail.size() - 4);
            var first = trail.getFirst();
            var out = DescentPlan.cardinal(tread.getX() - first.getX() + 0.01 * dx, tread.getZ() - first.getZ() + 0.01 * dz);
            // Each later drift leaves the stair on the next side round.
            for (int i = 1; i < drifts; i++) out = DescentPlan.turn(out[0], out[1]);
            // After a circuit around the obstruction, head back toward the
            // intersection of the two actual flights instead of spiralling away.
            if (drifts > 4 && Math.hypot(targetX - tread.getX(), targetZ - tread.getZ()) >= RUN)
                out = DescentPlan.cardinal(targetX - tread.getX(), targetZ - tread.getZ());
            dx = out[0];
            dz = out[1];
            detail = "stepping back up the stair to drift away from " + why;
            retreat = new Nudge(trail.get(retreatIndex));
            child = retreat;
            return Outcome.RUNNING;
        }
        caveWalks++;
        turns = 0;
        caveFrom = p.blockPosition().immutable();
        detail = "walking down into a cave toward " + floor.toShortString();
        cave = new Walk(floor, 1.2);
        child = cave;
        return Outcome.RUNNING;
    }

    /** The lowest standable floor seen in a downward fan of eye rays, two to sixteen blocks below the feet. */
    private BlockPos caveFloor(EntityPlayerMPFake p) {
        var eye = p.getEyePosition();
        var here = p.blockPosition();
        BlockPos best = null;
        for (int pitch = 25; pitch <= 85; pitch += 12)
            for (int yaw = 0; yaw < 360; yaw += 15) {
                var to = eye.add(Vec3.directionFromRotation(pitch, yaw).scale(Sight.RANGE));
                var hit = Sight.ray(p, to, Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) continue;
                var feet = hit.getBlockPos().above();
                int below = here.getY() - feet.getY();
                if (below < 2 || below > 16 || !DescentPlan.solid(classify(p.level().getBlockState(hit.getBlockPos())))) continue;
                if (!Protection.permits(p, feet) || claims.building(feet) || claims.inYard(feet)) continue;
                // Headroom: both cells above the floor are seen open.
                var head = Sight.ray(p, Vec3.atCenterOf(feet.above()), Sight.RANGE, ClipContext.Fluid.ANY);
                if (head == null || head.getType() != HitResult.Type.MISS || !p.level().getBlockState(feet).getFluidState().isEmpty()) continue;
                if (best == null || feet.getY() < best.getY()
                        || feet.getY() == best.getY() && feet.distSqr(here) < best.distSqr(here)) best = feet.immutable();
            }
        return best;
    }

    private Outcome stepped(EntityPlayerMPFake p) {
        opened.clear();
        turns = 0;
        if (drift > 0) {
            drift--;
            trail.add(p.blockPosition().immutable());
            return Outcome.RUNNING;
        }
        treads++;
        trail.add(p.blockPosition().immutable());
        if (breach && cavity && Excavate.masonry(p.level().getBlockState(p.blockPosition().below()))) return entered(p);
        if (DescentPlan.turnAfter(treads, RUN)) {
            var next = DescentPlan.turn(dx, dz);
            // Once we are a full spiral below an obstruction, bend back toward
            // the measured site. Never reverse into the supporting tread.
            if (drifts > 0 && lastDriftDepth - p.getBlockY() >= RUN * 4) {
                var here = p.blockPosition();
                double x = targetX - here.getX(), z = targetZ - here.getZ();
                if (Math.max(Math.abs(x), Math.abs(z)) > RUN) {
                    var back = DescentPlan.cardinal(x, z);
                    if (back[0] != -dx || back[1] != -dz) next = back;
                }
            }
            dx = next[0];
            dz = next[1];
        }
        detail = "digging down, " + treads + " treads at y " + p.getBlockY();
        return Outcome.RUNNING;
    }

    /** Walk off the tread into a short, seen opening and land on the stronghold floor. */
    private Outcome dropping(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        if (++dropTicks > 60) {
            input.stopMovement();
            dropFrom = null;
            return fail("did not land in the opening");
        }
        if (p.onGround() && p.getBlockY() < dropFrom.getY()) {
            input.stopMovement();
            dropFrom = null;
            trail.add(p.blockPosition().immutable());
            return entered(p);
        }
        if (!p.onGround()) {
            input.stopMovement();
            return Outcome.RUNNING;
        }
        var goal = Vec3.atBottomCenterOf(dropFrom.offset(dx, 0, dz));
        input.lookAt(new Vec3(goal.x, p.getEyeY(), goal.z));
        input.setForward(0.35f);
        return Outcome.RUNNING;
    }

    private Outcome entered(EntityPlayerMPFake p) {
        inside = true;
        detail = "inside the stronghold at " + p.blockPosition().toShortString() + " after " + treads + " treads";
        Olympus.LOG.info("event=stronghold stage=inside agent={} at={} treads={} seals={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), treads, seals);
        return Outcome.SUCCESS;
    }

    boolean inside() { return inside; }

    private Outcome fail(String why) {
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    /**
     * Sneak out to the edge of the tread until the body overhangs the opening, look straight down the open column,
     * then sneak back to the middle. Sneaking keeps the feet on the block the whole time, as in vanilla.
     */
    static final class EdgePeek implements Skill {
        record Seen(BlockPos low, int drop, int landing) {}

        private final BlockPos from, low;
        private final int dx, dz;
        private int ticks;
        private boolean back;
        private Seen seen;

        EdgePeek(BlockPos from, int dx, int dz, BlockPos low) {
            this.from = from.immutable();
            this.dx = dx;
            this.dz = dz;
            this.low = low.immutable();
        }

        Seen seen() { return seen == null ? new Seen(low, -1, -1) : seen; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var input = Survival.inputs(p);
            input.setSneaking(true);
            var center = Vec3.atBottomCenterOf(from);
            double out = (p.getX() - center.x) * dx + (p.getZ() - center.z) * dz;
            if (++ticks > 120 || p.isInLiquid() || !p.onGround() && p.getY() < from.getY() - 0.2) {
                input.stopMovement();
                input.setSneaking(false);
                return Outcome.FAILED;
            }
            if (!back) {
                if (out >= 0.68 || ticks > 50) {
                    input.stopMovement();
                    seen = look(p);
                    back = true;
                    return Outcome.RUNNING;
                }
                EndMove.steer(p, new Vec3(dx, 0, dz), 0.3f);
                return Outcome.RUNNING;
            }
            var home = center.subtract(p.position());
            if (Math.hypot(home.x, home.z) <= 0.15) {
                input.stopMovement();
                input.setSneaking(false);
                return Outcome.SUCCESS;
            }
            EndMove.steer(p, home, (float) Math.min(0.3, Math.hypot(home.x, home.z) * 2));
            return Outcome.RUNNING;
        }

        /** Rays straight down from the eye, now over the opening: the first top face in the column is the landing. */
        private Seen look(EntityPlayerMPFake p) {
            var eye = p.getEyePosition();
            if (BlockPos.containing(eye.x, low.getY(), eye.z).getX() != low.getX()
                    || BlockPos.containing(eye.x, low.getY(), eye.z).getZ() != low.getZ()) return new Seen(low, -1, -1);
            var hit = Sight.ray(p, new Vec3(eye.x, low.getY() - 7.5, eye.z), Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null) return new Seen(low, -1, -1);
            if (hit.getType() == HitResult.Type.MISS) return new Seen(low, 7, DescentPlan.Seen.AIR.ordinal());
            var at = hit.getBlockPos();
            if (at.getX() != low.getX() || at.getZ() != low.getZ() || hit.getDirection() != Direction.UP || at.getY() >= low.getY())
                return new Seen(low, -1, -1);
            return new Seen(low, low.getY() - at.getY() - 1, classify(p.level().getBlockState(at)).ordinal());
        }

        @Override public String detail() { return "looking over the edge"; }

        @Override public void stop(EntityPlayerMPFake p) {
            Survival.inputs(p).stopMovement();
            Survival.inputs(p).setSneaking(false);
        }
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (dropFrom != null || child != null && !child.yieldForRetreat(p)) return false;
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
