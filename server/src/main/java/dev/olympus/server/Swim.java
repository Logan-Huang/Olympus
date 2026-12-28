package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Swim with ordinary inputs: forward, sprint, jump held to stay at the surface, sneak to sink and the view to steer a
 * sprint-swim. Crosses to a visible bank level with the water and climbs out, or dives to touch a visible block and
 * comes back with air to spare. The vanilla air supply is the budget.
 * Never enters lava, a bubble column or protected water.
 */
final class Swim implements Skill {
    enum Mode { CROSS, DIVE, CHASE }
    private static final Map<UUID, Integer> deliberate = new HashMap<>();
    /** Ticks more for a bank that has to be dug, five times slower than from firm ground, and tries. */
    private static final int CUT = 500, TRIES = 3;

    private final Mode mode;
    private BlockPos target;
    /** What a chase is after. It moves, and so does the target. */
    private SquidPrey prey;
    private BlockPos exit;
    private WaterCrossing.Exits exits;
    private Vec3 lastBreath;
    private Vec3 checkpoint;
    private int ticks, timeout, lastGain, dwell, onLand, lowestAir = SwimPlan.MAX_AIR, refusals, wall;
    private double bestDistance = Double.POSITIVE_INFINITY;
    private boolean entered, reached, surfacing, refilling, sprinted;
    private int dives, stepping;
    /** For a bank that is one too high: whose ground it is, and the cut that makes a step of it. */
    private Claims ground;
    private Excavate cut;
    private int cuts;
    private String detail;

    private Swim(Mode mode, BlockPos exit, BlockPos target, int timeout) {
        this.mode = mode;
        this.exit = exit == null ? null : exit.immutable();
        this.target = target == null ? null : target.immutable();
        this.timeout = timeout;
        this.detail = switch (mode) {
            case CROSS -> "swimming to the bank at " + exit.toShortString();
            case DIVE -> "diving to " + target.toShortString();
            case CHASE -> "swimming out";
        };
    }

    /** Cross visible water from the near bank to a chosen far bank. */
    static Swim cross(WaterCrossing.Crossing crossing) {
        return new Swim(Mode.CROSS, crossing.exit(), null, 200 + (int) (crossing.length() / SwimPlan.SURFACE_SPEED) * 2);
    }

    /** The same to a bank that may be one too high. The swimmer digs its top block away and climbs out there. */
    static Swim cross(WaterCrossing.Crossing crossing, Claims ground) {
        var swim = cross(crossing);
        if (!crossing.high()) return swim;
        swim.ground = ground;
        swim.timeout += CUT;
        return swim;
    }

    /** Dive to a visible block under water, touch it, surface and climb out at {@code exit}, or the nearest bank. */
    static Swim dive(BlockPos block, BlockPos exit) {
        return new Swim(Mode.DIVE, exit, block, 1600);
    }

    /** Swim after a squid near the bank, take its ink and climb out at the nearest bank. */
    static Swim chase(SquidPrey prey, BlockPos at) {
        var swim = new Swim(Mode.CHASE, null, at, 1600);
        swim.prey = prey;
        return swim;
    }

    /** A task is swimming on purpose. Reflexes leave the water to it while it keeps its air. */
    static boolean deliberate(EntityPlayerMPFake player) {
        var stamp = deliberate.get(player.getUUID());
        return stamp != null && player.level().getServer().getTickCount() - stamp <= 2 && !player.isInLava()
                && player.getAirSupply() > SwimPlan.SAFE_FLOOR / 2;
    }

    /** Somebody wades after something on purpose, with the head above the water. To be said again every tick. */
    static void wading(EntityPlayerMPFake player) { deliberate.put(player.getUUID(), player.level().getServer().getTickCount()); }

    int lowestAir() { return lowestAir; }
    boolean reached() { return reached; }
    BlockPos exit() { return exit; }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (!player.isAlive()) return fail("died");
        if (player.isInLava()) return fail("lava");
        deliberate.put(player.getUUID(), player.level().getServer().getTickCount());
        if (++ticks > timeout) return fail("swim timed out");
        int air = player.getAirSupply();
        lowestAir = Math.min(lowestAir, air);
        if (!player.isUnderWater()) lastBreath = player.position();
        var inputs = Survival.inputs(player);
        if (!player.isInWater()) {
            if (player.isOnFire()) return fail("on fire");
            if (entered) {
                if (!player.onGround()) return Outcome.RUNNING;
                // Out on dry ground. Walk the body clear of the water's edge, settle, then hand back to walking:
                // a body still overhanging water reads as unsafe footing to the walker.
                var center = exit == null ? null : Vec3.atBottomCenterOf(exit).subtract(player.position()).horizontal();
                if (mode == Mode.CROSS && center != null && center.length() > 0.2 && center.length() < 2 && ++stepping <= 15) {
                    inputs.setSprinting(false).start(ActionType.JUMP, null);
                    Navigator.steer(player, center, true);
                    return Outcome.RUNNING;
                }
                inputs.stopMovement().setSprinting(false).start(ActionType.JUMP, null);
                if (++onLand < 4) return Outcome.RUNNING;
                if (mode == Mode.DIVE && !reached) return fail("left the water before reaching " + target.toShortString());
                double miss = exit == null ? 0 : Vec3.atBottomCenterOf(exit).subtract(player.position()).horizontalDistance();
                if (mode == Mode.CHASE && prey.gained(player) < 1) return fail("the squid got away");
                if (mode == Mode.CROSS && miss > 4) return fail("climbed out " + (int) miss + " blocks from the planned bank");
                detail = String.format(Locale.ROOT, "out of the water at %s after %d ticks, lowest air %d",
                        player.blockPosition().toShortString(), ticks, lowestAir);
                Olympus.LOG.info("event=swim_end agent={} mode={} at={} ticks={} lowestAir={} reached={}",
                        player.getScoreboardName(), mode, player.blockPosition().toShortString(), ticks, lowestAir, reached);
                return Outcome.SUCCESS;
            }
            // One cell of water between two banks can be stepped over at the corner. That is a crossing too.
            if (mode == Mode.CROSS && exit != null && player.onGround() && player.blockPosition().equals(exit)) {
                inputs.stopMovement();
                detail = "stepped across at " + exit.toShortString();
                return Outcome.SUCCESS;
            }
            // Walk into the water toward the exit or the dive.
            var aim = target != null ? Vec3.atCenterOf(target) : exit != null ? Vec3.atBottomCenterOf(exit) : null;
            if (aim == null || !player.onGround() && ticks > 40 || ticks > 80) return fail("couldn't get into the water");
            Navigator.steer(player, aim.subtract(player.position()), true);
            return Outcome.RUNNING;
        }
        if (!entered) {
            entered = true;
            Olympus.LOG.info("event=swim_start agent={} mode={} at={} exit={} target={} air={}", player.getScoreboardName(),
                    mode, player.blockPosition().toShortString(), exit == null ? "search" : exit.toShortString(),
                    target == null ? "none" : target.toShortString(), air);
            if (mode == Mode.DIVE && !SwimPlan.canDive(air, player.getEyePosition().distanceTo(Vec3.atCenterOf(target)),
                    depth(player, target.getY() + 0.5))) {
                return fail("not enough air to reach " + target.toShortString());
            }
        }
        onLand = 0;
        double depth = depth(player, player.getEyeY());
        double fromAir = lastBreath == null ? 0 : lastBreath.subtract(player.position()).horizontalDistance();
        if (player.isUnderWater() && !surfacing && SwimPlan.mustSurface(air, depth, fromAir)) {
            Olympus.LOG.info("event=swim_breath agent={} air={} depth={}", player.getScoreboardName(), air,
                    String.format(Locale.ROOT, "%.1f", depth));
            surfacing = true;
            if (mode != Mode.CROSS && !reached) refilling = true;
        }
        if (!player.isUnderWater()) surfacing = false;
        if (mode == Mode.CHASE && !reached) {
            var next = prey.toward(player);
            detail = prey.detail();
            if (next != null) target = next;
            else reached = true;
        }
        if (mode != Mode.CROSS && !reached) {
            if (refilling) {
                // Back up for a full breath, then try again from the surface. Three breaths at most.
                if (player.isUnderWater()) return rise(player);
                if (air < SwimPlan.MAX_AIR - 4) {
                    tread(player);
                    return Outcome.RUNNING;
                }
                refilling = false;
                if (++dives >= 3 && mode == Mode.CHASE) {
                    reached = true;
                    return Outcome.RUNNING;
                }
                if (dives >= 3) return fail("couldn't reach " + target.toShortString() + " in three breaths");
            }
            return descend(player);
        }
        // Diving back up, or out of breath: head for air. A surface swimmer whose head dips keeps stroking.
        if (player.isUnderWater() && (surfacing || mode != Mode.CROSS)) return rise(player);
        if (exit == null) {
            if (exits == null) {
                int water = WaterCrossing.waterTop(player);
                if (water == Integer.MIN_VALUE) {
                    tread(player);
                    return Outcome.RUNNING;
                }
                var bias = target != null ? Vec3.atCenterOf(target).subtract(player.position())
                        : player.getDeltaMovement();
                exits = new WaterCrossing.Exits(player, water, bias);
            }
            exit = exits.search(player);
            if (exit == null) {
                if (exits.exhausted()) return fail("no climbable bank in sight");
                tread(player);
                return Outcome.RUNNING;
            }
            bestDistance = Double.POSITIVE_INFINITY;
            lastGain = ticks;
            Olympus.LOG.info("event=swim_exit agent={} exit={} from={}", player.getScoreboardName(),
                    exit.toShortString(), player.blockPosition().toShortString());
        }
        return toBank(player, air);
    }

    /** Surface swimming toward the bank, crabbing against any current, then over the lip with jump held. */
    private Outcome toBank(EntityPlayerMPFake player, int air) {
        var goal = Vec3.atBottomCenterOf(exit);
        var delta = goal.subtract(player.position()).horizontal();
        double distance = delta.length();
        if (ground != null) {
            var opened = open(player);
            if (opened != null) return opened;
        }
        if (distance < bestDistance - 0.25) {
            bestDistance = distance;
            lastGain = ticks;
        }
        // Pressed against a wall or bobbing under an overhang without getting closer: choose another bank.
        if (player.horizontalCollision && distance > 1.4) wall++;
        if (ticks - lastGain > 60 || wall > 40) {
            Olympus.LOG.info("event=swim_wall agent={} exit={} distance={} collisions={}", player.getScoreboardName(),
                    exit.toShortString(), String.format(Locale.ROOT, "%.1f", distance), wall);
            if (exits == null) {
                int water = WaterCrossing.waterTop(player);
                if (water != Integer.MIN_VALUE) exits = new WaterCrossing.Exits(player, water, delta);
            }
            if (exits != null) exits.refuse(exit);
            exit = null;
            wall = 0;
            if (++refusals > 6) return fail("every bank in reach was blocked");
            tread(player);
            return Outcome.RUNNING;
        }
        var heading = delta.lengthSqr() < 1e-6 ? Vec3.ZERO : delta.normalize();
        var velocity = player.getDeltaMovement().horizontal();
        // Steer against sideways drift: a current shows up as velocity across the line to the bank.
        var across = velocity.subtract(heading.scale(velocity.dot(heading)));
        var aim = heading.subtract(across.scale(5));
        if (aim.lengthSqr() < 1e-6) aim = heading;
        double angle = Math.toDegrees(Math.acos(Math.clamp(aim.normalize().dot(heading), -1, 1)));
        if (angle > 60) aim = heading.add(aim.normalize().subtract(heading).normalize().scale(Math.tan(Math.toRadians(60))));
        float yaw = GlidePhysics.yaw(aim.x, aim.z);
        boolean sprint = distance > 2.5 && player.getFoodData().getFoodLevel() > 6 && air > SwimPlan.SAFE_FLOOR + 30;
        var inputs = Survival.inputs(player);
        // In the swimming pose the view pitch steers up and down: keep it a little raised to ride the surface.
        inputs.look(Heading.turn(player.getYRot(), yaw, 25), player.isSwimming() ? -12 : 0).setStrafing(0).setForward(1)
                .setSneaking(false);
        player.setYHeadRot(player.getYRot());
        if (sprint != sprinted || player.isSprinting() != sprint) inputs.setSprinting(sprint);
        sprinted = sprint;
        inputs.start(ActionType.JUMP, Action.continuous());
        if (ticks % 40 == 0) detail = String.format(Locale.ROOT, "swimming to %s, %.0f blocks", exit.toShortString(), distance);
        return Outcome.RUNNING;
    }

    /** Digs from the cell of water beside the bank, without pressing against it, which would lift the swimmer out of reach. Null while there is nothing to do here. */
    private Outcome open(EntityPlayerMPFake player) {
        var from = player.blockPosition();
        if (cut == null && from.atY(exit.getY()).distManhattan(exit) != 1) return null;
        var level = player.level();
        if (cut == null) {
            var state = level.getBlockState(exit);
            if (state.getCollisionShape(level, exit).isEmpty()) {
                ground = null;
                return null;
            }
            if (cuts >= TRIES || !WaterCrossing.soft(player, ground, exit)) return fail("the bank at " + exit.toShortString() + " does not open");
            var middle = Vec3.atBottomCenterOf(from).subtract(player.position()).horizontal();
            if (from.getY() != exit.getY() - 1 || player.isUnderWater() || middle.length() > .3 || Math.abs(player.getDeltaMovement().y) > .06) {
                still(player);
                if (middle.length() > .15) Navigator.steer(player, middle, true);
                return Outcome.RUNNING;
            }
            var face = Vec3.atBottomCenterOf(exit).add(0, .9, 0).add(Vec3.atLowerCornerOf(from.atY(0).subtract(exit.atY(0))).scale(.45));
            cut = Excavate.bankStep(ground, from, exit, state, face);
            cuts++;
        }
        still(player);
        var result = cut.tick(player);
        lastGain = ticks;
        if (result == Outcome.RUNNING) return result;
        Olympus.LOG.info("event=bank_step agent={} from={} at={} result={} ticks={} detail=\"{}\"", player.getScoreboardName(), from.toShortString(), exit.toShortString(), result, ticks, cut.detail());
        cut.stop(player);
        cut = null;
        return Outcome.RUNNING;
    }

    /** Sprint-swim along the view toward the dive target, sinking with sneak until the swimming pose takes over. */
    private Outcome descend(EntityPlayerMPFake player) {
        var center = Vec3.atCenterOf(target);
        var eye = player.getEyePosition();
        if (prey != null) prey.strike(player);
        var hit = Sight.ray(player, center, 6);
        if (prey == null && eye.distanceTo(center) <= 3.2 && Sight.hits(hit, target)) {
            Navigator.face(player, center, 30);
            Survival.inputs(player).setForward(0).setSprinting(false).start(ActionType.JUMP, null);
            if (++dwell >= SwimPlan.DWELL) {
                reached = true;
                surfacing = true;
                Olympus.LOG.info("event=swim_touch agent={} target={} air={}", player.getScoreboardName(),
                        target.toShortString(), player.getAirSupply());
            }
            return Outcome.RUNNING;
        }
        toward(player, center);
        return Outcome.RUNNING;
    }

    /** One tick straight through the water to this point, up, down or level. */
    static void toward(EntityPlayerMPFake player, Vec3 point) {
        var delta = point.subtract(player.getEyePosition());
        float yaw = GlidePhysics.yaw(delta.x, delta.z);
        float pitch = (float) Math.clamp(-Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())), -80, 80);
        var inputs = Survival.inputs(player);
        inputs.look(Heading.turn(player.getYRot(), yaw, 25), Heading.turn(player.getXRot(), pitch, 15))
                .setStrafing(0).setForward(1).start(ActionType.JUMP, null);
        // Sneak only to get the head under. Underwater, sprint takes the swimming pose and the look steers down,
        // about ten times faster than sinking. Sneaking cancels a sprint, so the order matters.
        boolean fed = player.getFoodData().getFoodLevel() > 6;
        if (!player.isSwimming() && delta.y < -0.5 && (!player.isUnderWater() || !fed))
            inputs.setSprinting(false).setSneaking(true);
        else inputs.setSneaking(false).setSprinting(fed);
        player.setYHeadRot(player.getYRot());
    }

    /** Head for air: look up, sprint toward the last place the head was above water, hold jump. */
    private Outcome rise(EntityPlayerMPFake player) {
        var inputs = Survival.inputs(player);
        float yaw = player.getYRot();
        // A diver rises back the way it came, where the air was. A crossing keeps its course for the bank.
        var toward = mode != Mode.DIVE && exit != null ? Vec3.atBottomCenterOf(exit) : lastBreath;
        if (toward != null && toward.subtract(player.position()).horizontalDistanceSqr() > 1)
            yaw = GlidePhysics.yaw(toward.x - player.getX(), toward.z - player.getZ());
        inputs.look(Heading.turn(player.getYRot(), yaw, 30), Heading.turn(player.getXRot(), -75, 20))
                .setStrafing(0).setForward(1).setSneaking(false).setSprinting(player.getFoodData().getFoodLevel() > 6);
        player.setYHeadRot(player.getYRot());
        inputs.start(ActionType.JUMP, Action.continuous());
        return Outcome.RUNNING;
    }

    private void tread(EntityPlayerMPFake player) {
        Survival.inputs(player).setForward(0).setStrafing(0).setSprinting(false).setSneaking(false)
                .start(ActionType.JUMP, Action.continuous());
        sprinted = false;
    }

    /** Keeps the feet half a block under the surface. With the key held down the whole time a swimmer bobs from one cell to the next. */
    private void still(EntityPlayerMPFake player) {
        tread(player);
        if (player.getY() > exit.getY() - .65) Survival.inputs(player).start(ActionType.JUMP, null);
    }

    /** Depth of a height below the water surface in the swimmer's column. */
    private static double depth(EntityPlayerMPFake player, double y) {
        int top = WaterCrossing.waterTop(player);
        return top == Integer.MIN_VALUE ? 0 : Math.max(0, top + 0.9 - y);
    }

    private Outcome fail(String why) {
        detail = "swim stopped: " + why;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake player) {
        deliberate.remove(player.getUUID());
        if (cut != null) cut.stop(player);
        cut = null;
        Survival.inputs(player).stopMovement().setSprinting(false).setSneaking(false).start(ActionType.JUMP, null);
    }
}
