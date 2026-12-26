package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** After a clearing runs out of grass, spend one dose of bone meal to grow
 * new tufts. Only the subsequent ordinary grass cuts can credit any seeds. */
final class SeedPatch extends JobSteps {
    private final Claims claims;
    private final BlockPos ground;
    private final Block soil;
    private final String purpose;
    private boolean crafted, applied;

    private SeedPatch(Claims claims, BlockPos ground, Block soil, String purpose) {
        this.claims = claims;
        this.ground = ground;
        this.soil = soil;
        this.purpose = purpose;
    }

    static SeedPatch find(EntityPlayerMPFake p, Tasks tasks) {
        return grass(p, tasks.claims(), "growing grass for wheat seeds");
    }

    static SeedPatch moss(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        if (Farm.slot(p, Items.BONE_MEAL) < 0 && Farm.slot(p, Items.BONE) < 0) return null;
        return available(p, claims, pos, Blocks.MOSS_BLOCK)
                ? new SeedPatch(claims, pos, Blocks.MOSS_BLOCK, "growing a moss patch") : null;
    }

    /** A lone block on an unsuitable surface is still worth harvesting directly. */
    boolean canSpreadMoss(EntityPlayerMPFake p) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = ground.relative(side);
            if (next.equals(p.blockPosition().below()) || claims.building(next) || claims.inYard(next)
                    || claims.nearSettlement(next) || !Protection.permits(p, next)) continue;
            var hit = Sight.ray(p, aim(next));
            if (!Sight.hits(hit, next) || hit.getDirection() != Direction.UP) continue;
            var state = p.level().getBlockState(next);
            if (!state.is(Blocks.MOSS_BLOCK) && state.is(BlockTags.MOSS_REPLACEABLE)
                    && p.level().getBlockState(next.above()).isAir()) return true;
        }
        return false;
    }

    static SeedPatch grass(EntityPlayerMPFake p, Claims claims, String purpose) {
        if (!Farm.ready(p) || !p.onGround() || p.level() != p.level().getServer().overworld()
                || p.getInventory().getFreeSlot() < 0 || Farm.slot(p, Items.BONE_MEAL) < 0 && Farm.slot(p, Items.BONE) < 0)
            return null;
        var floor = p.blockPosition().below();
        for (int step : new int[]{3, 2, 1}) for (var side : Direction.Plane.HORIZONTAL) {
            var target = floor.relative(side, step);
            if (available(p, claims, target, Blocks.GRASS_BLOCK))
                return new SeedPatch(claims, target, Blocks.GRASS_BLOCK, purpose);
        }
        return null;
    }

    private static Vec3 aim(BlockPos target) { return Vec3.atBottomCenterOf(target).add(0,.98,0); }

    private static boolean available(EntityPlayerMPFake p, Claims claims, BlockPos soil, Block expected) {
        var level = p.level();
        if (level != level.getServer().overworld() || claims.building(soil) || claims.inYard(soil)
                || claims.nearSettlement(soil) || !Protection.permits(p, soil) || !Protection.permits(p, soil.above())
                || !p.isWithinBlockInteractionRange(soil, 0) || Place.occupied(p, soil.above())) return false;
        var hit = Sight.ray(p, aim(soil));
        if (!Sight.hits(hit, soil) || hit.getDirection() != Direction.UP
                || !level.getBlockState(soil).is(expected) || !level.getBlockState(soil.above()).isAir()) return false;
        // The vanilla spread can travel seven grass blocks in any direction.
        // Include a margin for tall grass and check land protections without reading unseen terrain.
        var zone = new AABB(soil.above()).inflate(8);
        for (var area : Protection.areas()) {
            if (area.dimension().equals(level.dimension().identifier().toString())
                    && zone.intersects(area.minX(), area.minY(), area.minZ(),
                    area.maxX() + 1.0, area.maxY() + 1.0, area.maxZ() + 1.0)) return false;
        }
        for (int x : new int[]{-8, 8}) for (int z : new int[]{-8, 8})
            if (!Protection.canWalk(p, soil.offset(x, 0, z))) return false;
        var spawn = level.getRespawnData().pos();
        var nearest = new BlockPos(Math.clamp(spawn.getX(), soil.getX()-8, soil.getX()+8), soil.getY(),
                Math.clamp(spawn.getZ(), soil.getZ()-8, soil.getZ()+8));
        return !level.getServer().isUnderSpawnProtection(level, nearest, p);
    }

    @Override String name() { return purpose; }
    @Override public String skillName() { return "garden"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (applied) return null;
        if (!Farm.ready(p) || !p.onGround() || p.isShiftKeyDown() || !available(p, claims, ground, soil)
                || !claims.acquire(p, ground, this) || !claims.acquire(p, ground.above(), this)) return fail("patch unavailable");
        int slot = Farm.slot(p, Items.BONE_MEAL);
        if (slot < 0 && !crafted && Farm.slot(p, Items.BONE) >= 0) {
            crafted = true;
            return new Craft("bone_meal", 1);
        }
        var hit = Sight.aim(p, ground, aim(ground));
        if (slot < 0 || hit == null || hit.getDirection() != Direction.UP || !Craft.select(p, slot)
                || !p.getMainHandItem().is(Items.BONE_MEAL) || !p.mayUseItemAt(ground, Direction.UP, p.getMainHandItem()))
            return fail("cannot fertilize");
        int before = p.getInventory().countItem(Items.BONE_MEAL);
        UseBlock.click(p, hit);
        if (p.getInventory().countItem(Items.BONE_MEAL) != before - 1) return fail("fertilizer not used");
        applied = true;
        return new BuildRow.Settle();
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        claims.release(this);
    }
}
