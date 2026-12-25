package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.BlockItemAccess;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Vanilla-predicted placement. Before a click we ask the item what state vanilla would place for the
 * exact player rotation, hit face and hit point, and only click when it matches the target. The click
 * itself is a real use packet from the worker's own inventory. Prediction never changes the world.
 */
final class SchematicPlace {
    private SchematicPlace() {}

    static final double REACH = 4.4;
    static final double EYE = 1.62;

    /** Height of a slab, stair tread or carpet the feet stand on inside their own cell. */
    static double lift(net.minecraft.world.level.BlockGetter level, BlockPos feet) {
        var shape = level.getBlockState(feet).getCollisionShape(level, feet);
        return shape.isEmpty() ? 0 : Math.min(0.55, shape.max(Direction.Axis.Y));
    }

    static Vec3 eye(net.minecraft.world.level.BlockGetter level, BlockPos stance) {
        return Vec3.atBottomCenterOf(stance).add(0, lift(level, stance) + EYE, 0);
    }

    /** A planned click from a feet cell. support is the clicked block, face its clicked side. */
    record Aim(BlockPos stance, BlockPos support, Direction face, Vec3 point, boolean sneak) {}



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

    private static final double[] GRID = {0.5, 0.2, 0.8};
    private static final Direction[] SIDES = Direction.values();
    private static final boolean[] STANDING = {false}, CROUCHING = {true}, EITHER = {true, false};

    /** Try the center first and allocate the remaining points only when needed. */
    private static Vec3 point(BlockPos support, Direction face, double u, double v) {
        double x = support.getX(), y = support.getY(), z = support.getZ();
        double off = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0005 : -0.0005;
        return switch (face.getAxis()) {
            case X -> new Vec3(x + off, y + v, z + u);
            case Y -> new Vec3(x + u, y + off, z + v);
            case Z -> new Vec3(x + u, y + v, z + off);
        };
    }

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
     */
    static Aim plan(EntityPlayerMPFake p, BlockPos stance, BlockPos target, BlockState want, ItemStack stack, int[] budget) {
        boolean here = p.onGround() && stance.equals(p.blockPosition());
        var eye = here ? p.getEyePosition() : eye(p.level(), stance);
        if (eye.distanceTo(Vec3.atCenterOf(target)) > REACH + 0.9) return null;
        var level = p.level();
        var current = level.getBlockState(target);
        float yaw = p.getYRot(), pitch = p.getXRot(), head = p.getYHeadRot();
        boolean shift = p.isShiftKeyDown();
        try {
            boolean stacking = !current.isAir() && current.getBlock() == want.getBlock();
            // Short grass and litter can intercept every ray aimed at the dirt underneath.
            // Try the plant itself too, subject to vanilla prediction and the real crosshair.
            boolean self = stacking || !current.isAir() && current.canBeReplaced() && current.getFluidState().isEmpty();
            for (int pass = self ? 0 : 1; pass <= (stacking ? 0 : 1); pass++) for (var d : SIDES) {
                var support = pass == 0 ? target : target.relative(d);
                var face = pass == 0 ? d : d.getOpposite();
                var clicked = pass == 0 ? current : level.getBlockState(support);
                if (pass != 0 && (clicked.isAir() || !clicked.getFluidState().isEmpty()
                        && clicked.getShape(level, support).isEmpty())) continue;
                // Never stand where the click face points away from the eye.
                // A thin layer intercepts the click on the ground below, but a ray aimed at
                // the top of a full cube stops in midair. Aim at the actual snow surface.
                double drop = face == Direction.UP && clicked.is(Blocks.SNOW)
                        ? 1 - clicked.getShape(level, support).max(Direction.Axis.Y) : 0;
                var faceCenter = Vec3.atCenterOf(support).add(face.getUnitVec3().scale(0.5)).subtract(0, drop, 0);
                if (eye.subtract(faceCenter).dot(face.getUnitVec3()) <= 0.01) continue;
                boolean[] sneaks = support.equals(target) && grows(clicked) ? STANDING
                        : inert(clicked) ? EITHER : CROUCHING;
                for (double u : GRID) for (double v : GRID) {
                    if (budget[0]-- <= 0) return null;
                    var point = point(support, face, u, v);
                    var hit = ray(p, eye, drop == 0 ? point : point.subtract(0, drop, 0));
                    if (hit == null || !hit.getBlockPos().equals(support) || hit.getDirection() != face) continue;
                    // Extend along the ray, not down into the face. On a recessed floor the
                    // latter can shift a grazing click onto the edge of an adjacent plank.
                    var aim = hit.getLocation().add(hit.getLocation().subtract(eye).normalize().scale(0.02));
                    if (here) {
                        // The geometry ray ignores other players. Try the rest of this
                        // face before sending a builder away from an in-reach placement.
                        if (budget[0]-- <= 0) return null;
                        hit = Sight.aim(p, support, aim);
                        if (hit == null || hit.getDirection() != face) continue;
                    }
                    var angles = look(eye, hit.getLocation());
                    p.setYRot(angles[0]);
                    p.setXRot(angles[1]);
                    for (boolean sneak : sneaks) {
                        p.setShiftKeyDown(sneak);
                        var predicted = predict(p, stack, hit, target);
                        var outcome = progress(want, predicted);
                        if (outcome == SchematicRules.Progress.NONE) continue;
                        if (support.equals(target) && predicted == current) continue;
                        // The real crosshair comes from where the worker actually stands. Refuse knife-edge clicks
                        // such as a slab aimed at the middle of a face or a stair aimed along a diagonal.
                        if (!robust(p, stack, hit, target, want, angles)) continue;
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

    private static final double NUDGE = 0.07;
    private static final float TURN = 7f;

    /** The click still moves the target toward its state when the hit point or the view shifts slightly. */
    static boolean robust(EntityPlayerMPFake p, ItemStack stack, BlockHitResult hit, BlockPos target, BlockState want, float[] angles) {
        var face = hit.getDirection();
        var at = hit.getLocation();
        var box = new net.minecraft.world.phys.AABB(hit.getBlockPos()).inflate(1e-4);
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
                p.setYRot(angles[0] + (i == 0 ? TURN : i == 1 ? -TURN : 0));
                p.setXRot(Math.clamp(angles[1] + (i == 2 ? TURN : i == 3 ? -TURN : 0), -90f, 90f));
                if (progress(want, predict(p, stack, hit, target)) == SchematicRules.Progress.NONE) return false;
            }
            return true;
        } finally {
            p.setYRot(angles[0]);
            p.setXRot(angles[1]);
        }
    }

    enum Click { PLACED, PARTIAL, WRONG, MISSED, REFUSED }

    /** Why the last click on this server thread did not place. For the deferral log only. */
    static String why = "";

    /** Aim for real, predict for the actual rotation, click once and recount the pack. */
    static Click click(EntityPlayerMPFake p, BlockPos target, BlockState want, int slot, Aim aim) {
        var inputs = Survival.inputs(p);
        inputs.setSneaking(aim.sneak());
        try {
            var hit = Sight.aim(p, aim.support(), aim.point());
            if (hit == null || hit.getDirection() != aim.face()) {
                why = hit == null ? "no sight of the support from " + p.position() : "hit " + hit.getDirection() + " not " + aim.face();
                return Click.MISSED;
            }
            if (!Craft.select(p, slot)) { why = "cannot hold the item"; return Click.REFUSED; }
            var stack = p.getMainHandItem();
            var predicted = predict(p, stack, hit, target);
            if (progress(want, predicted) == SchematicRules.Progress.NONE) {
                why = "real aim predicts " + (predicted == null ? "nothing" : BlockStateParser.serialize(predicted));
                return Click.MISSED;
            }
            if (!p.mayUseItemAt(target, hit.getDirection(), stack)) { why = "may not use the item here"; return Click.REFUSED; }
            var item = stack.getItem();
            int before = p.getInventory().countItem(item);
            UseBlock.click(p, hit);
            var after = p.level().getBlockState(target);
            if (p.getInventory().countItem(item) != before - 1) {
                why = "the server kept the item; cell now " + BlockStateParser.serialize(after);
                return Click.REFUSED;
            }
            var reached = progress(want, after);
            return reached == SchematicRules.Progress.COMPLETE ? Click.PLACED : reached == SchematicRules.Progress.PARTIAL ? Click.PARTIAL : Click.WRONG;
        } finally {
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
        if (hit == null) return false;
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
            for (double u : GRID) for (double v : GRID) {
                if (budget[0]-- <= 0) return null;
                var hit = ray(p, eye, point(support, face, u, v));
                if (hit != null && hit.getBlockPos().equals(support) && hit.getDirection() == face)
                    return new Aim(stance.immutable(), support.immutable(), face, inside(hit), false);
            }
        }
        return null;
    }
}
