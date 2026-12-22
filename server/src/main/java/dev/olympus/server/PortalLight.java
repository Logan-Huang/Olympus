package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Light an End portal the worker can see: count the frames that already hold eyes, refuse if the carried eyes
 * are too few, break a silverfish spawner in reach, then walk the planned stances and place an eye in every empty
 * frame. The portal counts as lit only when all nine portal blocks are seen. With {@code enter}, step off a
 * frame into it and finish on arrival in the End.
 */
final class PortalLight implements Skill {
    private enum Stage { SCAN, SPAWNER, PLAN, MOVE, FILL, CLIMB, VERIFY, ENTER, ARRIVE }

    private final Claims claims;
    private final StrongholdView view;
    private final boolean enter;
    private Stage stage = Stage.SCAN;
    private Skill child;
    private FramePlan.Ring ring;
    private List<FramePlan.Stance> plan = List.of();
    private int index, ticks, stageTicks, placed, already, replans, forward, explores, spawnerTries, nudges, climbs, approaches, refunds, scanLooks;
    private Vec3 walkFrom;
    private BlockPos climbFor, climbTo, walkedClimb;
    private int climbTries;
    private final java.util.Set<BlockPos> climbsTried = new HashSet<>();
    private final java.util.Map<BlockPos, int[]> hidden = new java.util.HashMap<>();
    private final Set<FramePlan.Cell> refused = new HashSet<>();
    private BlockPos step, walked;
    private final List<BlockPos> entries = new ArrayList<>();
    private final List<BlockPos> lookouts = new ArrayList<>();
    private int entry;
    private boolean entering, checkingFromAbove;
    private String detail = "looking for the portal frames";

    PortalLight(Claims claims, StrongholdView view, boolean enter) {
        this.claims = claims;
        this.view = view;
        this.enter = enter;
    }

    int placed() { return placed; }
    int already() { return already; }

    /** For {@link Tasks}: arriving in the End is this job's expected dimension change. */
    @Override public boolean crossed(EntityPlayerMPFake p) { return entering && p.level().dimension() == Level.END; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        stageTicks++;
        if (ticks > 20000) return fail(p, "portal work took too long");
        if (stage == Stage.ARRIVE || entering && p.level().dimension() == Level.END) return arrive(p);
        if (p.level().dimension() != Level.OVERWORLD) return fail(p, "End portals are lit in the Overworld");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            var done = child;
            child = null;
            if (stage == Stage.SCAN) stageTicks = 0;
            // The worker broke it itself, so it knows the spawner is gone.
            if (stage == Stage.SPAWNER && result == Outcome.SUCCESS) view.spawner = null;
            if (done instanceof Nudge) return Outcome.RUNNING;
            // Pinned on an edge such as a stair corner: step onto clear floor and try the same thing again.
            if (result == Outcome.FAILED && done instanceof Walk && walkFrom != null && walkFrom.distanceTo(p.position()) < 1
                    && nudges < 8 && stage != Stage.VERIFY) {
                var nudge = Nudge.unstick(p, view);
                if (nudge != null) {
                    nudges++;
                    child = nudge;
                    if (stage == Stage.ENTER) walked = null;
                    return Outcome.RUNNING;
                }
            }
            if (result == Outcome.FAILED) {
                if (stage == Stage.MOVE) {
                    refused.add(plan.get(index).feet());
                    if (++replans > 6) return fail(p, "cannot reach a stance by the frames: " + done.detail());
                    stage(Stage.PLAN);
                } else if (stage == Stage.SPAWNER) stage(ring == null ? Stage.SCAN : Stage.PLAN);
                else if (stage == Stage.ENTER) {
                    Olympus.LOG.info("event=end_portal stage=entry agent={} at={} outcome=failed reason=\"{}\"", p.getScoreboardName(),
                            step == null ? "?" : step.toShortString(), done.detail());
                    // A failed pillar leaves its blocks: the worker may stand higher now, so look again from here.
                    if (done instanceof Pillar) entries.clear();
                    step = null;
                    entry = done instanceof Pillar ? 0 : entry + 1;
                    if (done instanceof Pillar && ++climbs > 3) return fail(p, "could not climb onto the frames: " + done.detail());
                }
                else if (stage == Stage.SCAN && done instanceof StrongholdExplore && view.frames.isEmpty()) return fail(p, done.detail());
                else if (stage == Stage.CLIMB) {
                    // That side did not work out: climbsTried keeps it from being chosen again.
                    climbTo = null;
                    walkedClimb = null;
                }
            }
            return Outcome.RUNNING;
        }
        return switch (stage) {
            case SCAN -> scan(p);
            case SPAWNER -> spawner(p);
            case PLAN -> plan(p);
            case MOVE -> move(p);
            case FILL -> fill(p);
            case CLIMB -> climb(p);
            case VERIFY -> verify(p);
            case ENTER -> enter(p);
            case ARRIVE -> arrive(p);
        };
    }

    private void stage(Stage next) {
        stage = next;
        stageTicks = 0;
    }

    private Outcome scan(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        view.scan(p, 32);
        if (!view.frames.isEmpty() && stageTicks % 5 == 0) for (var cell : view.unseenSlots()) view.look(p, cell);
        var center = view.frameCenter();
        // A working silverfish spawner keeps the fight going around the frames; break it first.
        if (spawnerTries < 4 && view.spawner != null) {
            double reach = p.getEyePosition().distanceTo(Vec3.atCenterOf(view.spawner));
            if (reach <= 4.5) {
                spawnerTries++;
                stage(Stage.SPAWNER);
                return Outcome.RUNNING;
            }
            var near = nearSpawner(p);
            if (near != null && reach <= 20) {
                spawnerTries++;
                detail = "walking to the silverfish spawner";
                child = walk(p, near, 0.6);
                return Outcome.RUNNING;
            }
        }
        ring = view.ring();
        if (ring != null) {
            // Remembered frames may have changed: read every one again before counting.
            ring = refreshed(p);
            already = ring.filled();
            int eyes = Progression.count(p, Items.ENDER_EYE);
            int need = ring.empty().size();
            Olympus.LOG.info("event=end_portal stage=ring agent={} center={},{},{} filled={} empty={} eyes={}", p.getScoreboardName(),
                    ring.cx(), ring.y(), ring.cz(), already, need, eyes);
            if (need > eyes)
                return fail(p, "need " + (need - eyes) + " more eyes of ender: " + already + " of 12 frames hold eyes, carrying " + eyes);
            stage(Stage.PLAN);
            return Outcome.RUNNING;
        }
        // Out of sight of the frames inside a stronghold, or only some in view: explore toward the portal room.
        if (explores < 4 && stageTicks > 40 && (center != null ? stageTicks > 100 : view.masonry >= 20)) {
            explores++;
            detail = center == null ? "exploring the stronghold for the portal room" : "moving closer to the portal frames";
            child = new StrongholdExplore(claims, view, 12000);
            stageTicks = 0;
            return Outcome.RUNNING;
        }
        // Some frames in view but the walks toward them ran out: look over the ring from each side in turn.
        if (center != null && stageTicks > 100 && scanLooks < 4) {
            var lookout = lookout(p, center);
            if (lookout != null) {
                scanLooks++;
                lookouts.add(lookout);
                detail = "looking at the portal frames from another side";
                child = walk(p, lookout, 1.0);
                stageTicks = 0;
                return Outcome.RUNNING;
            }
        }
        if (stageTicks > 200)
            return fail(p, center == null ? "no End portal frames in sight; find the stronghold first"
                    : "saw only " + view.frames.size() + " of 12 frames");
        detail = "looking over the portal frames";
        return Outcome.RUNNING;
    }

    /** A seen, lava-free floor from which the spawner's center is in reach. */
    private BlockPos nearSpawner(EntityPlayerMPFake p) {
        BlockPos best = null;
        var target = Vec3.atCenterOf(view.spawner);
        for (var feet : view.floors) {
            if (view.nearLava(feet) || feet.equals(view.spawner) || feet.equals(view.spawner.above())) continue;
            if (new Vec3(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5).distanceTo(target) > 4.0) continue;
            if (best == null || p.blockPosition().distSqr(feet) < p.blockPosition().distSqr(best)) best = feet;
        }
        return best;
    }

    private Outcome spawner(EntityPlayerMPFake p) {
        var at = view.spawner;
        var state = at == null ? null : p.level().getBlockState(at);
        if (at == null || Sight.aim(p, at, Vec3.atCenterOf(at)) == null || Excavate.pick(p, state) < 0) {
            stage(ring == null ? Stage.SCAN : Stage.PLAN);
            return Outcome.RUNNING;
        }
        if (!state.is(Blocks.SPAWNER)) {
            // Seen gone (someone else broke it).
            view.spawner = null;
            stage(ring == null ? Stage.SCAN : Stage.PLAN);
            return Outcome.RUNNING;
        }
        detail = "breaking the silverfish spawner";
        Olympus.LOG.info("event=end_portal stage=spawner agent={} at={}", p.getScoreboardName(), at.toShortString());
        child = Excavate.breach(claims, at, state, Vec3.atCenterOf(at));
        return Outcome.RUNNING;
    }

    private Outcome plan(EntityPlayerMPFake p) {
        view.scan(p, 16);
        ring = refreshed(p);
        if (ring.empty().isEmpty()) {
            stage(Stage.VERIFY);
            return Outcome.RUNNING;
        }
        var cells = new HashSet<>(view.standable(ring));
        cells.removeAll(refused);
        var here = new FramePlan.Cell(p.getBlockX(), p.getBlockY(), p.getBlockZ());
        var stances = FramePlan.stances(ring, cells, here);
        if (stances == null) {
            if (stageTicks < 60) return Outcome.RUNNING;
            // Look over the floor around the ring from another side before giving up.
            var lookout = lookout(p);
            if (lookout != null && lookouts.size() - scanLooks < 4) {
                lookouts.add(lookout);
                detail = "looking for places to stand by the frames";
                child = walk(p, lookout, 1.0);
                stageTicks = 0;
                return Outcome.RUNNING;
            }
            return fail(p, "no seen place to stand within reach of every empty frame");
        }
        plan = stances;
        index = 0;
        Olympus.LOG.info("event=end_portal stage=plan agent={} stances={} empty={}", p.getScoreboardName(), plan.size(), ring.empty().size());
        stage(Stage.MOVE);
        return Outcome.RUNNING;
    }

    private Walk walk(EntityPlayerMPFake p, BlockPos to, double radius) {
        walkFrom = p.position();
        return new Walk(to, radius);
    }

    /** A seen, lava-free floor two to six blocks from the ring and away from earlier lookouts. */
    private BlockPos lookout(EntityPlayerMPFake p) {
        return lookout(p, new BlockPos(ring.cx(), ring.y(), ring.cz()));
    }

    private BlockPos lookout(EntityPlayerMPFake p, BlockPos center) {
        BlockPos best = null;
        for (var feet : view.floors) {
            double d = feet.distSqr(center);
            if (d < 4 || d > 36 || view.nearLava(feet) || Math.abs(feet.getX() - center.getX()) <= 1 && Math.abs(feet.getZ() - center.getZ()) <= 1)
                continue;
            boolean used = feet.distSqr(p.blockPosition()) < 9;
            for (var other : lookouts) used |= other.distSqr(feet) < 9;
            if (used) continue;
            if (best == null || p.blockPosition().distSqr(feet) < p.blockPosition().distSqr(best)) best = feet;
        }
        return best;
    }

    /** Re-read the frames this worker has seen, so eyes placed by anyone count. */
    private FramePlan.Ring refreshed(EntityPlayerMPFake p) {
        for (var frame : ring.frames()) view.look(p, new BlockPos(frame.x(), frame.y(), frame.z()));
        var again = view.ring();
        return again == null ? ring : again;
    }

    private Outcome move(EntityPlayerMPFake p) {
        if (index >= plan.size()) {
            stage(Stage.PLAN);
            return Outcome.RUNNING;
        }
        var feet = plan.get(index).feet();
        var pos = new BlockPos(feet.x(), feet.y(), feet.z());
        if (p.onGround() && p.blockPosition().equals(pos)) {
            stage(Stage.FILL);
            return Outcome.RUNNING;
        }
        detail = "walking to a stance by the frames";
        child = walk(p, pos, 0.35);
        return Outcome.RUNNING;
    }

    private Outcome fill(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        if (!p.onGround()) return Outcome.RUNNING;
        for (var frame : plan.get(index).frames()) {
            var pos = new BlockPos(frame.x(), frame.y(), frame.z());
            if (Boolean.TRUE.equals(view.frames.get(pos))) continue;
            var hit = aim(p, pos);
            if (hit == null) continue;
            var state = p.level().getBlockState(pos);
            if (!state.is(Blocks.END_PORTAL_FRAME)) return fail(p, "a portal frame is missing");
            if (state.getValue(EndPortalFrameBlock.HAS_EYE)) {
                view.frames.put(pos, true);
                continue;
            }
            int slot = -1;
            for (int i = 0; i < 36; i++)
                if (p.getInventory().getItem(i).is(Items.ENDER_EYE) && p.getInventory().getItem(i).getComponentsPatch().isEmpty()) {
                    slot = i;
                    break;
                }
            if (slot < 0) return fail(p, "ran out of eyes after placing " + placed);
            if (!Craft.select(p, slot)) return fail(p, "cannot hold an eye of ender");
            int before = Progression.count(p, Items.ENDER_EYE);
            UseBlock.click(p, hit);
            var after = p.level().getBlockState(pos);
            if (!after.is(Blocks.END_PORTAL_FRAME) || !after.getValue(EndPortalFrameBlock.HAS_EYE)
                    || Progression.count(p, Items.ENDER_EYE) != before - 1)
                return fail(p, "the frame at " + pos.toShortString() + " did not take the eye");
            placed++;
            view.frames.put(pos, true);
            detail = "placed " + placed + " eyes";
            Olympus.LOG.info("event=end_portal stage=eye agent={} frame={} placed={} from={}", p.getScoreboardName(),
                    pos.toShortString(), placed, p.blockPosition().toShortString());
            // One click per tick, as a player would.
            return Outcome.RUNNING;
        }
        // A frame this stance could not see stays empty: never plan from here again.
        for (var frame : plan.get(index).frames()) {
            if (!Boolean.TRUE.equals(view.frames.get(new BlockPos(frame.x(), frame.y(), frame.z())))) {
                refused.add(plan.get(index).feet());
                Olympus.LOG.info("event=end_portal stage=unseen agent={} frame={},{},{} from={}", p.getScoreboardName(),
                        frame.x(), frame.y(), frame.z(), p.blockPosition().toShortString());
                var stubborn = new BlockPos(frame.x(), frame.y(), frame.z());
                // A frame hidden from every floor stance shows its top from frame height: climb beside it.
                if ((++replans > 10 || ++hidden.computeIfAbsent(stubborn, k -> new int[1])[0] >= 3) && climbFor == null
                        && climbTries < 4 && Pillar.blocks(p) >= 1) {
                    climbFor = stubborn;
                    climbTo = null;
                    stage(Stage.CLIMB);
                    return Outcome.RUNNING;
                }
                if (replans > 10) return fail(p, "cannot see every empty frame from a reachable place");
                stage(Stage.PLAN);
                return Outcome.RUNNING;
            }
        }
        index++;
        stage(index < plan.size() ? Stage.MOVE : Stage.PLAN);
        return Outcome.RUNNING;
    }

    /**
     * Get level with the frame tops on the side of a frame no floor stance could see, then fill from there. Uses a seen
     * floor just outside the ring, as for entering, and up to three carried plain blocks.
     */
    private Outcome climb(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        if (climbTo == null) {
            var options = entries(p);
            options.sort(java.util.Comparator.comparingDouble(e -> e.distSqr(climbFor)));
            options.removeIf(e -> ring.y() + 1 - e.getY() > Pillar.blocks(p) || climbsTried.contains(e));
            if (options.isEmpty() || climbTries >= 4) return fail(p, "cannot see every empty frame from a reachable place");
            climbTo = options.getFirst();
            climbsTried.add(climbTo);
            climbTries++;
            Olympus.LOG.info("event=end_portal stage=climb agent={} for={} from={} rises={}", p.getScoreboardName(),
                    climbFor.toShortString(), climbTo.toShortString(), ring.y() + 1 - climbTo.getY());
        }
        boolean column = p.getBlockX() == climbTo.getX() && p.getBlockZ() == climbTo.getZ();
        if (column && Math.abs(p.getY() - (ring.y() + 1)) < 0.3) {
            // Level with the tops: plan this one place for every frame still empty.
            plan = List.of(new FramePlan.Stance(new FramePlan.Cell(p.getBlockX(), p.getBlockY(), p.getBlockZ()), ring.empty()));
            index = 0;
            climbFor = null;
            stage(Stage.FILL);
            return Outcome.RUNNING;
        }
        if (column && Math.abs(p.getY() - climbTo.getY()) < 0.3) {
            detail = "pillaring up beside the frames";
            child = new Pillar(climbTo, ring.y() + 1 - climbTo.getY());
            return Outcome.RUNNING;
        }
        if (stageTicks > 1200 || walkedClimb == climbTo) {
            // The walk ended elsewhere: try another side.
            climbTo = null;
            walkedClimb = null;
            return Outcome.RUNNING;
        }
        walkedClimb = climbTo;
        detail = "walking beside a hidden frame";
        child = walk(p, climbTo, 0.3);
        return Outcome.RUNNING;
    }

    /** A visible point on the frame in reach: the top first, then the sides that face the eyes. */
    private static BlockHitResult aim(EntityPlayerMPFake p, BlockPos pos) {
        var base = Vec3.atLowerCornerOf(pos);
        var points = new ArrayList<Vec3>(21);
        for (double a : new double[]{0.5, 0.2, 0.8}) for (double b : new double[]{0.5, 0.2, 0.8}) points.add(base.add(a, 0.80, b));
        for (double h : new double[]{0.5, 0.2, 0.7}) for (double a : new double[]{0.5, 0.2, 0.8}) {
            points.add(base.add(0.02, h, a));
            points.add(base.add(0.98, h, a));
            points.add(base.add(a, h, 0.02));
            points.add(base.add(a, h, 0.98));
        }
        for (var point : points) {
            if (p.getEyePosition().distanceTo(point) > 4.4) continue;
            var hit = Sight.aim(p, pos, point);
            if (hit != null) return hit;
        }
        return null;
    }

    private Outcome verify(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            view.look(p, new BlockPos(ring.cx() + dx, ring.y(), ring.cz() + dz));
        int lit = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (view.portal.contains(new BlockPos(ring.cx() + dx, ring.y(), ring.cz() + dz))) lit++;
        // Vanilla fills all nine at once when the twelfth eye goes in. From the floor below the frames only part
        // of the opening shows, so every frame seen holding an eye plus portal seen inside the ring is enough.
        if (lit < 9 && lit >= 1 && stageTicks % 10 == 0) {
            var again = refreshed(p);
            if (again.filled() == 12) lit = 9;
        }
        if (lit == 9) {
            checkingFromAbove = false;
            Olympus.LOG.info("event=end_portal stage=lit agent={} center={},{},{} placed={} already={} ticks={}", p.getScoreboardName(),
                    ring.cx(), ring.y(), ring.cz(), placed, already, ticks);
            if (!enter) {
                detail = "lit the End portal with " + placed + " eyes (" + already + " frames already held eyes)";
                StrongholdView.remember(p, view);
                return Outcome.SUCCESS;
            }
            stage(Stage.ENTER);
            return Outcome.RUNNING;
        }
        // From below, even a lit portal can be hidden by the ring. Climb
        // beside it, then verify the opening before taking a single step in.
        if (enter && !checkingFromAbove && stageTicks >= 30 && lit == 0 && refreshed(p).filled() == 12) {
            checkingFromAbove = true;
            stage(Stage.ENTER);
            return Outcome.RUNNING;
        }
        if (stageTicks > 100) {
            // Walk to another floor beside the ring and look again before giving up.
            if (stageTicks > 400) return fail(p, "the portal did not light: saw " + lit + " of 9 portal blocks");
            if (stageTicks % 100 == 1) {
                var cells = new ArrayList<>(view.standable(ring));
                if (!cells.isEmpty()) child = walk(p, new BlockPos(cells.get(stageTicks % cells.size()).x(),
                        cells.get(stageTicks % cells.size()).y(), cells.get(stageTicks % cells.size()).z()), 0.5);
            }
        }
        detail = "checking that the portal is lit";
        return Outcome.RUNNING;
    }

    /**
     * Get level with the frame tops just outside the middle of one side, then face the opening and walk across the
     * frame into the portal. A seen floor already at that height (the landing at the top of a vanilla room's stairs)
     * is walked to. From the room floor below, the worker stands there and pillars up with carried blocks.
     */
    private Outcome enter(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        if (!entering && step == null) {
            if (entries.isEmpty()) entries.addAll(entries(p));
            if (entry >= entries.size()) return fail(p, entries.isEmpty()
                    ? "no seen floor beside the portal to climb from" : "cannot get beside the portal at frame height");
            step = entries.get(entry);
            walked = null;
            approaches = 0;
            int rises = ring.y() + 1 - step.getY();
            if (rises > 0 && Pillar.blocks(p) < rises) return fail(p, "need " + rises + " plain blocks to climb onto the frames");
            Olympus.LOG.info("event=end_portal stage=enter agent={} stance={} rises={} try={}", p.getScoreboardName(),
                    step.toShortString(), rises, entry + 1);
        }
        if (!entering) {
            boolean there = p.onGround() && p.getBlockX() == step.getX() && p.getBlockZ() == step.getZ()
                    && Math.abs(p.getY() - step.getY()) < 0.3;
            boolean high = p.onGround() && p.getBlockX() == step.getX() && p.getBlockZ() == step.getZ()
                    && Math.abs(p.getY() - (ring.y() + 1)) < 0.3;
            if (high) {
                if (checkingFromAbove) {
                    stage(Stage.VERIFY);
                    return Outcome.RUNNING;
                }
                entering = true;
                forward = 0;
            } else if (there) {
                detail = "pillaring up beside the portal";
                child = new Pillar(step, ring.y() + 1 - step.getY());
                return Outcome.RUNNING;
            } else {
                if (stageTicks > 3000) return fail(p, "cannot get beside the portal at frame height");
                if (walked == step && ++approaches > 3) {
                    // The walks keep ending somewhere else: try the next side.
                    step = null;
                    entry++;
                    approaches = 0;
                    return Outcome.RUNNING;
                }
                if (!p.onGround()) return Outcome.RUNNING;
                walked = step;
                detail = "walking beside the portal";
                child = walk(p, step, 0.3);
                return Outcome.RUNNING;
            }
        }
        if (++forward > 80) {
            input.stopMovement();
            return fail(p, "did not fall into the portal");
        }
        var center = new Vec3(ring.cx() + 0.5, p.getEyeY(), ring.cz() + 0.5);
        input.lookAt(center);
        p.setYHeadRot(p.getYRot());
        input.setForward(0.4f);
        detail = "stepping into the End portal";
        return Outcome.RUNNING;
    }

    /**
     * Seen floors just outside the middle of each side, no higher than the frame tops and at most two blocks
     * below them, away from lava. A floor level with the frames comes first, then the shortest climb.
     */
    private List<BlockPos> entries(EntityPlayerMPFake p) {
        var out = new ArrayList<BlockPos>();
        for (int[] side : new int[][]{{0, -3}, {0, 3}, {-3, 0}, {3, 0}})
            for (int lateral = -1; lateral <= 1; lateral++) {
                int x = ring.cx() + side[0] + (side[0] == 0 ? lateral : 0), z = ring.cz() + side[1] + (side[1] == 0 ? lateral : 0);
                BlockPos best = null;
                for (var feet : view.floors) {
                    if (feet.getX() != x || feet.getZ() != z || view.nearLava(feet)) continue;
                    int rises = ring.y() + 1 - feet.getY();
                    if (rises < 0 || rises > 3) continue;
                    if (best == null || feet.getY() > best.getY()) best = feet;
                }
                if (best != null) out.add(best);
            }
        // Middle of a side first, then the least climb, then the nearest.
        out.sort(java.util.Comparator.comparingDouble(e -> 6.0 * (ring.y() + 1 - e.getY()) + Math.sqrt(p.blockPosition().distSqr(e))
                + (e.getX() == ring.cx() || e.getZ() == ring.cz() ? 0 : 3)));
        Olympus.LOG.info("event=end_portal stage=entries agent={} count={} floors={}", p.getScoreboardName(), out.size(), view.floors.size());
        return out;
    }

    private Outcome arrive(EntityPlayerMPFake p) {
        if (stage != Stage.ARRIVE) {
            stage(Stage.ARRIVE);
            Survival.inputs(p).stopMovement();
        }
        if (!p.onGround() && stageTicks < 200) return Outcome.RUNNING;
        var dragon = p.level().getEntitiesOfClass(EnderDragon.class, p.getBoundingBox().inflate(256), d -> d.isAlive());
        detail = "arrived in the End at " + p.blockPosition().toShortString() + (dragon.isEmpty() ? "" : "; the dragon is alive, mind it")
                + " · placed " + placed + " eyes";
        Olympus.LOG.info("event=end_portal stage=arrived agent={} at={} dragon={} placed={} ticks={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), !dragon.isEmpty(), placed, ticks);
        return Outcome.SUCCESS;
    }

    private Outcome fail(EntityPlayerMPFake p, String why) {
        detail = why;
        if (p.level().dimension() == Level.OVERWORLD) StrongholdView.remember(p, view);
        Survival.inputs(p).stopMovement();
        Olympus.LOG.info("event=end_portal stage=failed agent={} placed={} reason=\"{}\"", p.getScoreboardName(), placed, why);
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public int step() {
        return switch (stage) {
            case SCAN, SPAWNER, PLAN -> 0;
            case MOVE, FILL, CLIMB -> 1;
            case VERIFY -> 2;
            case ENTER, ARRIVE -> 3;
        };
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (entering || stage == Stage.ARRIVE) return false;
        if (stage == Stage.ENTER && step != null && child instanceof Pillar pillar) {
            // Silverfish can interrupt a jump. Each confirmed placement raises the
            // floor we can return to. Never replay an eye or a paid block.
            step = step.above(pillar.placed());
            walked = null;
            Olympus.LOG.info("event=end_portal stage=paused agent={} landing={} risesLeft={}",
                    p.getScoreboardName(), step.toShortString(), ring.y() + 1 - step.getY());
        } else if (child != null && !child.yieldForRetreat(p)) return false;
        // An exploration cut short by a fight did not get to look: it does not use up the budget.
        if (child instanceof StrongholdExplore && stage == Stage.SCAN && explores > 0 && refunds++ < 8) explores--;
        if (child != null) child.stop(p);
        child = null;
        if (stage == Stage.MOVE || stage == Stage.FILL) stage(Stage.PLAN);
        if (stage == Stage.CLIMB) {
            climbTo = null;
            walkedClimb = null;
        }
        // A fight is not time spent looking: start the look over when the job resumes.
        if (stage == Stage.SCAN || stage == Stage.SPAWNER) stage(Stage.SCAN);
        return true;
    }

    /** Every stage replans from where the worker stands, except the step into the portal itself. */
    @Override public boolean canResumeAway() { return !entering; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        Survival.inputs(p).stopMovement();
    }
}
