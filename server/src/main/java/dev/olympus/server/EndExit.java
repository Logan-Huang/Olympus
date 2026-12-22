package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Leave the End through the exit portal on the main island's fountain by walking off its bedrock rim into
 * the portal. The first exit shows the credits; a real client then asks to respawn, so the agent sends the
 * same respawn request and loaded receipt and arrives at its Overworld spawn.
 */
final class EndExit implements Skill {
    private enum Stage { LOOK, APPROACH, STEP, CREDITS }

    private final EndTrail trail = new EndTrail();
    private final EndSight sight = new EndSight(EndSight.Want.PORTAL);
    private Stage stage = Stage.LOOK;
    private BlockPos portal;
    private BlockPos rim;
    private EndMove move;
    private boolean requested;
    private int ticks, stageTicks, sweeps, approaches;
    private String detail = "looking for the exit portal";

    /** For {@link Tasks}: the replacement entity after the credits or a plain exit is this job's arrival. */
    @Override public boolean crossed(EntityPlayerMPFake player) {
        return player.level().dimension() == Level.OVERWORLD && (requested || stage == Stage.STEP || stage == Stage.CREDITS);
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        ticks++;
        stageTicks++;
        if (player.level().dimension() == Level.OVERWORLD && (requested || stage == Stage.STEP)) {
            Olympus.LOG.info("event=end_exit stage=home agent={} at={} credits={}", player.getScoreboardName(),
                    player.blockPosition().toShortString(), requested);
            detail = "back in the Overworld";
            return Outcome.SUCCESS;
        }
        if (player.wonGame || player.isRemoved() && player.level().dimension() == Level.END) {
            // The credits removed the player from the End. Ask to respawn, as the client does after them.
            if (!requested) {
                requested = true;
                stage = Stage.CREDITS;
                Olympus.LOG.info("event=end_exit stage=credits agent={}", player.getScoreboardName());
                var listener = player.connection;
                listener.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                listener.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            }
            return stageTicks > 200 ? fail("respawn after the credits did not happen") : Outcome.RUNNING;
        }
        if (ticks > 6000) return fail("could not reach the exit portal");
        if (player.level().dimension() != Level.END) return fail("not in the End");
        return switch (stage) {
            case LOOK -> look(player);
            case APPROACH -> approach(player);
            case STEP -> step(player);
            case CREDITS -> Outcome.RUNNING;
        };
    }

    private Outcome look(EntityPlayerMPFake player) {
        if (!player.onGround()) return Outcome.RUNNING;
        Survival.inputs(player).stopMovement();
        boolean swept = sight.scan(player);
        EnderGaze.avert(player);
        if (!swept) return Outcome.RUNNING;
        if (sight.portal() == null) {
            if (++sweeps >= 3) return fail("no exit portal in sight");
            sight.lookHarder();
            return Outcome.RUNNING;
        }
        trail.arrive(EndView.point(player.blockPosition()));
        portal = sight.portal();
        Olympus.LOG.info("event=end_exit stage=found agent={} portal={} seen={}", player.getScoreboardName(),
                portal.toShortString(), sight.portals().size());
        stage = Stage.APPROACH;
        stageTicks = 0;
        return Outcome.RUNNING;
    }

    /**
     * Walk toward the nearest seen portal block, one level above it, until the planner stops at the rim
     * because the floor ahead is the portal itself. Then look down at the floor around and step in.
     */
    private Outcome approach(EntityPlayerMPFake player) {
        if (move == null) move = new EndMove(trail, portal.above(), false, 400, 1);
        var result = move.tick(player);
        detail = move.detail();
        if (result == Outcome.RUNNING) return result;
        move.stop(player);
        String why = detail;
        move = null;
        if (!player.onGround()) return Outcome.RUNNING;
        var here = player.blockPosition();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (dx != 0 || dz != 0) sight.check(player, here.offset(dx, -1, dz));
        BlockPos edge = null;
        for (var seen : sight.portals()) {
            if (Math.abs(seen.getX() - here.getX()) > 1 || Math.abs(seen.getZ() - here.getZ()) > 1
                    || seen.getY() < here.getY() - 2 || seen.getY() > here.getY()) continue;
            if (edge == null || seen.distSqr(here) < edge.distSqr(here)) edge = seen;
        }
        if (edge == null) {
            if (++approaches > 3) return fail("cannot reach the fountain: " + why);
            portal = sight.portal();
            return Outcome.RUNNING;
        }
        portal = edge;
        rim = here;
        Olympus.LOG.info("event=end_exit stage=rim agent={} rim={} portal={}", player.getScoreboardName(),
                rim.toShortString(), portal.toShortString());
        stage = Stage.STEP;
        stageTicks = 0;
        detail = "stepping into the exit portal";
        return Outcome.RUNNING;
    }

    private Outcome step(EntityPlayerMPFake player) {
        if (!player.level().getBlockState(portal).is(Blocks.END_PORTAL)) return fail("the exit portal is closed");
        if (stageTicks > 100) return fail("did not enter the exit portal");
        var delta = Vec3.atBottomCenterOf(portal).subtract(player.position());
        Survival.inputs(player).setSneaking(false);
        EndMove.steer(player, delta, 0.5f);
        return Outcome.RUNNING;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public int step() { return stage.ordinal(); }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (stage == Stage.CREDITS || stage == Stage.STEP) return false;
        if (move != null) move.yieldForRetreat(player);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake player) {
        if (move != null) move.stop(player);
        move = null;
        if (!player.isRemoved()) Survival.inputs(player).stopMovement();
    }
}
