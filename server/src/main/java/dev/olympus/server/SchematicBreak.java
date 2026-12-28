package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Break one block on the site with the worker's best tool, by the same start, swing and stop packets a
 * client sends, then pick up what dropped. Success means the cell is empty. Drops are never invented.
 */
final class SchematicBreak implements Skill {
    private final Claims claims;
    private final BlockPos pos;
    private final java.util.function.Predicate<BlockPos> hole;
    private BlockState seen;
    private Direction side;
    private ItemStack tool;
    private float progress;
    private int ticks, collecting, after = Integer.MIN_VALUE;
    private Navigator route;
    private String detail;
    private boolean snowOnly, onward, light, byHand;
    private final SandSlide slide = new SandSlide();
    private java.util.function.BooleanSupplier slides = () -> false;
    private BlockState required;

    SchematicBreak only(BlockState state) {
        required = state;
        return this;
    }

    /** Off the ground with what lies loose on it, see {@link LooseCover}, and nothing else. */
    SchematicBreak snowOnly() {
        snowOnly = true;
        return this;
    }

    /** One of many in a row. Nobody stops for what drops: it is not worth it, or a walk over the ground picks it all up later. */
    SchematicBreak onward() {
        onward = true;
        return this;
    }

    /** Sand and gravel come after. The cell is clear when nothing more follows, and until then the cut goes on. */
    SchematicBreak until(java.util.function.BooleanSupplier slides) {
        this.slides = slides;
        return this;
    }

    /** With whatever is in the hand. Without the tool for it the block breaks slowly and leaves nothing, as for every player. */
    SchematicBreak byHand() {
        byHand = true;
        return this;
    }

    /** Not before this tick. The game itself pauses between two blocks while the button is held down, see {@link #rest}. */
    SchematicBreak after(int tick) {
        after = tick;
        return this;
    }

    /** Ticks until the next stroke. What comes out at the first blow needs no pause. */
    int rest() { return light ? ClickPace.GAP : Seam.PAUSE; }

    SchematicBreak(Claims claims, BlockPos pos) { this(claims, pos, at -> false); }

    /** {@code hole} knows places without a way back up. */
    SchematicBreak(Claims claims, BlockPos pos, java.util.function.Predicate<BlockPos> hole) {
        this.claims = claims;
        this.hole = hole;
        this.pos = pos.immutable();
        detail = "clearing " + pos.toShortString();
    }

    BlockPos position() { return pos; }
    /** What stood in the cell before the cut, or null when it was empty already. */
    BlockState broken() { return seen; }

    /** Best tool slot for a state, or a free or harmless slot when no tool is better than a hand. */
    static int tool(EntityPlayerMPFake p, BlockState state) {
        var inv = p.getInventory();
        int best = -1;
        float speed = 1;
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            float s = stack.getDestroySpeed(state);
            boolean drops = !state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state);
            if (s > speed && drops) { speed = s; best = i; }
        }
        if (best >= 0) return best;
        int free = inv.getFreeSlot();
        if (free >= 0) return free;
        for (int i = 0; i < 36; i++) if (!inv.getItem(i).isDamageableItem()) return i;
        return -1;
    }

    private static boolean carries(EntityPlayerMPFake p, BlockState state) {
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isCorrectToolForDrops(state)) return true;
        return false;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (collecting > 0) return collect(p);
        var level = p.level();
        var state = level.getBlockState(pos);
        if (slide.look(state.isAir()) == SandSlide.Next.WAIT) return Outcome.RUNNING;
        if (required != null && state != required) {
            if (side != null) abort(p);
            return state.isAir() ? Outcome.SUCCESS : fail("work surface changed");
        }
        // If someone replaced the layer while the builder was walking or
        // swinging, never continue the cut into the replacement block.
        if (snowOnly && !LooseCover.on(state)) {
            if (side != null) abort(p);
            return Outcome.SUCCESS;
        }
        if (state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty() && state.getDestroySpeed(level, pos) == 0
                && state.getShape(level, pos).isEmpty()) {
            return Outcome.SUCCESS;
        }
        if (side == null && level.getServer().getTickCount() < after) return Outcome.RUNNING;
        if (++ticks > 600 || !p.isAlive() || p.containerMenu != p.inventoryMenu || !Protection.permits(p, pos)
                || !claims.acquire(p, pos, this)) return fail("unsafe or reserved cut");
        if (seen != null && state != seen) {
            abort(p);
            seen = null;
        }
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness < 0) return fail("unbreakable " + SchematicPlan.path(state.getBlock()));
        if (!state.getFluidState().isEmpty() && state.getShape(level, pos).isEmpty()) return fail("fluid in the way");
        var shape = state.getShape(level, pos);
        var center = shape.isEmpty() ? Vec3.atCenterOf(pos) : shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ());
        var hit = Sight.aim(p, pos, center);
        if (hit == null) for (var d : Direction.values()) {
            hit = Sight.aim(p, pos, center.add(d.getUnitVec3().scale(0.45)));
            if (hit != null) break;
        }
        if (hit == null) return fail("cannot see " + pos.toShortString());
        // A tool for it has come into the pack in the middle of the cut. Eighty ticks by hand are twelve with that.
        if (byHand && side != null && state.requiresCorrectToolForDrops() && !p.hasCorrectToolForDrops(state) && carries(p, state)) abort(p);
        if (side == null) {
            int slot = tool(p, state);
            if (slot < 0 || !Craft.select(p, slot)) return fail("no free hand");
            // A hand can clear a snow layer in survival, forfeiting its drops.
            if (!snowOnly && !byHand && state.requiresCorrectToolForDrops() && !p.hasCorrectToolForDrops(state))
                return fail("needs a tool for " + SchematicPlan.path(state.getBlock()));
            tool = p.getMainHandItem().copy();
            seen = state;
            side = hit.getDirection();
            progress = 0;
            send(p, Action.START_DESTROY_BLOCK);
            if (state.getDestroyProgress(p, level, pos) >= 1) {
                p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                side = null;
                light = true;
                return finish(p);
            }
        } else {
            if (!ItemStack.isSameItemSameComponents(tool, p.getMainHandItem())) {
                abort(p);
                return fail("tool changed");
            }
            progress += state.getDestroyProgress(p, level, pos);
        }
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (progress < 1) return Outcome.RUNNING;
        send(p, Action.STOP_DESTROY_BLOCK);
        side = null;
        return finish(p);
    }

    private Outcome finish(EntityPlayerMPFake p) {
        if (snowOnly) return p.level().getBlockState(pos).isAir() ? Outcome.SUCCESS : fail("snow still present");
        if (!p.level().getBlockState(pos).isAir() && !p.level().getBlockState(pos).canBeReplaced())
            return fail("break rejected at " + pos.toShortString());
        if (onward) {
            return switch (slide.dug(slides.getAsBoolean())) {
                case CLEAR -> done(p);
                case LATER -> fail("more sand comes down at " + pos.toShortString());
                default -> Outcome.RUNNING;
            };
        }
        // Cleanup forgets this support only when the child returns success. Hold the
        // cell through pickup so another worker cannot rebuild it in the meantime.
        // stop() releases the claim on success, interruption and failure.
        collecting = 60;
        return Outcome.RUNNING;
    }

    /** Walk over the fresh drops from this cell. Anything unreachable stays for the next pass. */
    private Outcome collect(EntityPlayerMPFake p) {
        if (--collecting <= 0) return done(p);
        // Only what is as fresh as this cut. Of what lies about from others nobody waits for the last piece.
        int fresh = 61 - collecting;
        var drops = p.level().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2.5), e -> e.isAlive() && e.getAge() <= fresh);
        if (drops.isEmpty()) return collecting < 50 ? done(p) : Outcome.RUNNING;
        var near = drops.stream().min(java.util.Comparator.comparingDouble(p::distanceToSqr)).orElseThrow();
        // A drop at the bottom of a hole stays there. Whoever fills the hole needs no digger in it.
        if (near.getBlockY() < p.getBlockY() - 1 && hole.test(near.blockPosition())) return done(p);
        if (p.distanceToSqr(near) < 1.2) return Outcome.RUNNING;
        if (route == null) route = new Navigator();
        var result = route.tick(p, near.position(), 0.6);
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) return Outcome.RUNNING;
        return done(p);
    }

    private Outcome done(EntityPlayerMPFake p) {
        if (route != null) route.stop(p);
        route = null;
        var now = p.level().getBlockState(pos);
        if (!now.isAir() && !now.canBeReplaced()) return fail("cell occupied again at " + pos.toShortString());
        detail = "cleared " + pos.toShortString();
        return Outcome.SUCCESS;
    }

    private void send(EntityPlayerMPFake p, Action action) {
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, pos, side, 0));
    }

    private void abort(EntityPlayerMPFake p) {
        if (side != null) send(p, Action.ABORT_DESTROY_BLOCK);
        side = null;
        progress = 0;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        ticks = 0;
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        abort(p);
        if (route != null) route.stop(p);
        route = null;
        claims.release(this);
    }
}
