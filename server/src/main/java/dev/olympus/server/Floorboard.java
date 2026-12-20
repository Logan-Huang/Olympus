package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Exchange a witnessed dirt surface for one real fitting in the same tick
 * as the final swing. There is no walk across an unfinished excavation. */
final class Floorboard implements Skill {
    private final Claims claims;
    private final Interior home;
    private final Interior.Piece tile;
    private final String item;
    private final StudioFloor project;
    private Excavate cut;

    Floorboard(Claims claims, Interior home, Interior.Piece tile, String item) {
        this(claims, home, tile, item, null);
    }

    Floorboard(Claims claims, Interior home, Interior.Piece tile, String item, StudioFloor project) {
        this.claims = claims;
        this.home = home;
        this.tile = tile;
        this.item = item;
        this.project = project;
    }

    static boolean space(EntityPlayerMPFake p, Claims claims, Interior.Piece tile) {
        return space(p, claims, tile, null);
    }

    static boolean space(EntityPlayerMPFake p, Claims claims, Interior.Piece tile, StudioFloor project) {
        var at = tile.at();
        var top = at.above();
        if (project == null ? !claims.building(at) || claims.inYard(at) : !project.owns(tile)) return false;
        if (!Protection.permits(p, at)
                || !Protection.permits(p, top) || !Protection.permits(p, at.relative(tile.facing()))
                || !p.isWithinBlockInteractionRange(at, 0) || Place.occupied(p, top)
                || p.getBoundingBox().intersects(new AABB(top))) return false;
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(top).add(0, -0.01, 0));
        if (!Sight.hits(hit, at) || hit.getDirection() != Direction.UP || !p.level().getBlockState(top).isAir()) return false;
        var surface = p.level().getBlockState(at);
        return surface.is(Blocks.GRASS_BLOCK) || surface.is(Blocks.DIRT);
    }

    static String check(Interior home, Interior.Piece tile) {
        if (tile.kind() != Interior.Kind.FLOOR) return null;
        var offset = tile.at().subtract(home.door());
        int row = offset.getX() * home.inward().getStepX() + offset.getZ() * home.inward().getStepZ();
        int side = Math.abs(offset.getX()) + Math.abs(offset.getZ()) - row;
        if (row < 2 || row > 3 || side > 1) return null;
        return (row + side) % 2 == 0 ? "white_wool" : "red_wool";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var at = tile.at();
        if (!Farm.ready(p) || !p.onGround() || p.isShiftKeyDown() || !p.blockPosition().equals(tile.stance())
                || !space(p, claims, tile, project) || !claims.acquire(p, at.above(), this)
                || !claims.acquire(p, at.relative(tile.facing()), this)) return Outcome.FAILED;
        var bag = p.getInventory();
        int slot = 0;
        while (slot < 36 && !MenuActions.read(bag.getItem(slot)).id().equals(item)) slot++;
        if (slot == 36 || !(bag.getItem(slot).getItem() instanceof BlockItem board)
                || !p.mayUseItemAt(at, tile.facing().getOpposite(), bag.getItem(slot))
                || !FurnitureStock.matches(Interior.Kind.FLOOR, item) && !item.equals(check(home, tile))) return Outcome.FAILED;
        if (cut == null) cut = Excavate.floor(claims, home, tile, p.level().getBlockState(at), project);
        var result = cut.tick(p);
        if (result != Outcome.SUCCESS) return result;
        // The cut may have swapped the hotbar. Select the paid material again.
        if (!MenuActions.read(bag.getItem(slot)).id().equals(item)) {
            slot = 0;
            while (slot < 36 && !MenuActions.read(bag.getItem(slot)).id().equals(item)) slot++;
        }
        if (slot == 36 || !Craft.select(p, slot) || !p.getMainHandItem().is(board)) return Outcome.FAILED;
        // Only now is the far side of this one-cell socket exposed. Try
        // the other open faces if the floor bridges a natural air pocket.
        var facing = tile.facing();
        for (var dir : new Direction[]{facing, facing.getClockWise(), facing.getCounterClockWise(), Direction.DOWN}) {
            var support = at.relative(dir);
            var point = dir == Direction.DOWN ? Vec3.atBottomCenterOf(at).add(0, -0.01, 0)
                    : Vec3.atBottomCenterOf(at).add(dir.getUnitVec3().scale(0.51)).add(0, 0.91, 0);
            var hit = Sight.aim(p, support, point);
            if (hit == null || hit.getDirection() != dir.getOpposite() || !Protection.permits(p, support)
                    || !claims.acquire(p, support, this) || !p.mayUseItemAt(at, hit.getDirection(), p.getMainHandItem())) continue;
            var state = p.level().getBlockState(support);
            if (state.hasBlockEntity() || !state.getFluidState().isEmpty()
                    || !state.isCollisionShapeFullBlock(p.level(), support)
                    || !(state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.STONE)
                    || state.is(Blocks.DEEPSLATE) || state.is(net.minecraft.tags.BlockTags.PLANKS)
                    || state.is(net.minecraft.tags.BlockTags.WOOL) || state.is(Blocks.COBBLESTONE)
                    || state.is(Blocks.COBBLED_DEEPSLATE))) continue;
            int before = bag.countItem(board);
            UseBlock.click(p, hit);
            if (bag.countItem(board) != before - 1 || !p.level().getBlockState(at).is(board.getBlock())) break;
            FinishReceipt.record(p, at, "floor");
            Olympus.LOG.info("event=home_floor agent={} item={} pos={}", p.getScoreboardName(), item, at.toShortString());
            return Outcome.SUCCESS;
        }
        return Outcome.FAILED;
    }

    @Override public String detail() { return "fitting " + item + " floor at " + tile.at().toShortString(); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        claims.release(this);
    }
}
