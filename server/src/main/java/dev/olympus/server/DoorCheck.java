package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** A builder tests the new door from the entrance and leaves it closed. */
final class DoorCheck implements Skill {
    private final BlockPos door;
    private final Claims claims;
    private int ticks;
    private boolean opened;
    private String detail = "checking entrance";

    DoorCheck(Claims claims, BlockPos door) {
        this.claims = claims;
        this.door = door;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 24 || !player.onGround() || !Protection.permits(player, door)
                || !Protection.permits(player, door.above()) || player.isShiftKeyDown()
                || player.containerMenu != player.inventoryMenu) return fail("entrance inaccessible");
        if (!claims.acquire(player, door, this) || !claims.acquire(player, door.above(), this)) {
            return fail("entrance already in use");
        }
        if (opened && ticks < 8) return Outcome.RUNNING;
        if (!player.getMainHandItem().isEmpty()) {
            int slot = player.getInventory().getFreeSlot();
            if (slot < 0 || !Craft.select(player, slot)) return fail("need free hand to test entrance");
        }
        BlockHitResult hit = null;
        for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            Vec3 point = Vec3.atCenterOf(door).add(direction.getUnitVec3().scale(0.44));
            hit = Sight.aim(player, door, point);
            if (hit != null) break;
        }
        if (hit == null) return fail("door outside crosshair");
        var state = player.level().getBlockState(door);
        if (!state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || state.getValue(DoorBlock.OPEN) != opened) return fail("door changed");
        UseBlock.click(player, hit);
        var after = player.level().getBlockState(door);
        if (!after.is(state.getBlock()) || after.getValue(DoorBlock.OPEN) == opened) return fail("door did not toggle");
        if (opened) {
            detail = "entrance opened and closed";
            Olympus.LOG.info("event=door_verified agent={} at={}", player.getGameProfile().name(), door.toShortString());
            return Outcome.SUCCESS;
        }
        opened = true;
        return Outcome.RUNNING;
    }

    private Outcome fail(String message) { detail = message; return Outcome.FAILED; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake player) { claims.release(this); }
}
