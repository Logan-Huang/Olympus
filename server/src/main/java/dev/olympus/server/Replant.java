package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Restore one harvested tree at its original forest site, outside the settlement. */
final class Replant implements Skill {
    private record Tree(Item log, Item sapling, Block planted) {}
    // Single-sapling trees. Never spend a lone dark oak or pale oak sapling.
    private static final List<Tree> TREES = List.of(
            new Tree(Items.OAK_LOG, Items.OAK_SAPLING, Blocks.OAK_SAPLING),
            new Tree(Items.BIRCH_LOG, Items.BIRCH_SAPLING, Blocks.BIRCH_SAPLING),
            new Tree(Items.SPRUCE_LOG, Items.SPRUCE_SAPLING, Blocks.SPRUCE_SAPLING));
    /** Six blocks round a house stay free, and a crown is three wide. */
    static final int HOUSE = 9;
    /** Spots with free soil in one tick whose whole surroundings are looked at. */
    private static final int LOOKS = 3;
    private static final int[][] SPOTS = {{0,0}, {1,0}, {-1,0}, {0,1}, {0,-1},
            {1,1}, {-1,1}, {1,-1}, {-1,-1}, {2,0}, {-2,0}, {0,2}, {0,-2},
            {2,1}, {-2,-1}, {1,-2}, {-1,2}};
    private final Claims claims;
    private final Tree tree;
    private final BlockPos origin;
    private final Navigator pickup = new Navigator();
    private ItemEntity fallen;
    private int ticks;
    private int index;
    private boolean nursery;
    private int reserved;
    private LeafShake leaves;
    private int probe;
    private int beforePickup = -1;
    private BlockPos plantedAt;

    void keep(int count) { reserved = count; }

    // After a harvest, look for a matching drop before giving up on replanting.
    void afterHarvest(int count) {
        keep(count);
        if (tree.log == Items.SPRUCE_LOG) leaves = new LeafShake(claims);
    }

    enum Seed { SEEK, SAVE, PLANT }

    static Seed seed(int usable, int reserved, boolean nursery, boolean extraInSight) {
        if (usable > reserved) return Seed.PLANT;
        return !nursery && usable > 0 && !extraInSight ? Seed.SAVE : Seed.SEEK;
    }

    static Replant nursery(Claims claims, String species, BlockPos origin) {
        for (var tree : TREES) {
            if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(tree.log).getPath().equals(species+"_log")) continue;
            var planting = new Replant(claims, tree, origin);
            planting.nursery = true;
            return planting;
        }
        return null;
    }

    BlockPos plantedAt() { return plantedAt; }

    private Replant(Claims claims, Tree tree, BlockPos origin) {
        this.claims = claims;
        this.tree = tree;
        this.origin = origin;
    }

    static Replant plan(EntityPlayerMPFake p, Claims claims, BlockPos trunk, Item log) {
        return plan(p, claims, trunk, log, false);
    }

    static Replant plan(EntityPlayerMPFake p, Claims claims, BlockPos trunk, Item log, boolean bringHome) {
        if (p.level() != p.level().getServer().overworld() || !Farm.ready(p) || p.isUsingItem()) return null;
        var here = p.blockPosition();
        if (claims.inYard(here) || claims.building(here) || !Protection.permits(p, here)) return null;
        if (trunk == null || log == null || claims.nearSettlement(trunk)
                || Math.abs(trunk.getY() - here.getY()) > 1) return null;
        var origin = trunk.immutable();
        for (var tree : TREES) {
            if (tree.log != log) continue;
            var plan = new Replant(claims, tree, origin);
            if (bringHome) plan.afterHarvest(1);
            if (Farm.slot(p, tree.sapling) >= 0) {
                // A carried seed pays for the nursery. A second one can restore this tree.
                if (bringHome && TimberDrops.room(p, tree.sapling)) plan.fallen = plan.findDrop(p);
                return plan;
            }
            if (!TimberDrops.room(p, tree.sapling)) return null;
            if (plan.leaves == null) {
                plan.fallen = plan.findDrop(p);
                if (plan.fallen == null) return null;
            }
            return plan;
        }
        return null;
    }

    private ItemEntity findDrop(EntityPlayerMPFake p) {
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), new AABB(origin).inflate(3),
                Entity::isAlive, drops, 12);
        for (var item : drops)
            if (visible(p, item, claims) && item.getItem().is(tree.sapling)) return item;
        return null;
    }

    private static boolean visible(EntityPlayerMPFake p, ItemEntity item, Claims claims) {
        return item.level() == p.level() && item.isAlive() && !item.isInvisibleTo(p)
                && p.distanceToSqr(item) <= 16 && NavigationTerrain.loaded(p.level(), p.blockPosition(), item.blockPosition())
                && p.hasLineOfSight(item) && Salvage.unclaimed(item) && !claims.salvage.protectedDrop(item)
                && claims.salvage.safe(p, item)
                && item.getAge() >= 0 && item.getAge() <= 160
                && item.getItem().getComponentsPatch().isEmpty() && Protection.permits(p, item.blockPosition())
                && !claims.inYard(item.blockPosition()) && !claims.building(item.blockPosition());
    }

    // Only leaves already disconnected from supporting wood. LeafShake rechecks
    // the actual face, natural foliage, reach and claims on the normal mining path.
    static boolean looseSpruce(BlockState state) {
        return state.is(Blocks.SPRUCE_LEAVES) && !state.getValue(BlockStateProperties.PERSISTENT)
                && state.getValue(BlockStateProperties.DISTANCE) == 7 && state.getFluidState().isEmpty();
    }

    private void lookForSeed(EntityPlayerMPFake p) {
        if (leaves.spent() || !p.onGround() || ticks > 44 || probe >= 45) return;
        // One ray per tick at the low part of the crown of the tree just felled.
        int n = probe++;
        var end = origin.offset(n % 3 - 1, 1 + (n / 9 + 2) % 5, n / 3 % 3 - 1);
        var hit = Sight.ray(p, Vec3.atCenterOf(end));
        if (hit == null || hit.isInside() || hit.getType() != HitResult.Type.BLOCK) return;
        var pos = hit.getBlockPos();
        if (Math.abs(pos.getX() - origin.getX()) > 2 || Math.abs(pos.getZ() - origin.getZ()) > 2
                || pos.getY() <= origin.getY() || !Protection.permits(p, pos) || claims.building(pos)
                || claims.inYard(pos) || !nursery && claims.nearSettlement(pos)
                || !looseSpruce(p.level().getBlockState(pos))) return;
        // Use a plain log so neither shears nor a Silk Touch tool takes the leaves.
        int slot = Farm.slot(p, tree.log);
        if (slot >= 0 && Craft.select(p, slot) && p.getMainHandItem().is(tree.log)) leaves.clear(p, pos);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > (leaves == null ? 64 : 112) || !Farm.ready(p) || p.isUsingItem() || p.level() != p.level().getServer().overworld())
            return Outcome.FAILED;
        if (leaves != null && leaves.active()) {
            if (!p.getMainHandItem().is(tree.log) || !p.getMainHandItem().getComponentsPatch().isEmpty())
                return Outcome.FAILED;
            leaves.tick(p);
            return Outcome.RUNNING;
        }
        int slot = Farm.slot(p, tree.sapling);
        int usable = slot < 0 ? 0 : Procure.stock(p,
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(tree.sapling).getPath());
        var action = seed(usable, reserved, nursery, fallen != null && fallen.isAlive());
        if (action == Seed.SEEK) {
            if (beforePickup < 0) beforePickup = usable;
            if (!TimberDrops.room(p, tree.sapling)) return Outcome.FAILED;
            if (fallen == null && leaves != null && ticks <= 60) {
                if (ticks % 5 == 1) fallen = findDrop(p);
                if (fallen == null) {
                    lookForSeed(p);
                    return Outcome.RUNNING;
                }
            }
            if (fallen == null || ticks > (leaves == null ? 36 : 92) || !visible(p, fallen, claims)
                    || !fallen.getItem().is(tree.sapling) || !claims.acquire(p, fallen.blockPosition(), this))
                return Outcome.FAILED;
            var result = pickup.tick(p, fallen.position(), 0.5);
            return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED
                    ? Outcome.RUNNING : Outcome.FAILED;
        }
        if (fallen != null) {
            pickup.stop(p);
            claims.release(this);
            fallen = null;
        }
        if (action == Seed.SAVE) {
            if (beforePickup >= 0 && usable > beforePickup)
                Olympus.LOG.info("event=sapling_saved agent={} kind={} held={}", p.getScoreboardName(),
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(tree.sapling).getPath(), usable);
            return Outcome.SUCCESS;
        }
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.035) return Outcome.RUNNING;
        // The productive harvest never depends on finding a site. Whoever stood 18 ticks beside a stump had tried one spot in each. At most the 17
        // spots in one tick, and only three of them with the long look at the clearing round it. A nursery turns to each spot, so there it is one.
        for (int looks = 0; index < SPOTS.length;) {
            var offset = SPOTS[index++];
            var target = origin.offset(offset[0], 0, offset[1]);
            boolean snowy = nursery && thinSnow(p,target);
            boolean open = (nursery || !claims.nearSettlement(target)) && !claims.besideHouse(target, HOUSE) && !p.getBoundingBox().intersects(new AABB(target))
                    && p.isWithinBlockInteractionRange(target.below(), 0) && (snowy || clear(p, target) && soil(p, target)) && !Place.occupied(p, target);
            if (open && space(p, target)) return plant(p, slot, target, snowy);
            if (nursery || open && ++looks == LOOKS) return Outcome.RUNNING;
        }
        return Outcome.FAILED;
    }

    private Outcome plant(EntityPlayerMPFake p, int slot, BlockPos target, boolean snowy) {
        try {
            if (!reserve(p, target)) return Outcome.RUNNING;
            var ground = target.below();
            var hit = Sight.aim(p, snowy ? target : ground, Vec3.atBottomCenterOf(target).add(0, snowy ? 0.05 : -0.03, 0), ClipContext.Fluid.ANY);
            if (hit == null || hit.getDirection() != Direction.UP) return Outcome.RUNNING;
            int before = p.getInventory().countItem(tree.sapling);
            if (!Craft.select(p, slot) || !p.getMainHandItem().is(tree.sapling)
                    || !p.mayUseItemAt(target, Direction.UP, p.getMainHandItem())) return Outcome.FAILED;
            UseBlock.click(p, hit);
            boolean planted = p.level().getBlockState(target) == tree.planted.defaultBlockState()
                    && p.getInventory().countItem(tree.sapling) == before - 1;
            Olympus.LOG.info("event=sapling agent={} kind={} at={} confirmed={}", p.getScoreboardName(),
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(tree.sapling).getPath(),
                    target.toShortString(), planted);
            if (planted) plantedAt = target.immutable();
            return planted ? Outcome.SUCCESS : Outcome.FAILED;
        } finally {
            claims.release(this);
        }
    }

    // A normal sapling use replaces one layer only if the soil below accepts
    // it. Never inspect or excavate the hidden block underneath the snow.
    private static boolean thinSnow(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.aim(p,pos,Vec3.atBottomCenterOf(pos).add(0,.05,0),ClipContext.Fluid.ANY);
        if (hit == null || hit.getDirection()!=Direction.UP) return false;
        var state = p.level().getBlockState(pos);
        return state.is(Blocks.SNOW) && state.canBeReplaced();
    }

    private static boolean clear(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.ray(p, Vec3.atCenterOf(pos), Sight.RANGE, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir();
    }

    private static boolean soil(EntityPlayerMPFake p, BlockPos target) {
        var ground = target.below();
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(target).add(0, -0.03, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, ground) || hit.getDirection() != Direction.UP) return false;
        return earth(p, ground);
    }

    private static boolean earth(EntityPlayerMPFake p, BlockPos ground) {
        var state = p.level().getBlockState(ground);
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.PODZOL);
    }

    /** A ring of grass or litter on forest soil is fine. Never replace it,
     * or mistake a cultivated plot or a path for the edge of a clearing. */
    private static boolean margin(EntityPlayerMPFake p, BlockPos neighbor) {
        var hit = Sight.soil(p, Vec3.atBottomCenterOf(neighbor).add(0, -.03, 0));
        if (!Sight.hits(hit, neighbor.below()) || hit.getDirection() != Direction.UP
                || !earth(p, neighbor.below())) return false;
        var clear = Sight.soil(p, Vec3.atCenterOf(neighbor));
        if (clear == null || clear.getType() != HitResult.Type.MISS) return false;
        var state = p.level().getBlockState(neighbor);
        return state.isAir() || NavigationTerrain.cover(state);
    }

    private boolean space(EntityPlayerMPFake p, BlockPos target) {
        if (!Protection.permits(p, target) || !Protection.permits(p, target.below())) return false;
        // The crown is usually still there when the last log falls. Only
        // natural, dry leaves may occupy the upper part of a growing column.
        if (!clear(p, target.above())) return false;
        for (int y = 2; y <= 6; y++) {
            var pos = target.above(y);
            var ray = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
            if (ray == null || ray.getType() != HitResult.Type.MISS) return false;
            var state = p.level().getBlockState(pos);
            if (!state.isAir() && !LeafShake.natural(state)) return false;
        }
        // Keep a complete, observed ring of ordinary soil between the sapling and any paths,
        // farms, workstations, other saplings or cliff edges. Never replace vegetation.
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            var neighbor = target.offset(dx, 0, dz);
            if (!margin(p, neighbor) && !(nursery && thinSnow(p,neighbor))) return false;
        }
        // Reservation and protection checks only. Do not read terrain in the buffer.
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            var column = target.offset(dx, 0, dz);
            for (int y = -1; y <= 6; y++) {
                var pos = column.above(y);
                if (claims.inYard(pos) || claims.building(pos) || Protection.blocked(p.level(), pos)) return false;
            }
        }
        return true;
    }

    private boolean reserve(EntityPlayerMPFake p, BlockPos target) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var pos = target.offset(dx, 0, dz);
            if (!claims.tree(p, pos, this) || !claims.acquire(p, pos.below(), this)) return false;
        }
        return true;
    }

    @Override public String detail() { return fallen == null ? "finding soil for a sapling" : "collecting a sapling"; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (leaves != null) leaves.stop(p);
        pickup.stop(p);
        claims.release(this);
        fallen = null;
    }
}
