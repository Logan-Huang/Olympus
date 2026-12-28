package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/**
 * A log or sapling often comes to rest on the crown it fell from, above head height.
 * Like a person, knock it down: break the one natural leaf it lies on with a real,
 * aimed swing, from where we stand. Never a placed leaf, never an unseen face, never
 * inside a yard or a build. The item then falls under vanilla physics.
 */
final class LeafShake implements Skill {
    /** Leaves one opening may break: enough to push two cells into a low crown and look. */
    private static final int LIMIT = 5;
    private final Claims claims;
    private final int limit;
    /** The log being felled. Wild growth in front of it may be cut away too. */
    private BlockPos behind;
    /** The growth is around our own head, so the crosshair starts inside it. */
    private boolean tangled;
    private BlockPos target;
    private BlockState expected;
    private Vec3 aim;
    private Direction face;
    private float progress;
    private int ticks;
    private int shakes;
    private int misses;
    /** Leaves we could not open. Never swing at the same one twice. */
    private final java.util.Set<BlockPos> refused = new java.util.HashSet<>();
    /** The cut ended for a reason that has nothing to do with the leaf: a fight, a meal, a hole, another order. */
    static final String AWAY = "called away";

    LeafShake(Claims claims) {
        this(claims, LIMIT);
    }

    private LeafShake(Claims claims, int limit) {
        this.claims = claims;
        this.limit = limit;
    }

    static LeafShake forForks(Claims claims) { return new LeafShake(claims, 16); }

    /** Opens the way to one log of a tree being felled, through moss, vines and tufts as well as leaves. */
    static LeafShake toward(Claims claims, BlockPos log) {
        var shake = new LeafShake(claims, 8);
        shake.behind = log.immutable();
        return shake;
    }

    boolean active() { return target != null; }
    int shakes() { return shakes; }
    boolean spent() { return shakes >= limit; }

    /** The visible item rests on a natural leaf above step height, and a face of that leaf is in reach. */
    boolean begin(EntityPlayerMPFake p, ItemEntity drop) {
        if (target != null || spent() || !drop.isAlive() || !drop.onGround() || !p.onGround()
                || p.isInLiquid() || p.containerMenu != p.inventoryMenu || drop.getY() < p.getY() + 1.2
                || !Recovery.visible(p, drop)) return false;
        return open(p, BlockPos.containing(drop.getX(), drop.getY() - 0.05, drop.getZ()));
    }

    /** Open one witnessed natural leaf above our feet, such as the one hiding the top of a trunk. */
    boolean clear(EntityPlayerMPFake p, BlockPos leaf) {
        return clear(p, leaf, null);
    }

    boolean clear(EntityPlayerMPFake p, BlockPos leaf, Vec3 sightline) {
        if (target != null || spent() || !p.onGround() || p.isInLiquid()
                || p.containerMenu != p.inventoryMenu || leaf.getY() < p.getBlockY()) return false;
        return open(p, leaf, sightline);
    }

    /** Cut the growth we stand in before trying to look past it. */
    boolean untangle(EntityPlayerMPFake p) {
        if (behind == null || target != null || spent() || !p.onGround() || p.isInLiquid()
                || p.containerMenu != p.inventoryMenu) return false;
        var cell = BlockPos.containing(p.getEyePosition());
        if (refuses(cell) || claims.inYard(cell) || claims.building(cell) || Sight.tangled(p) == null
                || !claims.acquire(p, cell, this)) return false;
        start(cell, p.level().getBlockState(cell), p.getEyePosition());
        tangled = true;
        return true;
    }

    private boolean open(EntityPlayerMPFake p, BlockPos leaf) {
        return open(p, leaf, null);
    }

    private boolean open(EntityPlayerMPFake p, BlockPos leaf, Vec3 sightline) {
        if (refuses(leaf) || !Protection.permits(p, leaf) || claims.inYard(leaf) || claims.building(leaf)
                || !p.isWithinBlockInteractionRange(leaf, 0)) return false;
        // Judge only a block we can see: a face of it must be the first thing our ray hits.
        var point = face(p, leaf);
        // A fork may be visible through a narrow diagonal slot. Preserve a
        // witnessed ray through that slot when it only grazes the leaf.
        if (point == null && sightline != null && Sight.hits(Sight.ray(p, sightline, Sight.RANGE), leaf))
            point = sightline;
        if (point == null) return false;
        var state = p.level().getBlockState(leaf);
        // A creeper farther off may belong to a wall. The rest is ordinary undergrowth.
        boolean curtain = behind != null && Sight.curtain(state)
                && (!state.is(net.minecraft.world.level.block.Blocks.VINE) || leaf.distChessboard(behind) <= 3);
        if (!curtain && !natural(state) || !claims.acquire(p, leaf, this)) return false;
        start(leaf, state, point);
        return true;
    }

    private void start(BlockPos cell, BlockState state, Vec3 point) {
        target = cell.immutable();
        expected = state;
        aim = point;
        face = null;
        tangled = false;
        progress = 0;
        ticks = 0;
        misses = 0;
        shakes++;
    }

    /** The first block our sight line meets on the way to a column, at head and then at
     * waist height, when it lies within {@code radius} of that column and not below our feet.
     * Only the block a ray actually hits; whether it is a natural leaf is judged by clear(). */
    static BlockPos inTheWay(EntityPlayerMPFake p, BlockPos column, int radius) {
        for (double y : new double[] {p.getEyeY(), p.getY() + 0.5}) {
            var hit = Sight.ray(p, new Vec3(column.getX() + .5, y, column.getZ() + .5), Sight.RANGE);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.isInside()) continue;
            var pos = hit.getBlockPos();
            if (pos.getY() < p.getBlockY() || Math.abs(pos.getX() - column.getX()) > radius
                    || Math.abs(pos.getZ() - column.getZ()) > radius) continue;
            return pos.immutable();
        }
        return null;
    }

    /** Prefer the underside, which is what a player below the crown actually sees. */
    private static Vec3 face(EntityPlayerMPFake p, BlockPos leaf) {
        var candidates = new Vec3[] {
                Vec3.atBottomCenterOf(leaf).add(0, 0.01, 0),
                Vec3.atCenterOf(leaf),
                Vec3.atCenterOf(leaf).add(0.49 * Math.signum(p.getX() - leaf.getX() - 0.5), 0, 0),
                Vec3.atCenterOf(leaf).add(0, 0, 0.49 * Math.signum(p.getZ() - leaf.getZ() - 0.5))};
        for (var point : candidates) if (Sight.hits(Sight.ray(p, point, Sight.RANGE), leaf)) return point;
        return null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 60) return finish(p, "too long");
        if (!p.onGround() || p.isInLiquid()) return finish(p, "not standing");
        if (!Protection.permits(p, target) || claims.inYard(target) || claims.building(target) || !claims.acquire(p, target, this))
            return finish(p, "not free");
        var now = p.level().getBlockState(target);
        if (!same(expected, now)) return finish(p, now.is(expected.getBlock()) ? "changed state" : "another block");
        expected = now;
        // Let a walk's momentum settle so the crosshair holds on the leaf.
        if (face == null && ticks < 20 && p.getDeltaMovement().horizontalDistance() > 0.03) {
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        var hit = tangled ? Sight.tangled(p) : Sight.aim(p, target, aim);
        if (tangled && hit == null) return finish(p, "no clear sight");
        if (hit == null) {
            // A rounded view angle can graze a neighbour. Re-aim at another visible face.
            var other = face(p, target);
            if (other == null || ++misses > 6) return finish(p, "no clear sight");
            aim = other;
            return Outcome.RUNNING;
        }
        float rate = expected.getDestroyProgress(p, p.level(), target);
        // Hanging moss has no hardness at all, so its rate is infinite: gone at the first touch.
        if (Float.isNaN(rate) || rate <= 0) return finish(p, "too hard");
        if (face == null) {
            face = hit.getDirection();
            send(p, Action.START_DESTROY_BLOCK);
            if (rate >= 1) {
                p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                face = null;
                return finish(p, p.level().getBlockState(target).isAir() ? null : "still there");
            }
        }
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        progress += rate;
        if (progress < 1) return Outcome.RUNNING;
        send(p, Action.STOP_DESTROY_BLOCK);
        face = null;
        return finish(p, p.level().getBlockState(target).isAir() ? null : "still there");
    }

    /** @param why what kept the leaf closed, null when it is open */
    private Outcome finish(EntityPlayerMPFake p, String why) {
        if (face != null) send(p, Action.ABORT_DESTROY_BLOCK);
        face = null;
        if (target != null) {
            Olympus.LOG.info("event=leaf_shake agent={} at={} opened={} why=\"{}\" ticks={}", p.getScoreboardName(), target.toShortString(), why == null, why == null ? "" : why, ticks);
            over(target, why);
            if (why == null) HoleWatch.opened(p);
            claims.release(this);
        }
        target = null;
        return why == null ? Outcome.SUCCESS : Outcome.FAILED;
    }

    /**
     * Whoever is called away in the middle of a cut may go on with that leaf later. It has still used up one of the few that may be
     * opened here, so this comes to an end too.
     */
    void over(BlockPos leaf, String why) { if (why != null && !why.equals(AWAY)) refused.add(leaf); }
    boolean refuses(BlockPos leaf) { return refused.contains(leaf); }

    @Override public void stop(EntityPlayerMPFake p) {
        if (target != null) finish(p, AWAY);
    }

    @Override public String detail() { return "opening natural leaves"; }

    private void send(EntityPlayerMPFake p, Action action) {
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, target, face == null ? Direction.DOWN : face, 0));
    }

    /** A leaf counts its way to the next log anew as soon as a trunk falls. It is still the leaf in hand, and the cut goes on. */
    static boolean same(BlockState began, BlockState now) {
        return began == now || began.is(now.getBlock()) && began.hasProperty(BlockStateProperties.DISTANCE)
                && began.setValue(BlockStateProperties.DISTANCE, 1) == now.setValue(BlockStateProperties.DISTANCE, 1);
    }

    static boolean natural(BlockState state) {
        return state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                && state.getFluidState().isEmpty();
    }
}
