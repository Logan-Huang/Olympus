package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * Explore a stronghold by sight until its portal room shows: walk to the nearest seen floor that is not yet
 * near anywhere walked, open closed wooden doors and press the buttons of iron doors on the way. Succeeds once
 * the frames of an End portal ring are seen from close by.
 */
final class StrongholdExplore implements Skill {
    private static final int RAYS = 24;
    private final Claims claims;
    private final StrongholdView view;
    private final int limit;
    private final Set<Long> walked = new HashSet<>();
    private final Set<BlockPos> failed = new HashSet<>();
    private final Set<BlockPos> pressed = new HashSet<>();
    private final Set<BlockPos> crossed = new HashSet<>();
    private final Set<BlockPos> approached = new HashSet<>();
    private final Set<BlockPos> viewpoints = new HashSet<>();
    private Skill child;
    private BlockPos goal;
    private int ticks, legs, idle, dwell, nudges;
    private boolean approaching;
    private Vec3 legFrom;
    private String detail = "looking around the stronghold";

    StrongholdExplore(Claims claims, StrongholdView view, int limit) {
        this.claims = claims;
        this.view = view;
        this.limit = limit;
    }

    // The top step or a door jamb can share a four-block cell with an explored corridor.
    private static long coarse(BlockPos pos) { return BlockPos.asLong(pos.getX() >> 1, pos.getY(), pos.getZ() >> 1); }

    int walkedCells() { return walked.size(); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > limit) return fail("explored " + walked.size() + " areas over " + legs + " legs; no portal room yet");
        if (p.level() != p.level().getServer().overworld()) return fail("left the Overworld");
        walked.add(coarse(p.blockPosition()));
        view.scan(p, RAYS);
        if (!view.frames.isEmpty() && ticks % 5 == 0)
            // Look straight at every slot where the rest of the ring could be. Bounded: 12 candidate rings.
            for (var cell : view.unseenSlots()) view.look(p, cell);
        var center = view.frameCenter();
        if (center != null) {
            if (view.ring() != null) {
                stopChild(p);
                detail = "found the End portal room";
                Olympus.LOG.info("event=stronghold stage=portal agent={} at={} frames={} legs={} areas={} viewpoints={} ticks={}",
                        p.getScoreboardName(), center.toShortString(), view.frames.size(), legs, walked.size(), viewpoints.size(), ticks);
                return Outcome.SUCCESS;
            }
        }
        if (doors(p)) return Outcome.RUNNING;
        if (child != null) {
            // A sighted ring takes over from wandering.
            if (center != null && !approaching && (goal == null || goal.distSqr(center) > 64)) stopChild(p);
            else {
                var result = child.tick(p);
                if (result == Outcome.RUNNING) return result;
                child.stop(p);
                var done = child;
                child = null;
                if (result == Outcome.FAILED && done instanceof Walk && goal != null) {
                    failed.add(goal);
                    Olympus.LOG.info("event=stronghold stage=leg agent={} goal={} outcome=failed reason=\"{}\"", p.getScoreboardName(),
                            goal.toShortString(), done.detail());
                    // Pinned on an edge: step onto a clear floor cell before the next leg.
                    if (legFrom != null && legFrom.distanceTo(p.position()) < 1 && nudges < 8) {
                        var nudge = Nudge.unstick(p, view);
                        if (nudge != null) {
                            nudges++;
                            child = nudge;
                            return Outcome.RUNNING;
                        }
                    }
                }
                if (done instanceof Nudge) return Outcome.RUNNING;
                if (result == Outcome.SUCCESS && center == null && goal != null) walked.add(coarse(goal));
                if (result == Outcome.SUCCESS && center != null && goal != null && goal.distSqr(center) > 36)
                    walked.add(coarse(goal));
                else if (result == Outcome.SUCCESS && center != null && goal != null) {
                    // Stand and look from this side of the ring before moving on.
                    viewpoints.add(goal);
                    dwell = 0;
                }
            }
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (center != null && goal != null && viewpoints.contains(goal) && ++dwell < 20) {
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        goal = center != null ? approach(p, center) : frontier(p);
        approaching = center != null;
        // A frame can be visible through a doorway well before a single floor beside it is.
        if (goal == null && center != null) goal = advance(p.blockPosition(), center);
        if (goal == null && center == null) goal = inspectDoor(p);
        if (goal == null) {
            if (center != null && ++idle > 60)
                return fail("saw only " + view.frames.size() + " of 12 frames from " + viewpoints.size() + " places by the ring");
            if (center == null && ++idle > 100) return fail("no unexplored floor in sight after " + legs + " legs, "
                    + view.floors.size() + " floors, " + view.doors.size() + " doors, "
                    + view.buttons.size() + " buttons, " + pressed.size() + " opened, " + view.frames.size() + " frames");
            detail = "looking for a way on";
            return Outcome.RUNNING;
        }
        idle = 0;
        legs++;
        if (center != null)
            Olympus.LOG.info("event=stronghold stage=approach agent={} goal={} center={} frames={} candidates={} viewpoints={}",
                    p.getScoreboardName(), goal.toShortString(), center.toShortString(), view.frames.size(), view.centers().size(),
                    viewpoints.size());
        detail = center != null ? "walking to the portal frames" : "exploring the stronghold toward " + goal.toShortString();
        child = new Walk(goal, center != null && goal.distSqr(center) <= 36 ? 1.25 : 0.75);
        legFrom = p.position();
        return Outcome.RUNNING;
    }

    /** Approach along witnessed corridor floors outside the ring, including a step around a jamb. */
    private BlockPos advance(BlockPos here, BlockPos center) {
        BlockPos best = null;
        double score = Double.MAX_VALUE;
        double radius = Math.sqrt(here.distSqr(center)) + 3;
        for (var feet : view.floors) {
            var distance = feet.distSqr(center);
            if (distance <= 36 || distance > radius * radius || failed.contains(feet)
                    || walked.contains(coarse(feet)) || view.nearLava(feet) || claims.building(feet)) continue;
            double cost = distance + 0.3 * here.distSqr(feet) + 3 * Math.abs(feet.getY() - here.getY());
            if (cost < score) {
                score = cost;
                best = feet;
            }
        }
        return best;
    }

    /** The nearest seen floor beside the frames, never over the opening. */
    private BlockPos approach(EntityPlayerMPFake p, BlockPos center) {
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (var feet : view.floors) {
            if (failed.contains(feet) || view.nearLava(feet) || Math.abs(feet.getX() - center.getX()) <= 1
                    && Math.abs(feet.getZ() - center.getZ()) <= 1) continue;
            double toRing = feet.distSqr(center);
            if (toRing > 36 || toRing < 4) continue;
            // A new side of the ring: never within three blocks of a place already looked from.
            boolean seen = false;
            for (var point : viewpoints) seen |= point.distSqr(feet) < 9;
            if (seen) continue;
            // Standing level with the frames or above them sees across the ring.
            double cost = p.blockPosition().distSqr(feet) - (feet.getY() > center.getY() ? 12 : 0);
            if (cost < nearest) {
                nearest = cost;
                best = feet;
            }
        }
        return best;
    }

    /** The nearest seen floor whose area has not been walked, preferring a level route. */
    private BlockPos frontier(EntityPlayerMPFake p) {
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        var here = p.blockPosition();
        for (var feet : view.floors) {
            if (failed.contains(feet) || walked.contains(coarse(feet)) || view.nearLava(feet)) continue;
            double d = here.distSqr(feet);
            if (d > 40 * 40 || d < 3) continue;
            double cost = d + 5 * Math.abs(feet.getY() - here.getY());
            if (view.spawner != null && view.spawner.distSqr(feet) <= 36) cost *= 0.15;
            if (cost < nearest) {
                nearest = cost;
                best = feet;
            }
        }
        return best;
    }

    /** A door may have been glimpsed at the end of a hallway, outside interaction range. */
    private BlockPos inspectDoor(EntityPlayerMPFake p) {
        for (var door : view.doors) {
            if (crossed.contains(door) || door.distSqr(p.blockPosition()) > 40 * 40) continue;
            for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var near = door.relative(direction);
                if (view.floors.contains(near) && !view.nearLava(near) && !failed.contains(near)
                        && approached.add(near)) return near;
            }
        }
        return null;
    }

    /** A button or a door is much thinner than its cell. Aim inside its seen outline. */
    private static net.minecraft.world.phys.BlockHitResult aim(EntityPlayerMPFake p, BlockPos pos) {
        var shape = p.level().getBlockState(pos).getShape(p.level(), pos);
        return shape.isEmpty() ? null : Sight.aim(p, pos, shape.bounds().move(pos).getCenter());
    }

    /** Check the far landing by sight after the door actually opens. */
    private void through(EntityPlayerMPFake p, BlockPos door) {
        var state = p.level().getBlockState(door);
        if (!(state.getBlock() instanceof DoorBlock) || !state.getValue(DoorBlock.OPEN)) return;
        var direction = state.getValue(DoorBlock.FACING);
        if (door.relative(direction).distSqr(p.blockPosition()) < door.relative(direction.getOpposite()).distSqr(p.blockPosition()))
            direction = direction.getOpposite();
        var far = door.relative(direction);
        view.look(p, far.below());
        if (!view.floors.contains(far) || view.nearLava(far) || claims.building(far)) return;
        crossed.add(door);
        goal = far;
        legFrom = p.position();
        child = new Walk(far, 0.6);
    }

    /** Open a closed wooden door, or press a button beside a closed iron door, that is seen and in reach. */
    private boolean doors(EntityPlayerMPFake p) {
        if (!p.onGround() || p.containerMenu != p.inventoryMenu) return false;
        for (var door : view.doors) {
            if (p.getEyePosition().distanceToSqr(Vec3.atCenterOf(door)) > 16) continue;
            var state = p.level().getBlockState(door);
            if (!(state.getBlock() instanceof DoorBlock) || state.getValue(DoorBlock.OPEN) || pressed.contains(door)) continue;
            if (state.is(Blocks.IRON_DOOR)) {
                for (var button : view.buttons) {
                    if (pressed.contains(button) || button.distManhattan(door) > 3) continue;
                    var b = p.level().getBlockState(button);
                    if (!(b.getBlock() instanceof ButtonBlock) || b.getValue(ButtonBlock.POWERED)) continue;
                    var hit = aim(p, button);
                    if (hit == null) continue;
                    stopChild(p);
                    UseBlock.click(p, hit);
                    pressed.add(button);
                    through(p, door);
                    Olympus.LOG.info("event=stronghold stage=button agent={} door={} button={}", p.getScoreboardName(),
                            door.toShortString(), button.toShortString());
                    return true;
                }
                continue;
            }
            for (var part : new BlockPos[]{door, door.above()}) {
                var hit = aim(p, part);
                if (hit == null) continue;
                stopChild(p);
                UseBlock.click(p, hit);
                pressed.add(door);
                through(p, door);
                Olympus.LOG.info("event=stronghold stage=door agent={} door={} open={}", p.getScoreboardName(),
                        door.toShortString(), p.level().getBlockState(door).getValue(DoorBlock.OPEN));
                return true;
            }
        }
        return false;
    }

    private void stopChild(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }

    private Outcome fail(String why) {
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null && !child.yieldForRetreat(p)) return false;
        stopChild(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) { stopChild(p); }
}
