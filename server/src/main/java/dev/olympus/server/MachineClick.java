package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.MachineLayout.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/** One click on a specific face. A missing ray can be retried in a jump. A click is never repeated. */
final class MachineClick implements Skill {
    private final Step step;
    private final BlockPos target;
    private final Direction east;
    private final Direction south;
    private final BlockPos origin;
    private final Map<BlockPos, BlockEntity> installed;
    private int ticks;
    private boolean jumped;
    private boolean crouched;
    private boolean clicked;
    private String detail;

    MachineClick(Step step, BlockPos target, Direction east, Direction south, BlockPos origin,
                 Map<BlockPos, BlockEntity> installed) {
        this.step = step;
        this.target = target;
        this.east = east;
        this.south = south;
        this.origin = origin;
        this.installed = installed;
        detail = (step.item().isEmpty() ? "opening trapdoor" : "placing " + step.item())
                + " at " + target.toShortString();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 40 || !Engineering.safe(p) || !Protection.permits(p, target)
                || !p.isWithinBlockInteractionRange(target, 0)) return fail("unsafe or out of reach");
        if (clicked) return p.onGround() ? Outcome.SUCCESS : Outcome.RUNNING;
        if (!p.onGround() && !jumped) return fail("unstable footing");
        if (Place.occupied(p, target) || p.getBoundingBox().intersects(new AABB(target))) return fail("occupied");
        var input = Survival.inputs(p);
        if (step.action() == MachineLayout.Action.OPEN) {
            var hit = top(p, target);
            if (hit == null) return jump(p);
            var state = p.level().getBlockState(target);
            if (!state.is(Blocks.OAK_TRAPDOOR) || state.getValue(TrapDoorBlock.OPEN)
                    || state.getValue(TrapDoorBlock.FACING) != east.getOpposite()
                    || p.isShiftKeyDown() || !p.mayUseItemAt(target, hit.getDirection(), p.getMainHandItem()))
                return fail("latch changed");
            UseBlock.click(p, hit);
            var updated = p.level().getBlockState(target);
            if (!updated.is(Blocks.OAK_TRAPDOOR) || !updated.getValue(TrapDoorBlock.OPEN))
                return fail("latch unconfirmed");
            clicked = true;
            return Outcome.RUNNING;
        }
        if (!crouched) {
            input.setSneaking(true);
            crouched = true;
            return Outcome.RUNNING;
        }
        Direction side = face();
        var support = target.relative(side.getOpposite());
        var hit = side == Direction.UP ? top(p, support) : wall(p, support, side);
        if (hit == null) return jump(p);
        var level = p.level();
        if (!level.getBlockState(target).isAir() || level.getBlockState(support).canBeReplaced())
            return fail("support changed");
        // Hoppers may connect only to the exact barrel or furnace installed by this job.
        if (step.item().equals("hopper") || step.item().equals("furnace") || installed.containsKey(support)) {
            var original = installed.get(support);
            if (original == null || original.isRemoved() || level.getBlockEntity(support) != original)
                return fail("connection changed");
        }
        if ((step.item().equals("comparator") || step.item().equals("repeater")
                || step.item().equals("oak_trapdoor")) && p.getDirection() != east)
            return fail("bad alignment");
        int slot = slot(p);
        if (slot < 0 || !Craft.select(p, slot) || !p.mayUseItemAt(target, side, p.getMainHandItem()))
            return fail("material unavailable");
        var item = (BlockItem) p.getMainHandItem().getItem();
        int before = p.getInventory().countItem(item);
        UseBlock.click(p, hit);
        var placed = level.getBlockState(target);
        if (!placed.is(item.getBlock()) || p.getInventory().countItem(item) != before - 1
                || p.containerMenu != p.inventoryMenu || !aligned(placed, side))
            return fail("placement or orientation unconfirmed");
        if (placed.hasBlockEntity()) {
            var installedBlock = level.getBlockEntity(target);
            if (installedBlock == null) return fail("missing block entity");
            installed.put(target, installedBlock);
            if (step.item().equals("barrel")) StockArchive.of(p.level()).placed(p, target);
        }
        clicked = true;
        return Outcome.RUNNING;
    }

    private boolean aligned(BlockState state, Direction side) {
        return switch (step.item()) {
            case "hopper" -> state.getValue(HopperBlock.FACING) == side.getOpposite() && state.getValue(HopperBlock.ENABLED);
            case "oak_trapdoor" -> state.getValue(TrapDoorBlock.FACING) == east.getOpposite()
                    && !state.getValue(TrapDoorBlock.OPEN);
            case "comparator", "repeater" -> state.getValue(BlockStateProperties.HORIZONTAL_FACING) == east.getOpposite();
            case "soul_campfire" -> state.getValue(BlockStateProperties.LIT);
            default -> true;
        };
    }

    private Direction face() {
        if (step.item().equals("barrel") && step.y() < 0) return south;
        if (!step.item().equals("hopper")) return Direction.UP;
        if (step.y() == 2) return Direction.UP;
        return step.x() == 0 || step.z() == 1 ? south : east.getOpposite();
    }

    private int slot(EntityPlayerMPFake p) {
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.getComponentsPatch().isEmpty() && stack.getItem() instanceof BlockItem
                    && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("minecraft:" + step.item())) return i;
        }
        return -1;
    }

    private static BlockHitResult wall(EntityPlayerMPFake p, BlockPos support, Direction face) {
        for (double y : new double[]{0.89, 0.5, 0.98}) {
            var point = Vec3.atBottomCenterOf(support).add(0, y, 0).add(face.getUnitVec3().scale(0.499));
            var hit = Sight.aim(p, support, point);
            if (hit != null && hit.getDirection() == face) return hit;
        }
        return null;
    }

    private BlockHitResult top(EntityPlayerMPFake p, BlockPos support) {
        // Include the recessed hopper, flower and trapdoor outlines without querying an unseen block.
        for (var offset : new Vec3[]{Vec3.ZERO, east.getUnitVec3().scale(0.42), south.getUnitVec3().scale(-0.42),
                east.getUnitVec3().scale(-0.42), south.getUnitVec3().scale(0.42)}) {
            for (double y : new double[]{0.99, 0.87, 0.77, 0.61, 0.43, 0.18, 0.02}) {
                var point = Vec3.atBottomCenterOf(support).add(offset).add(0, y, 0);
                var hit = Sight.aim(p, support, point);
                if (hit != null && hit.getDirection() == Direction.UP) return hit;
            }
        }
        return null;
    }

    private Outcome jump(EntityPlayerMPFake p) {
        if (jumped) return p.onGround() && ticks > 4 ? fail("no accessible face") : Outcome.RUNNING;
        if (target.getY() < origin.getY() + 1) return fail("no accessible face");
        var here = new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ());
        if (!new NavigationTerrain(p).at(here).jumpClear()) return fail("no jump room");
        Survival.inputs(p).start(ActionType.JUMP, Action.once());
        jumped = true;
        return Outcome.RUNNING;
    }

    private Outcome fail(String cause) { detail += " · " + cause; return Outcome.FAILED; }

    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake player) {
        if (jumped) Survival.inputs(player).start(ActionType.JUMP, null);
        if (crouched) Survival.inputs(player).setSneaking(false);
    }
}
