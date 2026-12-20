package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.Vec3;

/** A gardener may dress a personally sown, visible plot. Verify an age gain for every paid use. */
final class TendWheat implements Skill {
    private final Claims claims;
    private final BlockPos crop;
    private int used;
    private int pause;

    TendWheat(Claims claims, BlockPos crop) {
        this.claims = claims;
        this.crop = crop.immutable();
    }

    @Override public String detail() { return "fertilizing wheat · " + used + " bone meal used"; }
    @Override public String skillName() { return "garden"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || !p.onGround() || p.isShiftKeyDown() || p.level() != p.level().getServer().overworld()
                || claims.inYard(crop) || claims.building(crop) || claims.building(crop.below())
                || !Protection.permits(p, crop) || !Protection.permits(p, crop.below())
                || !claims.acquire(p, crop, this) || !claims.acquire(p, crop.below(), this)) return Outcome.FAILED;
        if (pause > 0) { pause--; return Outcome.RUNNING; }
        var hit = Sight.aim(p, crop, Vec3.atBottomCenterOf(crop).add(0, 0.08, 0));
        if (hit == null) return Outcome.FAILED;
        var before = p.level().getBlockState(crop);
        if (!before.is(Blocks.WHEAT)) return Outcome.FAILED;
        var wheat = (CropBlock) Blocks.WHEAT;
        if (wheat.isMaxAge(before)) return Outcome.SUCCESS;
        int slot = Farm.slot(p, Items.BONE_MEAL);
        if (slot < 0 || !Craft.select(p, slot) || !p.getMainHandItem().is(Items.BONE_MEAL)
                || !p.mayUseItemAt(crop, hit.getDirection(), p.getMainHandItem())) return Outcome.FAILED;
        int remaining = p.getInventory().countItem(Items.BONE_MEAL);
        UseBlock.click(p, hit);
        var after = p.level().getBlockState(crop);
        if (!after.is(Blocks.WHEAT) || wheat.getAge(after) <= wheat.getAge(before)
                || p.getInventory().countItem(Items.BONE_MEAL) != remaining - 1) return Outcome.FAILED;
        used++;
        pause = 5;
        return wheat.isMaxAge(after) || used >= 4 || Farm.slot(p, Items.BONE_MEAL) < 0
                ? Outcome.SUCCESS : Outcome.RUNNING;
    }

    @Override public void stop(EntityPlayerMPFake p) { claims.release(this); }
}
