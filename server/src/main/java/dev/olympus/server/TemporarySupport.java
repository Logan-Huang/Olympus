package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.phys.Vec3;

/** A single continuous operation. Never infer ownership from the block type or a prior session. */
final class TemporarySupport implements Skill, GameEventListener {
    private enum Stage { SUPPORT, BOARD, BREAK, COLLECT }
    private final Claims claims;
    private final BlockPos target;
    private final String board;
    private final DynamicGameEventListener<TemporarySupport> listener = new DynamicGameEventListener<>(this);
    private EntityPlayerMPFake owner;
    private ServerLevel level;
    private boolean witnessed;
    private boolean changed;
    private int before;
    private int ticks;
    private float progress;
    private Direction side;
    private BlockState deck;
    private Stage stage = Stage.SUPPORT;
    private String detail = "placing temporary dirt";

    TemporarySupport(Claims claims, BlockPos target, String board) {
        this.claims = claims;
        this.target = target.immutable();
        this.board = board;
    }

    @Override public PositionSource getListenerSource() { return new BlockPositionSource(target); }
    @Override public int getListenerRadius() { return 2; }

    /** Even a same-material replacement between two server ticks invalidates this one placement. */
    @Override public boolean handleGameEvent(ServerLevel world, Holder<GameEvent> event, GameEvent.Context context, Vec3 at) {
        var pos = BlockPos.containing(at);
        if (world != level || pos.distManhattan(target) > 1) return false;
        // Do not break something newly attached by another player, even if the support survived.
        if (stage == Stage.BOARD && pos.equals(target.above()) && event == GameEvent.BLOCK_PLACE
                && context.sourceEntity() == owner) return false;
        if (pos.equals(target) && event == GameEvent.BLOCK_PLACE && !witnessed
                && stage == Stage.SUPPORT && context.sourceEntity() == owner
                && context.affectedState() != null && context.affectedState().is(Blocks.DIRT)) witnessed = true;
        else if (event == GameEvent.BLOCK_PLACE || event == GameEvent.BLOCK_DESTROY || event == GameEvent.BLOCK_CHANGE) {
            changed = true;
        }
        return false;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 100 || !Farm.ready(player) || !player.onGround()
                || !Protection.permits(player, target) || !Protection.permits(player, target.above())
                || !Protection.permits(player, target.below())) return fail("unsafe or interrupted");
        if (stage == Stage.SUPPORT) {
            var floor = Sight.aim(player, target.below(), Vec3.atBottomCenterOf(target).add(0, -0.01, 0));
            if (floor == null || floor.getDirection() != Direction.UP || !player.level().getBlockState(target).isAir()) {
                return fail("ambiguous support location");
            }
            owner = player;
            level = player.level();
            before = player.getInventory().countItem(Items.DIRT);
            listener.add(level);
            if (!placed(player, "dirt", target) || !witnessed || changed || !claims.acquire(player, target, this)) {
                return fail("support ownership unconfirmed");
            }
            detail = "decking over temporary support";
            stage = Stage.BOARD;
            return Outcome.RUNNING;
        }
        if (player != owner || player.level() != level) return fail("lost builder");
        if (stage == Stage.COLLECT) {
            if (player.getInventory().countItem(Items.DIRT) < before) return Outcome.RUNNING;
            Olympus.LOG.info("event=scaffold_recovered agent={} at={}", player.getGameProfile().name(), target);
            return Outcome.SUCCESS;
        }
        var center = Vec3.atBottomCenterOf(target);
        var aim = center.add(player.position().subtract(center).horizontal().normalize().scale(0.42)).add(0, 0.4, 0);
        var hit = Sight.aim(player, target, aim);
        if (!witnessed || changed || hit == null || !level.getBlockState(target).is(Blocks.DIRT)
                || !claims.acquire(player, target, this)) return fail("lost or changed temporary support");
        if (stage == Stage.BOARD) {
            if (Place.support(player, target.above(), true) == null || !placed(player, board, target.above())
                    || !claims.acquire(player, target.above(), this)) {
                return fail("deck not verified");
            }
            deck = level.getBlockState(target.above());
            stage = Stage.BREAK;
            detail = "recovering temporary support";
            return Outcome.RUNNING;
        }
        if (!Sight.sees(player, target.above()) || level.getBlockState(target.above()) != deck) return fail("deck changed");
        if (!player.getMainHandItem().isEmpty() && !MenuActions.read(player.getMainHandItem()).id().equals(board)) {
            return fail("held item changed");
        }
        var dirt = level.getBlockState(target);
        float rate = dirt.getDestroyProgress(player, level, target);
        if (!Float.isFinite(rate) || rate <= 0 || rate >= 1) return fail("unsafe break rate");
        if (side == null) {
            side = hit.getDirection();
            action(player, Action.START_DESTROY_BLOCK);
        } else progress += rate;
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (progress < 1) return Outcome.RUNNING;
        action(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        if (!level.getBlockState(target).isAir()) return fail("support break rejected");
        stage = Stage.COLLECT;
        return Outcome.RUNNING;
    }

    private boolean placed(EntityPlayerMPFake player, String item, BlockPos pos) {
        var place = new Place(claims, item, pos).timber(false);
        try {
            return place.tick(player) == Outcome.SUCCESS;
        } finally {
            place.stop(player);
        }
    }

    private void action(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, target, side, 0));
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake player) {
        if (side != null && player == owner) action(player, Action.ABORT_DESTROY_BLOCK);
        side = null;
        claims.release(this);
        if (level != null) listener.remove(level);
        level = null;
    }
}
