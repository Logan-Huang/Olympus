package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * What a player does between jobs: look around, watch whoever comes near or speaks, nod hello and
 * shift its weight. Only look, sneak and a short forward step. This layer acts only on a free agent
 * that has rested for a moment, so any job, reflex, owner stop or pause takes over at once. Work
 * aiming and combat keep their own exact look.
 */
final class Idle {
    // Cumulative cost on the server thread: nanoseconds and calls. Read by the smoke benchmark.
    private static long nanos, calls;
    static long[] cost() { return new long[]{nanos, calls}; }

    private static final int SCAN = 5;
    private static final int AFTER_JUMP = 100;
    private static final float CLOSE = 8f;

    private static final class State {
        final Persona persona;
        final SplittableRandom random;
        final Gaze.Axis yawAxis = new Gaze.Axis(), pitchAxis = new Gaze.Axis();
        int lastTick = Integer.MIN_VALUE;
        Vec3 position;
        float yaw, pitch, rest;
        int quiet, settle;
        float targetYaw, targetPitch;
        int hold, drift;
        ServerPlayer watched;
        int watchFrom, watchUntil, awayUntil;
        ServerPlayer speaker;
        int speakerFrom, speakerUntil;
        ServerPlayer nearbyHuman, nearbyAgent;
        float humanDistance, agentDistance;
        Vec3 step;
        int stepTicks, nextStep;
        boolean forward, sneaking;
        int greetTick = -1;
        ServerPlayer greeting;
        final Map<UUID, Long> greeted = new HashMap<>();

        State(Agent agent) {
            persona = Persona.of(agent);
            random = new SplittableRandom(agent.id().getLeastSignificantBits());
        }
    }

    private final Map<Agent, State> states = new HashMap<>();
    private final Predicate<ServerPlayer> agentPlayer;
    private final BiConsumer<Agent, ServerPlayer> greeted;

    Idle(Predicate<ServerPlayer> agentPlayer, BiConsumer<Agent, ServerPlayer> greeted) {
        this.agentPlayer = agentPlayer;
        this.greeted = greeted;
    }

    void forget(Agent agent) { states.remove(agent); }

    /** Someone spoke to this agent. Turn toward them after a short, natural delay. */
    void attend(Agent agent, ServerPlayer speaker, int tick) {
        if (speaker == null) return;
        var state = states.computeIfAbsent(agent, State::new);
        state.speaker = speaker;
        state.speakerFrom = tick + state.persona.reaction();
        state.speakerUntil = tick + 100 + state.random.nextInt(80);
    }

    /** Return any held key to neutral before a reflex or job reads the inputs this tick. */
    void release(Agent agent, EntityPlayerMPFake player) {
        var state = states.get(agent);
        if (state == null || !state.forward && !state.sneaking) return;
        var inputs = Survival.inputs(player);
        if (state.forward) inputs.setForward(0);
        if (state.sneaking) inputs.setSneaking(false);
        state.forward = state.sneaking = false;
    }

    /**
     * @param free no job, reflex or pending reply holds this player
     * @param roam the agent picks its own spot, so it may take a short step
     */
    void tick(Agent agent, EntityPlayerMPFake player, boolean free, boolean roam, int tick, long day) {
        long start = System.nanoTime();
        try {
            var state = states.computeIfAbsent(agent, State::new);
            boolean continuous = state.lastTick == tick - 1;
            state.lastTick = tick;
            if (!free || !continuous || !player.isAlive() || player.isSleeping()) {
                rest(state, player, continuous ? state.persona.settle() : AFTER_JUMP);
                return;
            }
            if (disturbed(state, player)) {
                record(state, player);
                return;
            }
            if (tick % SCAN == Math.floorMod(agent.hashCode(), SCAN)) scan(state, player);
            if (++state.quiet < state.settle) {
                record(state, player);
                return;
            }
            greet(agent, state, player, tick, day);
            if (!roam || state.greetTick >= 0 || !move(state, player, tick)) look(state, player, tick);
            record(state, player);
        } finally {
            nanos += System.nanoTime() - start;
            calls++;
        }
    }

    private static void rest(State state, EntityPlayerMPFake player, int settle) {
        state.quiet = 0;
        state.settle = settle;
        state.step = null;
        state.greetTick = -1;
        state.greeting = null;
        state.watched = null;
        state.hold = 0;
        state.yawAxis.reset();
        state.pitchAxis.reset();
        record(state, player);
        state.rest = player.getYRot();
    }

    private static void record(State state, EntityPlayerMPFake player) {
        state.position = player.position();
        state.yaw = player.getYRot();
        state.pitch = player.getXRot();
    }

    /** Anything this layer did not cause restarts the pause before it acts again. */
    private boolean disturbed(State state, EntityPlayerMPFake player) {
        if (state.position == null) {
            rest(state, player, AFTER_JUMP);
            return true;
        }
        double moved = player.position().distanceTo(state.position);
        boolean turned = Math.abs(Mth.wrapDegrees(player.getYRot() - state.yaw)) > 0.01f
                || Math.abs(player.getXRot() - state.pitch) > 0.01f;
        boolean busy = player.isUsingItem() || player.isSwinging() || player.containerMenu != player.inventoryMenu
                || !player.onGround() || player.isInLiquid() || player.isPassenger()
                || player.isShiftKeyDown() && state.greetTick < 0
                || state.step == null && (player.zza != 0 || player.xxa != 0);
        if (moved > 1.5) {
            rest(state, player, AFTER_JUMP);
            return true;
        }
        if (turned || busy || state.step == null && moved > 1e-3) {
            // Being pushed or nudged ends a step and asks for a fresh look.
            rest(state, player, Math.max(state.settle, state.persona.settle()));
            return true;
        }
        return false;
    }

    private void scan(State state, EntityPlayerMPFake player) {
        state.nearbyHuman = null;
        state.nearbyAgent = null;
        state.humanDistance = state.agentDistance = Float.MAX_VALUE;
        for (var other : player.level().players()) {
            if (other == player || other.isSpectator() || !other.isAlive()) continue;
            float d = (float) other.position().distanceTo(player.position());
            if (d > 12) continue;
            boolean agent = agentPlayer.test(other);
            if (agent ? d >= state.agentDistance : d >= state.humanDistance) continue;
            if (!player.hasLineOfSight(other)) continue;
            if (agent) {
                state.nearbyAgent = other;
                state.agentDistance = d;
            } else {
                state.nearbyHuman = other;
                state.humanDistance = d;
            }
        }
    }

    private void greet(Agent agent, State state, EntityPlayerMPFake player, int tick, long day) {
        if (state.greetTick < 0) {
            var human = state.nearbyHuman;
            if (human == null || state.humanDistance > CLOSE || !human.isAlive()
                    || state.greeted.getOrDefault(human.getUUID(), -1L) == day) return;
            state.greeted.put(human.getUUID(), day);
            if (state.greeted.size() > 32) {
                var oldest = state.greeted.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            state.greeting = human;
            state.greetTick = tick + state.persona.reaction() + 10;
            return;
        }
        var inputs = Survival.inputs(player);
        int phase = tick - state.greetTick;
        if (phase < 0) return;
        if (phase >= 12 || state.greeting == null || !state.greeting.isAlive() || state.greeting.isRemoved()) {
            if (state.sneaking) inputs.setSneaking(false);
            state.sneaking = false;
            if (phase >= 12 && state.greeting != null && !state.greeting.isRemoved()) {
                Olympus.LOG.info("event=greet agent={} player={}", agent.alias(), state.greeting.getGameProfile().name());
                greeted.accept(agent, state.greeting);
            }
            state.greetTick = -1;
            state.greeting = null;
            return;
        }
        // Two quick crouches, the usual hello between players.
        boolean down = phase % 6 < 3;
        inputs.setSneaking(down);
        state.sneaking = down;
    }

    private void look(State state, EntityPlayerMPFake player, int tick) {
        var eyes = player.getEyePosition();
        Vec3 focus = null;
        if (state.speaker != null && tick >= state.speakerFrom && tick < state.speakerUntil
                && !state.speaker.isRemoved() && state.speaker.level() == player.level()
                && state.speaker.position().distanceTo(player.position()) < 24) {
            focus = state.speaker.getEyePosition();
        } else if (state.greeting != null && !state.greeting.isRemoved()) {
            focus = state.greeting.getEyePosition();
        } else {
            if (tick >= state.speakerUntil) state.speaker = null;
            focus = attention(state, player, tick);
        }
        if (focus != null) {
            var delta = focus.subtract(eyes);
            state.targetYaw = Gaze.yaw(delta.x, delta.z);
            state.targetPitch = Gaze.pitch(delta.x, delta.y, delta.z);
            state.hold = 0;
        } else if (--state.hold <= 0) {
            // A casual look somewhere near where the agent was already facing, slightly downward.
            state.targetYaw = Mth.wrapDegrees(state.rest + (state.random.nextFloat() * 2 - 1) * 75f);
            state.targetPitch = -6 + state.random.nextFloat() * 22;
            state.hold = state.persona.glance() / 2 + state.random.nextInt(state.persona.glance());
            state.drift = 0;
        } else if (++state.drift >= 18 + state.random.nextInt(20)) {
            // Nobody holds the mouse perfectly still.
            state.targetYaw = Mth.wrapDegrees(state.targetYaw + (state.random.nextFloat() * 2 - 1) * 3f);
            state.targetPitch = Math.clamp(state.targetPitch + (state.random.nextFloat() * 2 - 1) * 2f, -30f, 40f);
            state.drift = 0;
        }
        float speed = Gaze.speed(state.persona.turnRate());
        float yaw = state.yawAxis.step(player.getYRot(), state.targetYaw, speed, true);
        float pitch = state.pitchAxis.step(player.getXRot(), state.targetPitch, speed * 0.6f, false);
        if (yaw == player.getYRot() && pitch == player.getXRot()) return;
        Survival.inputs(player).look(yaw, Math.clamp(pitch, -90f, 90f));
        player.setYHeadRot(player.getYRot());
    }

    /** Watch a nearby person most of the time, glance away now and then, and notice teammates. */
    private Vec3 attention(State state, EntityPlayerMPFake player, int tick) {
        var human = state.nearbyHuman;
        if (human != null && state.humanDistance <= CLOSE && !human.isRemoved()) {
            if (state.watched != human) {
                state.watched = human;
                state.watchFrom = tick + state.persona.reaction();
                state.watchUntil = state.watchFrom + 50 + state.random.nextInt(70);
                state.awayUntil = 0;
            }
            if (tick < state.watchFrom) return null;
            if (tick < state.watchUntil) return human.getEyePosition();
            if (state.awayUntil == 0) {
                // A short glance elsewhere. Closer people hold attention longer.
                state.awayUntil = tick + (state.humanDistance < 3.5f ? 8 : 14) + state.random.nextInt(24);
                state.hold = 0;
                state.rest = player.getYRot();
            }
            if (tick < state.awayUntil) return null;
            state.watchUntil = tick + 50 + state.random.nextInt((int) (40 + 60 * state.persona.curiosity()));
            state.awayUntil = 0;
            return human.getEyePosition();
        }
        state.watched = null;
        var agent = state.nearbyAgent;
        if (agent != null && state.agentDistance <= 6 && state.hold <= 1
                && state.random.nextFloat() < state.persona.curiosity() * 0.35f) {
            state.hold = state.persona.glance() / 2;
            var delta = agent.getEyePosition().subtract(player.getEyePosition());
            state.targetYaw = Gaze.yaw(delta.x, delta.z);
            state.targetPitch = Gaze.pitch(delta.x, delta.y, delta.z);
        }
        return null;
    }

    /** Shift a step or two now and then, and make room when someone stands on top of us.
     * Returns true while a step steers the look. */
    private boolean move(State state, EntityPlayerMPFake player, int tick) {
        var inputs = Survival.inputs(player);
        if (state.step != null) {
            var delta = state.step.subtract(player.position());
            double distance = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
            if (distance < 0.3 || ++state.stepTicks > 40) {
                inputs.setForward(0);
                state.forward = false;
                state.step = null;
                state.nextStep = tick + state.persona.restless() + state.random.nextInt(200);
                state.rest = player.getYRot();
                return false;
            }
            float yaw = Gaze.yaw(delta.x, delta.z);
            float turned = state.yawAxis.step(player.getYRot(), yaw, Gaze.speed(state.persona.turnRate() + 4), true);
            inputs.look(turned, player.getXRot());
            player.setYHeadRot(player.getYRot());
            boolean aligned = Math.abs(Mth.wrapDegrees(yaw - turned)) < 25;
            inputs.setForward(aligned ? 0.55f : 0);
            state.forward = aligned;
            state.targetYaw = turned;
            state.hold = 20;
            return true;
        }
        boolean crowded = state.nearbyAgent != null && state.agentDistance < 1.1f
                || state.nearbyHuman != null && state.humanDistance < 1.1f;
        if (state.nextStep == 0) state.nextStep = tick + state.persona.restless() / 2 + state.random.nextInt(state.persona.restless());
        if (!crowded && tick < state.nextStep) return false;
        if (state.nearbyHuman != null && state.humanDistance < CLOSE && !crowded) {
            state.nextStep = tick + 200;
            return false;
        }
        var away = crowded ? player.position().subtract((state.agentDistance < state.humanDistance
                ? state.nearbyAgent : state.nearbyHuman).position()) : null;
        double heading = away != null && away.horizontalDistanceSqr() > 1e-4
                ? Math.atan2(away.z, away.x) + (state.random.nextFloat() - 0.5f) * 1.2f
                : state.random.nextFloat() * Math.PI * 2;
        int length = 1 + state.random.nextInt(2);
        var target = footing(player, heading, length);
        state.nextStep = tick + (target == null ? 120 : state.persona.restless());
        if (target != null) {
            state.step = target;
            state.stepTicks = 0;
        }
        return false;
    }

    /** A level, dry, open spot within reach that the agent can see. Never a ledge or a hazard. */
    private static Vec3 footing(EntityPlayerMPFake player, double heading, int length) {
        var level = player.level();
        var feet = player.blockPosition();
        BlockPos last = null;
        for (int i = 1; i <= length; i++) {
            var cell = BlockPos.containing(player.getX() + Math.cos(heading) * i, feet.getY(), player.getZ() + Math.sin(heading) * i);
            if (cell.equals(feet) || cell.equals(last)) continue;
            var floor = cell.below();
            var ground = level.getBlockState(floor);
            if (!ground.isFaceSturdy(level, floor, Direction.UP) || ground.is(Blocks.MAGMA_BLOCK)
                    || ground.is(BlockTags.CAMPFIRES) || !Protection.permits(player, cell)) return null;
            for (var space : new BlockPos[]{cell, cell.above()}) {
                var state = level.getBlockState(space);
                if (!state.getCollisionShape(level, space).isEmpty() || !state.getFluidState().isEmpty()
                        || state.is(BlockTags.FIRE) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.CACTUS)
                        || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.COBWEB)) return null;
            }
            last = cell;
        }
        if (last == null || !Sight.sees(player, last.below())) return null;
        return Vec3.atBottomCenterOf(last);
    }
}
