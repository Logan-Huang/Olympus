package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Use an End gateway the survival way. Its opening is a single block high between bedrock plates, too
 * low for a standing or crouching player, so the agent stands level with it three blocks out along an
 * open side (pillaring up if needed) and throws an ender pearl straight into it. The pearl passes the
 * gateway and lands at the exit, and vanilla carries its thrower there.
 */
final class GatewayUse implements Skill {
    static final int STANDOFF = 3;
    private static final int THROWS = 3;

    /** Where each agent last came through a gateway, so it can find its way back. Server thread only. */
    record Passage(BlockPos entered, BlockPos landed, long tick) {}

    private static final Map<UUID, Passage> PASSAGES = new ConcurrentHashMap<>();

    static Passage last(UUID agent) { return PASSAGES.get(agent); }

    private enum Stage { LOOK, CLIMB, THROW, FLIGHT }

    private final EndTrail trail = new EndTrail();
    private final EndSight sight = new EndSight(EndSight.Want.GATEWAY);
    private Stage stage = Stage.LOOK;
    private BlockPos gateway;
    private BlockPos stance;
    private EndMove move;
    private Vec3 thrownAt;
    private int ticks, stageTicks, sweeps, thrown;
    private String detail = "looking for an End gateway";

    /** Feet cell three blocks out along a horizontal side, level with the opening. */
    static BlockPos stance(BlockPos gateway, Direction side) {
        return gateway.relative(side, STANDOFF).below();
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        ticks++;
        stageTicks++;
        if (ticks > 6000) return fail("gave up on the gateway");
        if (player.level().dimension() != Level.END) return fail("not in the End");
        return switch (stage) {
            case LOOK -> look(player);
            case CLIMB -> climb(player);
            case THROW -> aim(player);
            case FLIGHT -> flight(player);
        };
    }

    private Outcome look(EntityPlayerMPFake player) {
        if (pearls(player) < 0) return fail("need an ender pearl to enter the gateway");
        if (!player.onGround()) return Outcome.RUNNING;
        Survival.inputs(player).stopMovement();
        boolean swept = sight.scan(player);
        EnderGaze.avert(player);
        if (!swept) return Outcome.RUNNING;
        if (sight.gateway() == null) {
            if (++sweeps >= 3) return fail("no End gateway in sight");
            sight.lookHarder();
            return Outcome.RUNNING;
        }
        gateway = sight.gateway();
        trail.arrive(EndView.point(player.blockPosition()));
        var view = new EndView(player, trail);
        Direction best = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var near = gateway.relative(side);
            var far = gateway.relative(side, 2);
            // The tunnel cells must be visibly open; a vanilla gateway's sides always are.
            if (view.at(near.getX(), near.getY(), near.getZ()) == VoidSafety.Cell.SOLID
                    || view.at(far.getX(), far.getY(), far.getZ()) == VoidSafety.Cell.SOLID) continue;
            if (best == null || stance(gateway, side).distSqr(player.blockPosition())
                    < stance(gateway, best).distSqr(player.blockPosition())) best = side;
        }
        if (best == null) return fail("the gateway's sides are blocked");
        stance = stance(gateway, best);
        Olympus.LOG.info("event=end_gateway stage=found agent={} gateway={} stance={}", player.getScoreboardName(),
                gateway.toShortString(), stance.toShortString());
        stage = Stage.CLIMB;
        stageTicks = 0;
        detail = "climbing level with the gateway";
        return Outcome.RUNNING;
    }

    private Outcome climb(EntityPlayerMPFake player) {
        if (move == null) move = new EndMove(trail, stance, false, 300);
        var result = move.tick(player);
        detail = move.detail();
        if (result == Outcome.RUNNING) return result;
        move.stop(player);
        move = null;
        if (result == Outcome.FAILED) return fail("cannot reach a throwing stance: " + detail);
        stage = Stage.THROW;
        stageTicks = 0;
        return Outcome.RUNNING;
    }

    private Outcome aim(EntityPlayerMPFake player) {
        var input = Survival.inputs(player);
        input.stopMovement();
        if (!player.onGround() || player.getDeltaMovement().horizontalDistance() > 0.01) return Outcome.RUNNING;
        if (player.getCooldowns().isOnCooldown(Items.ENDER_PEARL.getDefaultInstance())) return Outcome.RUNNING;
        if (!world(player).getBlockState(gateway).is(Blocks.END_GATEWAY)) return fail("the gateway is gone");
        int slot = pearls(player);
        if (slot < 0) return fail("out of ender pearls");
        var target = Vec3.atCenterOf(gateway);
        var hit = Sight.ray(player, target);
        if (!Sight.hits(hit, gateway)) return fail("cannot see into the gateway");
        if (!Craft.select(player, slot) || !player.getMainHandItem().is(Items.ENDER_PEARL)) return fail("cannot hold a pearl");
        input.lookAt(target);
        player.setYHeadRot(player.getYRot());
        if (EnderGaze.risky(player)) {
            EnderGaze.avert(player);
            detail = "waiting for an enderman to move out of the throw";
            return Outcome.RUNNING;
        }
        thrownAt = player.position();
        player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, player.getYRot(), player.getXRot()));
        thrown++;
        Olympus.LOG.info("event=end_gateway stage=throw agent={} from={} yaw={} pitch={} throw={}", player.getScoreboardName(),
                player.blockPosition().toShortString(), Math.round(player.getYRot()), Math.round(player.getXRot()), thrown);
        stage = Stage.FLIGHT;
        stageTicks = 0;
        detail = "pearl thrown into the gateway";
        return Outcome.RUNNING;
    }

    private Outcome flight(EntityPlayerMPFake player) {
        Survival.inputs(player).stopMovement();
        if (thrownAt != null && player.position().distanceTo(thrownAt) > 8 && player.onGround()) {
            var landed = player.blockPosition().immutable();
            PASSAGES.put(player.getUUID(), new Passage(gateway, landed, world(player).getGameTime()));
            Olympus.LOG.info("event=end_gateway stage=arrived agent={} gateway={} landed={} health={}",
                    player.getScoreboardName(), gateway.toShortString(), landed.toShortString(), player.getHealth());
            detail = "came through the gateway at " + gateway.toShortString() + " to " + landed.toShortString();
            return Outcome.SUCCESS;
        }
        if (stageTicks < 80) return Outcome.RUNNING;
        if (thrown >= THROWS) return fail("the pearl did not carry me through");
        stage = Stage.THROW;
        stageTicks = 0;
        return Outcome.RUNNING;
    }

    private static Level world(EntityPlayerMPFake player) { return player.level(); }

    private static int pearls(EntityPlayerMPFake player) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++)
            if (player.getInventory().getItem(i).is(Items.ENDER_PEARL)
                    && player.getInventory().getItem(i).getComponentsPatch().isEmpty()) return i;
        return -1;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public int step() { return stage.ordinal(); }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (stage == Stage.FLIGHT) return false;
        if (move != null) move.yieldForRetreat(player);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake player) {
        if (move != null) move.stop(player);
        move = null;
        Survival.inputs(player).stopMovement();
    }
}
