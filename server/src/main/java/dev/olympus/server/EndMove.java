package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.VoidSafety.Cell;
import dev.olympus.server.VoidSafety.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.Vec3;

/**
 * Cross End terrain toward one feet cell, one block at a time. Walks where a floor is seen, sneaks out
 * to bridge where none is, pillars to rise before a gap, and climbs down only its own pillar. The agent
 * is always over a block it has seen or placed. A stop at any point leaves it standing.
 */
final class EndMove implements Skill {
    static final int STEP_TICKS = 120;

    private enum Phase { PLAN, STEP, LEAN, JUMP, CUT, DESCEND, SETTLE }

    private final EndTrail trail;
    private final BlockPos goal;
    private final boolean mayCut;
    private final int budget;
    private final int near;
    private Phase phase = Phase.PLAN;
    private BlockPos from;
    private BlockPos to;
    private Direction along;
    private boolean sneak;
    private EndCut cut;
    private int stepTicks;
    private int steps;
    private int looks;
    private int placed;
    private boolean jumped;
    private String detail;

    EndMove(EndTrail trail, BlockPos goal, boolean mayCut, int budget) {
        this(trail, goal, mayCut, budget, 0);
    }

    /** With {@code near} above zero, standing on any seen floor within that many blocks of the goal is enough. */
    EndMove(EndTrail trail, BlockPos goal, boolean mayCut, int budget, int near) {
        this.trail = trail;
        this.goal = goal.immutable();
        this.mayCut = mayCut;
        this.budget = budget;
        this.near = near;
        detail = "heading for " + goal.toShortString();
    }

    BlockPos goal() { return goal; }

    int placed() { return placed; }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (!player.isAlive() || player.isPassenger() || player.isInLiquid() || player.isOnFire()
                || player.containerMenu != player.inventoryMenu) return fail("unsafe to move");
        if (VoidSafety.lethal(player.getY())) return fail("below the island");
        var input = Survival.inputs(player);
        if (player.hasEffect(MobEffects.LEVITATION) || player.hasEffect(MobEffects.SLOW_FALLING) && !player.onGround()) {
            // Hold over the cell that was last stood on. When the effect ends the agent drops back onto it.
            abandonAction(player);
            hold(player, from != null ? from : player.blockPosition());
            detail = "holding over the last support while levitating";
            return Outcome.RUNNING;
        }
        if (++stepTicks > STEP_TICKS) return fail("step stalled in " + phase + " at " + player.blockPosition().toShortString());
        var result = switch (phase) {
            case PLAN -> plan(player);
            case STEP -> step(player);
            case LEAN -> lean(player);
            case JUMP -> jump(player);
            case CUT -> cut(player, false);
            case DESCEND -> cut(player, true);
            case SETTLE -> settle(player);
        };
        if (result == Outcome.RUNNING && EnderGaze.avert(player)) detail = "keeping eyes off an enderman";
        if (result != Outcome.RUNNING) input.stopMovement();
        return result;
    }

    private Outcome plan(EntityPlayerMPFake player) {
        var input = Survival.inputs(player);
        if (!player.onGround()) {
            input.stopMovement();
            return Outcome.RUNNING;
        }
        var here = player.blockPosition();
        var view = new EndView(player, trail);
        var centre = Vec3.atBottomCenterOf(here);
        if (horizontal(player.position(), centre) > 0.3) {
            // Re-center in the current cell before any planned move, sneaking.
            from = here;
            to = here;
            along = null;
            sneak = true;
            return begin(Phase.STEP, "centering");
        }
        if (!trail.stand(EndView.point(here))) return fail("trail too long");
        from = here;
        var move = near > 0 && Math.abs(here.getX() - goal.getX()) + Math.abs(here.getZ() - goal.getZ()) <= near
                ? VoidSafety.Move.of(Step.ARRIVED, "near enough")
                : VoidSafety.next(here.getX(), here.getY(), here.getZ(), goal.getX(), goal.getY(), goal.getZ(), view, mayCut);
        if (move.step() != Step.LOOK) looks = 0;
        if (++steps > budget && move.step() != Step.ARRIVED) return fail("too many steps");
        along = move.dx() == 0 && move.dz() == 0 ? null : Direction.getApproximateNearest(move.dx(), 0, move.dz());
        return switch (move.step()) {
            case ARRIVED -> {
                input.stopMovement();
                if (player.getDeltaMovement().horizontalDistance() > 0.03) yield Outcome.RUNNING;
                detail = "arrived at " + goal.toShortString();
                yield Outcome.SUCCESS;
            }
            case WALK, UP -> {
                to = here.relative(along).above(move.step() == Step.UP ? 1 : 0);
                sneak = edgeAhead(view, to, along) || trail.own(EndView.point(to.below()));
                jumped = false;
                yield begin(Phase.STEP, move.reason());
            }
            case DOWN -> {
                to = here.relative(along).below(move.drop());
                sneak = false;
                yield begin(Phase.STEP, move.reason());
            }
            case BRIDGE -> {
                if (EndCut.material(player) < 0) yield fail("out of blocks to bridge");
                to = here.relative(along);
                sneak = true;
                yield begin(Phase.LEAN, "leaning out to bridge toward " + along.getSerializedName());
            }
            case PILLAR -> {
                if (EndCut.material(player) < 0) yield fail("out of blocks to climb");
                to = here.above();
                jumped = false;
                yield begin(Phase.JUMP, "pillaring up");
            }
            case CUT -> {
                var target = here.offset(move.cutX(), move.cutY(), move.cutZ());
                cut = new EndCut(target, EndCut.face(target, player.getEyePosition()));
                yield begin(Phase.CUT, "cutting through " + target.toShortString());
            }
            case DESCEND -> {
                var below = here.below();
                cut = new EndCut(below, Vec3.atBottomCenterOf(here).add(0, -0.001, 0));
                to = below;
                yield begin(Phase.DESCEND, "climbing down own pillar");
            }
            case LOOK -> {
                if (++looks > 3) yield fail("cannot see the way: " + move.reason());
                input.stopMovement();
                yield Outcome.RUNNING;
            }
            case REFUSE -> fail("no safe step: " + move.reason());
        };
    }

    /** A sneak keeps the agent on its block at any edge. Walk normally only with known floor all round. */
    private static boolean edgeAhead(EndView view, BlockPos to, Direction along) {
        var floor = to.below();
        return view.at(floor.getX() + along.getStepX(), floor.getY(), floor.getZ() + along.getStepZ()) != Cell.SOLID
                || view.at(floor.getX() + along.getClockWise().getStepX(), floor.getY(),
                floor.getZ() + along.getClockWise().getStepZ()) != Cell.SOLID
                || view.at(floor.getX() + along.getCounterClockWise().getStepX(), floor.getY(),
                floor.getZ() + along.getCounterClockWise().getStepZ()) != Cell.SOLID;
    }

    private Outcome begin(Phase next, String what) {
        phase = next;
        stepTicks = 0;
        detail = what;
        return Outcome.RUNNING;
    }

    private Outcome step(EntityPlayerMPFake player) {
        var input = Survival.inputs(player);
        var target = Vec3.atBottomCenterOf(to);
        var delta = target.subtract(player.position());
        double distance = Math.hypot(delta.x, delta.z);
        boolean down = to.getY() < from.getY();
        if (player.onGround() && player.getBlockY() == to.getY() && distance < 0.16) {
            input.stopMovement();
            input.setSneaking(sneak);
            phase = Phase.PLAN;
            stepTicks = 0;
            return Outcome.RUNNING;
        }
        if (player.onGround() && !down && player.getBlockY() < to.getY() && !jumped && distance < 1.0) {
            input.start(ActionType.JUMP, Action.once());
            jumped = true;
        }
        // Step down at a crawl and stop pushing once over the edge, then let the drop finish straight down.
        double speed = down ? (player.onGround() ? 0.35 : 0) : Math.min(1, 0.15 + distance * 1.5);
        input.setSneaking(sneak && !down);
        steer(player, delta, (float) speed);
        return Outcome.RUNNING;
    }

    private Outcome lean(EntityPlayerMPFake player) {
        var input = Survival.inputs(player);
        input.setSneaking(true);
        if (!player.onGround()) return fail("lost footing at the edge");
        var anchor = from.below();
        var direction = along.getUnitVec3();
        var delta = player.position().subtract(Vec3.atBottomCenterOf(from));
        double progress = delta.dot(direction);
        double lateral = delta.dot(along.getClockWise().getUnitVec3());
        if (Math.abs(delta.y) > 0.02 || Math.abs(lateral) > 0.3 || progress > 0.8) return fail("unsteady at the edge");
        if (progress < VoidSafety.LEAN && stepTicks < 60) {
            steer(player, direction.scale(1).add(along.getClockWise().getUnitVec3().scale(-lateral)), 0.7f);
            return Outcome.RUNNING;
        }
        input.stopMovement();
        input.setSneaking(true);
        if (player.getDeltaMovement().horizontalDistance() > 0.02) return Outcome.RUNNING;
        if (progress < 0.52) {
            phase = Phase.LEAN;
            if (stepTicks > 80) return fail("cannot reach the edge");
            steer(player, direction, 0.4f);
            return Outcome.RUNNING;
        }
        var target = to.below();
        var view = new EndView(player, trail);
        if (view.at(target.getX(), target.getY(), target.getZ()) != Cell.AIR
                || !player.level().getBlockState(target).canBeReplaced()) {
            // Something is already there after all. Plan again from the edge.
            phase = Phase.PLAN;
            return Outcome.RUNNING;
        }
        var point = Vec3.atCenterOf(anchor).add(direction.scale(0.499));
        var hit = Sight.aim(player, anchor, point);
        if (hit == null || hit.getDirection() != along) return fail("cannot see the edge face to bridge");
        var placedBlock = place(player, hit, target);
        if (placedBlock != null) return fail(placedBlock);
        trail.placed(EndView.point(target));
        placed++;
        sneak = true;
        jumped = false;
        return begin(Phase.STEP, "stepping onto the new block");
    }

    private Outcome jump(EntityPlayerMPFake player) {
        var input = Survival.inputs(player);
        var centre = Vec3.atBottomCenterOf(from);
        if (!jumped) {
            var delta = centre.subtract(player.position());
            if (!player.onGround()) return Outcome.RUNNING;
            if (Math.hypot(delta.x, delta.z) > 0.18 || player.getDeltaMovement().horizontalDistance() > 0.02) {
                input.setSneaking(true);
                steer(player, delta, (float) Math.min(0.6, Math.hypot(delta.x, delta.z) * 3));
                if (stepTicks > 60) return fail("cannot center to climb");
                return Outcome.RUNNING;
            }
            input.stopMovement();
            input.setSneaking(false);
            input.start(ActionType.JUMP, Action.once());
            jumped = true;
            stepTicks = 0;
            return Outcome.RUNNING;
        }
        if (stepTicks > 14) return fail("jump too low to place");
        if (player.getY() < from.getY() + 1.0) return Outcome.RUNNING;
        var support = from.below();
        var hit = Sight.aim(player, support, Vec3.atBottomCenterOf(from).add(0, -0.001, 0));
        if (hit == null || hit.getDirection() != Direction.UP) return Outcome.RUNNING;
        var failure = place(player, hit, from);
        if (failure != null) return fail(failure);
        trail.placed(EndView.point(from));
        placed++;
        to = from.above();
        return begin(Phase.SETTLE, "standing on the pillar");
    }

    private Outcome cut(EntityPlayerMPFake player, boolean descend) {
        Survival.inputs(player).stopMovement();
        if (descend) Survival.inputs(player).setSneaking(false);
        var result = cut.tick(player);
        detail = cut.detail();
        if (result == Outcome.RUNNING) return result;
        cut.stop(player);
        cut = null;
        if (result == Outcome.FAILED) return fail(detail);
        if (descend) {
            trail.removed(EndView.point(to));
            return begin(Phase.SETTLE, "dropping onto the next own block");
        }
        return begin(Phase.PLAN, "cut through");
    }

    private Outcome settle(EntityPlayerMPFake player) {
        Survival.inputs(player).stopMovement();
        if (!player.onGround() || Math.abs(player.getDeltaMovement().y) > 0.1) {
            if (stepTicks > 40) return fail("did not land");
            return Outcome.RUNNING;
        }
        phase = Phase.PLAN;
        stepTicks = 0;
        return Outcome.RUNNING;
    }

    /** Place one owned block against the face in {@code hit}, sneaking so the support is never used. */
    private static String place(EntityPlayerMPFake player, net.minecraft.world.phys.BlockHitResult hit, BlockPos target) {
        int slot = EndCut.material(player);
        if (slot < 0) return "out of blocks";
        var stack = player.getInventory().getItem(slot);
        var block = ((BlockItem) stack.getItem()).getBlock();
        if (!Craft.select(player, slot) || !player.mayUseItemAt(target, hit.getDirection(), player.getMainHandItem()))
            return "cannot hold the block";
        int before = player.getInventory().countItem(block.asItem());
        var input = Survival.inputs(player);
        input.setSneaking(true);
        UseBlock.click(player, hit);
        if (!player.level().getBlockState(target).is(block) || player.getInventory().countItem(block.asItem()) != before - 1)
            return "placement unconfirmed at " + target.toShortString();
        return null;
    }

    static double horizontal(Vec3 a, Vec3 b) { return Math.hypot(a.x - b.x, a.z - b.z); }

    /** Turn to the heading, eyes lowered to the ground ahead, then push forward at {@code speed}. */
    static void steer(EntityPlayerMPFake player, Vec3 delta, float speed) {
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        Survival.inputs(player).look(yaw, 40).setStrafing(0).setForward(speed);
        player.setYHeadRot(yaw);
    }

    /** Hover over a support: steer back to its center with tiny inputs. */
    static void hold(EntityPlayerMPFake player, BlockPos feet) {
        var delta = Vec3.atBottomCenterOf(feet).subtract(player.position());
        double distance = Math.hypot(delta.x, delta.z);
        var input = Survival.inputs(player);
        input.setSneaking(true);
        if (distance < 0.08) input.stopMovement().setSneaking(true);
        else steer(player, delta, (float) Math.min(0.5, distance * 2));
    }

    private void abandonAction(EntityPlayerMPFake player) {
        if (cut != null) {
            cut.stop(player);
            cut = null;
        }
        phase = Phase.PLAN;
        stepTicks = 0;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        abandonAction(player);
        Survival.inputs(player).stopMovement();
        return true;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        abandonAction(player);
        Survival.inputs(player).stopMovement();
    }
}
