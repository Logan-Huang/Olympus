package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.BlockItemAccess;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Vanilla-predicted placement. Before a click we ask the item what state vanilla would place for the
 * exact player rotation, hit face and hit point, and only click when it matches the target. The click
 * itself is a real use packet from the worker's own inventory. Prediction never changes the world.
 */
final class SchematicPlace {
    private SchematicPlace() {}

    static final double REACH = 4.4;
    static final double EYE = 1.62;

    /** Searches and clicks of every crew on this server. */
    static final ClickStats stats = new ClickStats();
    /** What the last search, or the last click that did not place, ran into. */
    static ClickStats.Miss miss = ClickStats.Miss.NONE;

    /** Height of a slab, stair tread or carpet the feet stand on inside their own cell. */
    static double lift(net.minecraft.world.level.BlockGetter level, BlockPos feet) {
        var shape = level.getBlockState(feet).getCollisionShape(level, feet);
        return shape.isEmpty() ? 0 : Math.min(0.55, shape.max(Direction.Axis.Y));
    }

    static Vec3 eye(net.minecraft.world.level.BlockGetter level, BlockPos stance) {
        return Vec3.atBottomCenterOf(stance).add(0, lift(level, stance) + EYE, 0);
    }

    /** A planned click from a feet cell. support is the clicked block, face its clicked side, foot the {@link CornerStep corner} it takes, or null. */
    record Aim(BlockPos stance, BlockPos support, Direction face, Vec3 point, boolean sneak, Vec3 foot) {
        Aim(BlockPos stance, BlockPos support, Direction face, Vec3 point, boolean sneak) { this(stance, support, face, point, sneak, null); }
    }

    /** Whether a predicted or actual state is on the way to the target. Only placement properties count. */
    static SchematicRules.Progress progress(BlockState want, BlockState have) {
        if (have == null) return SchematicRules.Progress.NONE;
        // Canonical states are immutable. The common exact prediction (including each
        // of the eight robustness probes) needs no string serialization or parsing.
        if (want == have) return SchematicRules.Progress.COMPLETE;
        return SchematicRules.progress(SchematicRules.State.parse(BlockStateParser.serialize(want)),
                SchematicRules.State.parse(BlockStateParser.serialize(have)));
    }

    /** The state vanilla would place for this exact context, or null when it would not place at target. */
    static BlockState predict(EntityPlayerMPFake p, ItemStack stack, BlockHitResult hit, BlockPos target) {
        if (!(stack.getItem() instanceof BlockItem item)) return null;
        var context = item.updatePlacementContext(new BlockPlaceContext(p, InteractionHand.MAIN_HAND, stack, hit));
        if (context == null || !context.canPlace() || !context.getClickedPos().equals(target)) return null;
        var access = (BlockItemAccess) item;
        var state = access.olympus$placementState(context);
        return state != null && access.olympus$canPlace(context, state) ? state : null;
    }

    /** Clicking this block with a block item in hand never opens or toggles anything. */
    static boolean inert(BlockState state) {
        var b = state.getBlock();
        return !state.hasBlockEntity() && !(b instanceof DoorBlock || b instanceof TrapDoorBlock || b instanceof FenceGateBlock
                || b instanceof ButtonBlock || b instanceof LeverBlock || b instanceof DiodeBlock || b instanceof NoteBlock
                || b instanceof BedBlock || b instanceof CakeBlock || b instanceof CandleCakeBlock
                || b instanceof AbstractCauldronBlock || b instanceof ComposterBlock || b instanceof FlowerPotBlock
                || b instanceof RedstoneWireBlock || b instanceof RespawnAnchorBlock || b instanceof CraftingTableBlock
                || b instanceof StonecutterBlock || b instanceof LoomBlock || b instanceof CartographyTableBlock
                || b instanceof GrindstoneBlock || b instanceof SmithingTableBlock || b instanceof AnvilBlock
                || b instanceof DragonEggBlock || b instanceof SweetBerryBushBlock || b instanceof CaveVines
                || b instanceof TntBlock || b instanceof FenceBlock || b instanceof DaylightDetectorBlock);
    }

    /** Stacking blocks that only add to themselves when the worker is not sneaking. */
    static boolean grows(BlockState state) {
        var b = state.getBlock();
        return b instanceof CandleBlock || b instanceof SeaPickleBlock || b instanceof TurtleEggBlock
                || b instanceof FlowerBedBlock || b instanceof LeafLitterBlock;
    }

    private static final Direction[] SIDES = Direction.values();
    private static final boolean[] STANDING = {false}, CROUCHING = {true}, EITHER = {true, false};

    /**
     * The real crosshair ray stops at its aim point, so aim just behind the face that was hit.
     * A point on or outside the surface would end the ray in front of the block.
     */
    static Vec3 inside(BlockHitResult hit) {
        return hit.getLocation().subtract(hit.getDirection().getUnitVec3().scale(0.02));
    }

    /** Ray from a hypothetical eye. Uses only the block outlines in sight of that eye. */
    static BlockHitResult ray(EntityPlayerMPFake p, Vec3 eye, Vec3 point) {
        var dir = point.subtract(eye);
        if (dir.lengthSqr() < 1e-6 || dir.length() > REACH) return null;
        var end = eye.add(dir.normalize().scale(Math.min(REACH, dir.length() + 0.6)));
        var hit = p.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.BLOCK && !hit.isInside() ? hit : null;
    }

    private static float[] look(Vec3 eye, Vec3 point) {
        var d = point.subtract(eye);
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, flat));
        return new float[]{yaw, pitch};
    }

    /**
     * Search for one click from the stance that vanilla predicts will move the target toward its state.
     * Rotation is changed only for the duration of the check and restored before returning.
     * At most six faces with nine points each, and never more rays than the budget.
     */
    static Aim plan(EntityPlayerMPFake p, BlockPos stance, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        var aim = plan(p, stance, p.onGround() && stance.equals(p.blockPosition()), target, want, stack, budget);
        return aim != null || miss != ClickStats.Miss.STATE && miss != ClickStats.Miss.EDGE ? aim : corner(p, stance, target, want, stack, budget);
    }

    /** The same from the corner of that footing, for a block that turns with the builder. Only where the body has room there. */
    private static Aim corner(EntityPlayerMPFake p, BlockPos stance, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        var off = CornerStep.off(stance, target, ClickSpots.look(want));
        if (off == null) return null;
        var foot = Vec3.atBottomCenterOf(stance).add(off.x, lift(p.level(), stance), off.z);
        if (!p.level().noCollision(p, p.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(foot).deflate(1e-4))) return null;
        var before = miss;
        var found = find(p, stance, foot.add(0, EYE, 0), false, target, want, stack, budget);
        miss = found == null ? before : ClickStats.Miss.NONE;
        return found == null ? null : new Aim(found.stance(), found.support(), found.face(), found.point(), found.sneak(), foot);
    }

    /** The same from where the eyes are in this very tick, in the middle of a step or a jump. Good for a click right now. */
    static Aim passing(EntityPlayerMPFake p, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        return plan(p, p.blockPosition(), true, target, want, stack, budget);
    }

    /** The same from where the eyes come at the top of a jump on that footing, see {@link JumpLay}. It says that the jump is worth it. The click is worked out up there. */
    static Aim aloft(EntityPlayerMPFake p, BlockPos stance, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        int had = Math.max(0, budget[0]);
        miss = ClickStats.Miss.NONE;
        var aim = find(p, stance, eye(p.level(), stance).add(0, JumpLay.TOP, 0), false, target, want, stack, budget);
        if (aim != null) miss = ClickStats.Miss.NONE;
        stats.search(miss, had - Math.max(0, budget[0]));
        return aim;
    }

    private static Aim plan(EntityPlayerMPFake p, BlockPos stance, boolean here, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        int had = Math.max(0, budget[0]);
        miss = ClickStats.Miss.NONE;
        var aim = find(p, stance, here ? p.getEyePosition() : eye(p.level(), stance), here, target, want, stack, budget);
        if (aim != null) miss = ClickStats.Miss.NONE;
        stats.search(miss, had - Math.max(0, budget[0]));
        return aim;
    }

    /** Whether the face of this click only shows from a jump. */
    static boolean leaps(net.minecraft.world.level.BlockGetter level, Aim aim) { return aim.face() == Direction.UP && aim.point().y > eye(level, aim.stance()).y; }

    /** Keep what came closest. */
    private static void miss(ClickStats.Miss reason) { if (reason.ordinal() > miss.ordinal()) miss = reason; }

    /**
     * Whether a click planned for another footing is still there, for one ray. Somebody may have built in front of it, or
     * taken the support away, while the builder was busy or on the way.
     */
    static boolean holds(EntityPlayerMPFake p, Aim aim) {
        var hit = ray(p, aim.foot() == null ? eye(p.level(), aim.stance()).add(0, leaps(p.level(), aim) ? JumpLay.TOP : 0, 0) : aim.foot().add(0, EYE, 0), aim.point());
        if (hit != null && hit.getBlockPos().equals(aim.support()) && hit.getDirection() == aim.face()) return true;
        miss = ClickStats.Miss.STALE;
        stats.stale();
        return false;
    }

    /** Somebody or something between the eye and the point, which a click would hit first. */
    private static boolean mate(EntityPlayerMPFake p, Vec3 point) {
        var eye = p.getEyePosition();
        for (var other : p.level().getEntities(p, new AABB(eye, point).inflate(0.5), Entity::isPickable)) {
            var bounds = other.getBoundingBox().inflate(other.getPickRadius());
            if (bounds.contains(eye) || bounds.clip(eye, point).isPresent()) return true;
        }
        return false;
    }

    /** @param here the eyes are at this footing now. Otherwise they are where they will be there. */
    private static Aim find(EntityPlayerMPFake p, BlockPos stance, Vec3 eye, boolean here, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        if (eye.distanceTo(Vec3.atCenterOf(target)) > REACH + 0.9) { miss(ClickStats.Miss.FAR); return null; }
        var level = p.level();
        // The server would refuse both of these clicks. No ray is worth looking for one.
        if (!Protection.permits(p, target)) { miss(ClickStats.Miss.FORBIDDEN); return null; }
        var current = level.getBlockState(target);
        if (!current.canBeReplaced() && current.getBlock() != want.getBlock()) { miss(ClickStats.Miss.TAKEN); return null; }
        float yaw = p.getYRot(), pitch = p.getXRot(), head = p.getYHeadRot();
        boolean shift = p.isShiftKeyDown();
        try {
            boolean stacking = !current.isAir() && current.getBlock() == want.getBlock();
            // Short grass and litter can intercept every ray aimed at the dirt underneath.
            // Try the plant itself too, subject to vanilla prediction and the real crosshair.
            boolean self = stacking || !current.isAir() && current.canBeReplaced() && current.getFluidState().isEmpty();
            var useful = ClickSpots.turned(want) ? ClickSpots.sides(want) : List.of(SIDES);
            for (int pass = self ? 0 : 1; pass <= (stacking ? 0 : 1); pass++) for (var d : SIDES) {
                var support = pass == 0 ? target : target.relative(d);
                var face = pass == 0 ? d : d.getOpposite();
                var clicked = pass == 0 ? current : level.getBlockState(support);
                if (pass != 0 && (clicked.isAir() || !clicked.getFluidState().isEmpty()
                        && clicked.getShape(level, support).isEmpty())) { miss(ClickStats.Miss.BARE); continue; }
                if (pass != 0 && !useful.contains(d)) { miss(ClickStats.Miss.STATE); continue; }
                if (pass != 0 && !Protection.permits(p, support)) { miss(ClickStats.Miss.FORBIDDEN); continue; }
                // Never stand where the click face points away from the eye.
                var outline = ClickSpots.outline(level, support, clicked);
                if (eye.subtract(ClickSpots.spot(outline, support, face, 0.5, 0.5)).dot(face.getUnitVec3()) <= 0.01) { miss(ClickStats.Miss.AWAY); continue; }
                boolean[] sneaks = support.equals(target) && grows(clicked) ? STANDING
                        : inert(clicked) ? EITHER : CROUCHING;
                var rows = stacking ? ClickSpots.GRID : ClickSpots.rows(want, outline, face);
                for (double u : ClickSpots.GRID) for (double v : rows) {
                    if (budget[0]-- <= 0) { miss(ClickStats.Miss.RAYS); return null; }
                    var hit = ray(p, eye, ClickSpots.spot(outline, support, face, u, v));
                    if (hit == null) { miss(ClickStats.Miss.FAR); continue; }
                    if (!hit.getBlockPos().equals(support) || hit.getDirection() != face) { miss(ClickStats.Miss.COVERED); continue; }
                    // Extend along the ray, not down into the face. On a recessed floor the
                    // latter can shift a grazing click onto the edge of an adjacent plank.
                    var aim = hit.getLocation().add(hit.getLocation().subtract(eye).normalize().scale(0.02));
                    if (here) {
                        // The geometry ray ignores other players. Try the rest of this
                        // face before sending a builder away from an in-reach placement.
                        if (budget[0]-- <= 0) { miss(ClickStats.Miss.RAYS); return null; }
                        hit = Sight.aim(p, support, aim);
                        if (hit == null || hit.getDirection() != face) {
                            miss(hit == null && mate(p, aim) ? ClickStats.Miss.MATE : ClickStats.Miss.COVERED);
                            continue;
                        }
                    }
                    var angles = look(eye, hit.getLocation());
                    turn(p, angles[0], angles[1]);
                    for (boolean sneak : sneaks) {
                        p.setShiftKeyDown(sneak);
                        var predicted = predict(p, stack, hit, target);
                        var outcome = progress(want, predicted);
                        if (outcome == SchematicRules.Progress.NONE) { miss(ClickStats.Miss.STATE); continue; }
                        if (support.equals(target) && predicted == current) continue;
                        if (!stacking && !ClickSpots.follows(want, predicted, eye, target)) { miss(ClickStats.Miss.STATE); continue; }
                        // The real crosshair comes from where the worker actually stands. Refuse knife-edge clicks
                        // such as a slab aimed at the middle of a face or a stair aimed along a diagonal.
                        if (!robust(p, stack, hit, target, want, angles)) { miss(ClickStats.Miss.EDGE); continue; }
                        return new Aim(stance.immutable(), support.immutable(), face, aim, sneak);
                    }
                }
            }
            return null;
        } finally {
            p.setYRot(yaw);
            p.setXRot(pitch);
            p.setYHeadRot(head);
            p.setShiftKeyDown(shift);
        }
    }

    /** The head goes along. A barrel, dispenser or observer turns by the head and not by the body. */
    private static void turn(EntityPlayerMPFake p, float yaw, float pitch) {
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(pitch);
    }

    private static final double NUDGE = 0.07;
    private static final float TURN = 7f;

    /** The click still moves the target toward its state when the hit point or the view shifts slightly. */
    static boolean robust(EntityPlayerMPFake p, ItemStack stack, BlockHitResult hit, BlockPos target, BlockState want, float[] angles) {
        var face = hit.getDirection();
        var at = hit.getLocation();
        var box = new AABB(hit.getBlockPos()).inflate(1e-4);
        try {
            for (int i = 0; i < 4; i++) {
                double a = i == 0 ? NUDGE : i == 1 ? -NUDGE : 0, b = i == 2 ? NUDGE : i == 3 ? -NUDGE : 0;
                var moved = switch (face.getAxis()) {
                    case X -> at.add(0, a, b);
                    case Y -> at.add(a, 0, b);
                    case Z -> at.add(a, b, 0);
                };
                if (!box.contains(moved)) continue;
                var shifted = new BlockHitResult(moved, face, hit.getBlockPos(), false);
                if (progress(want, predict(p, stack, shifted, target)) == SchematicRules.Progress.NONE) return false;
            }
            for (int i = 0; i < 4; i++) {
                turn(p, angles[0] + (i == 0 ? TURN : i == 1 ? -TURN : 0), Math.clamp(angles[1] + (i == 2 ? TURN : i == 3 ? -TURN : 0), -90f, 90f));
                if (progress(want, predict(p, stack, hit, target)) == SchematicRules.Progress.NONE) return false;
            }
            return true;
        } finally {
            turn(p, angles[0], angles[1]);
        }
    }

    enum Click { PLACED, PARTIAL, WRONG, MISSED, REFUSED }

    /** Why the last click on this server thread did not place. For the deferral log only. */
    static String why = "";

    /** Aim for real, predict for the actual rotation, click once and recount the pack. */
    static Click click(EntityPlayerMPFake p, BlockPos target, BlockState want, int slot, Aim aim) {
        miss = ClickStats.Miss.NONE;
        // The aim below asks only for the block that is clicked. The new one goes into the cell in front of it.
        if (!Protection.permits(p, target)) {
            why = "the cell is protected";
            miss = ClickStats.Miss.FORBIDDEN;
            stats.click(miss);
            return Click.REFUSED;
        }
        var inputs = Survival.inputs(p);
        inputs.setSneaking(aim.sneak());
        try {
            var hit = Sight.aim(p, aim.support(), aim.point());
            if (hit == null || hit.getDirection() != aim.face()) {
                why = hit == null ? "no sight of the support from " + p.position() : "hit " + hit.getDirection() + " not " + aim.face();
                miss = hit != null ? ClickStats.Miss.STALE : !Protection.permits(p, aim.support()) ? ClickStats.Miss.FORBIDDEN
                        : mate(p, aim.point()) ? ClickStats.Miss.MATE : ClickStats.Miss.STALE;
                return Click.MISSED;
            }
            if (!Craft.select(p, slot)) { why = "cannot hold the item"; miss = ClickStats.Miss.KEPT; return Click.REFUSED; }
            var stack = p.getMainHandItem();
            var predicted = predict(p, stack, hit, target);
            if (progress(want, predicted) == SchematicRules.Progress.NONE) {
                why = "real aim predicts " + (predicted == null ? "nothing" : BlockStateParser.serialize(predicted));
                miss = ClickStats.Miss.STATE;
                return Click.MISSED;
            }
            if (!p.mayUseItemAt(target, hit.getDirection(), stack)) {
                why = "may not use the item here";
                miss = ClickStats.Miss.FORBIDDEN;
                return Click.REFUSED;
            }
            var item = stack.getItem();
            int before = p.getInventory().countItem(item);
            UseBlock.click(p, hit);
            var after = p.level().getBlockState(target);
            if (p.getInventory().countItem(item) != before - 1) {
                why = "the server kept the item; cell now " + BlockStateParser.serialize(after);
                miss = ClickStats.Miss.KEPT;
                return Click.REFUSED;
            }
            var reached = progress(want, after);
            if (reached == SchematicRules.Progress.NONE) miss = ClickStats.Miss.STATE;
            return reached == SchematicRules.Progress.COMPLETE ? Click.PLACED : reached == SchematicRules.Progress.PARTIAL ? Click.PARTIAL : Click.WRONG;
        } finally {
            stats.click(miss);
            inputs.setSneaking(false);
        }
    }

    /** One plain use on the placed block to cycle a clickable property such as a door or repeater delay. */
    static boolean toggle(EntityPlayerMPFake p, BlockPos target, boolean strip) {
        if (!Protection.permits(p, target)) return false;
        var state = p.level().getBlockState(target);
        var shape = state.getShape(p.level(), target);
        if (shape.isEmpty()) return false;
        var center = shape.bounds().getCenter().add(target.getX(), target.getY(), target.getZ());
        BlockHitResult hit = Sight.aim(p, target, center);
        for (var d : Direction.values()) {
            if (hit != null) break;
            var point = center.add(d.getUnitVec3().scale(0.45));
            hit = Sight.aim(p, target, point);
            if (hit != null) break;
        }
        if (hit == null || ClickSpots.turnsGate(state, p.getDirection())) return false;
        var before = state;
        if (strip) UseBlock.transform(p, hit);
        else UseBlock.click(p, hit);
        return p.level().getBlockState(target) != before;
    }

    /** Empty a held bucket along the actual crosshair. The receipt is the recounted bucket. */
    static boolean pour(EntityPlayerMPFake p, int slot, BlockPos support, Vec3 point) {
        if (!Craft.select(p, slot)) return false;
        var hit = Sight.aim(p, support, point);
        if (hit == null) return false;
        var bucket = p.getMainHandItem().getItem();
        int before = p.getInventory().countItem(bucket);
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        return p.getInventory().countItem(bucket) == before - 1;
    }

    /** A planned pour: the bucket ray hits support on face and the fluid lands in target. */
    static Aim pourPlan(EntityPlayerMPFake p, BlockPos stance, BlockPos target, boolean intoBlock, int[] budget) {
        var eye = eye(p.level(), stance);
        var level = p.level();
        for (var d : Direction.values()) {
            var support = intoBlock ? target : target.relative(d);
            var face = intoBlock ? d : d.getOpposite();
            var s = level.getBlockState(support);
            if (s.isAir() || !intoBlock && s.getBlock() instanceof SimpleWaterloggedBlock) continue;
            var outline = ClickSpots.outline(level, support, s);
            for (double u : ClickSpots.GRID) for (double v : ClickSpots.GRID) {
                if (budget[0]-- <= 0) return null;
                var hit = ray(p, eye, ClickSpots.spot(outline, support, face, u, v));
                if (hit != null && hit.getBlockPos().equals(support) && hit.getDirection() == face)
                    return new Aim(stance.immutable(), support.immutable(), face, inside(hit), false);
            }
        }
        return null;
    }
}
