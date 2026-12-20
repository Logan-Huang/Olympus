package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.Interior.Kind;
import dev.olympus.server.Interior.Piece;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Fit one approved piece from the aisle. Check both halves of a bed before and after its one click. */
final class FurnitureFit implements Skill {
    private final Claims claims;
    private final Piece piece;
    private final String wood;
    private final boolean customBed;
    private boolean clicked;

    FurnitureFit(Claims claims, Piece piece, String wood) {
        this(claims, piece, wood, false);
    }

    static FurnitureFit forCustomBed(Claims claims, BlockPos foot, Direction facing, String wood) {
        if (!facing.getAxis().isHorizontal() || !CraftPlan.woods().contains(wood))
            throw new IllegalArgumentException("Invalid custom bed");
        return new FurnitureFit(claims, new Piece(Kind.BED, foot.immutable(),
                foot.relative(facing.getOpposite()), facing), wood, true);
    }

    private FurnitureFit(Claims claims, Piece piece, String wood, boolean customBed) {
        this.customBed = customBed;
        this.claims = claims;
        this.piece = piece;
        this.wood = wood;
    }

    static boolean clear(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        return clear(p, claims, at, false);
    }

    private static boolean clear(EntityPlayerMPFake p, Claims claims, BlockPos at, boolean customBed) {
        var floor = at.below();
        boolean permitted = customBed ? claims.activeFloor(at) && claims.activeFloor(floor)
                && !claims.buildingExceptCustom(at) && !claims.buildingExceptCustom(floor) : !claims.inYard(at);
        if (!permitted || !Protection.permits(p, at) || !Protection.permits(p, floor)
                || !p.isWithinBlockInteractionRange(at, 0) || !p.isWithinBlockInteractionRange(floor, 0)
                || Place.occupied(p, at) || p.getBoundingBox().intersects(new AABB(at))) return false;
        var top = Sight.ray(p, Vec3.atBottomCenterOf(at).add(0, -0.01, 0));
        if (!Sight.hits(top, floor) || top.getDirection() != Direction.UP) return false;
        var base = p.level().getBlockState(floor);
        return !base.hasBlockEntity() && base.isCollisionShapeFullBlock(p.level(), floor)
                && base.getFluidState().isEmpty() && p.level().getBlockState(at).isAir();
    }

    private static BlockHitResult wall(EntityPlayerMPFake p, Claims claims, Piece piece) {
        var at = piece.at();
        var anchor = at.relative(piece.facing());
        if (claims.inYard(at) || claims.inYard(anchor) || !Protection.permits(p, at) || !Protection.permits(p, anchor)
                || !p.isWithinBlockInteractionRange(at, 0) || Place.occupied(p, at)
                || p.getBoundingBox().intersects(new AABB(at))) return null;
        // Aim above a chest lid at the face of the verified timber wall
        // when the floor of the stove alcove is hidden from the aisle.
        var point = piece.kind() == Kind.SHELF ? Vec3.atBottomCenterOf(anchor)
                .add(0, at.getY() == piece.stance().getY() ? 0.64 : 0.94, 0)
                : piece.kind() == Kind.STOVE ? Vec3.atBottomCenterOf(anchor).add(0, 0.82, 0)
                : Vec3.atCenterOf(anchor);
        var hit = Sight.aim(p, anchor, point);
        if (hit == null || hit.getDirection() != piece.facing().getOpposite()) return null;
        var wall = p.level().getBlockState(anchor);
        if (!BuiltInRegistries.BLOCK.getKey(wall.getBlock()).getPath().equals(piece.backing())
                || !wall.isFaceSturdy(p.level(), anchor, hit.getDirection()) || wall.hasBlockEntity()
                || !wall.getFluidState().isEmpty() || !p.level().getBlockState(at).isAir()) return null;
        return hit;
    }

    static boolean space(EntityPlayerMPFake p, Claims claims, Piece piece) {
        if (piece.backing() != null && piece.kind() != Kind.STOVE) return wall(p, claims, piece) != null;
        if (!clear(p, claims, piece.at()))
            return piece.kind() == Kind.STOVE && piece.backing() != null && wall(p, claims, piece) != null;
        if (piece.kind() == Kind.BED) return clear(p, claims, piece.head());
        if (piece.kind() != Kind.CHEST) return true;
        // A clear lid and both joinable sides must be in sight. Never let the
        // placement click combine with a resident's chest, even temporarily.
        for (var pos : java.util.List.of(piece.at().above(), piece.at().relative(piece.facing().getClockWise()),
                piece.at().relative(piece.facing().getCounterClockWise()))) {
            if (!Protection.permits(p, pos)) return false;
            // Look into the bay near its open side. Aiming at the centre of a rear wall
            // cube from one block away can hit the next course up instead.
            var point = Vec3.atCenterOf(pos).add(piece.facing().getUnitVec3().scale(0.36));
            if (pos.getY() == piece.at().getY())
                point = point.add(Vec3.atCenterOf(piece.at()).subtract(Vec3.atCenterOf(pos)).scale(0.38));
            var ray = Sight.ray(p, point);
            if (ray == null || ray.getType() != HitResult.Type.MISS
                    && !Sight.hits(ray, pos)) return false;
            var state = p.level().getBlockState(pos);
            if (state.is(Blocks.CHEST) || pos.equals(piece.at().above()) && !state.isAir())
                return false;
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (clicked || !Farm.ready(p) || !p.onGround() || p.isShiftKeyDown()
                || p.level() != p.level().getServer().overworld() || !p.blockPosition().equals(piece.stance())
                || !(customBed ? claims.approvedBed(piece.at(), piece.facing(), wood)
                        && clear(p, claims, piece.at(), true) && clear(p, claims, piece.head(), true)
                        : space(p, claims, piece))
                || !claims.acquire(p, piece.at(), this)
                || !claims.acquire(p, piece.head(), this)) return Outcome.FAILED;
        var stock = FurnitureStock.inputs(piece.kind(), MenuActions.inventory(p), wood);
        int slot = 0;
        while (slot < stock.size() && !FurnitureStock.matches(piece.kind(), stock.get(slot).id())) slot++;
        if (slot == stock.size() || !Craft.select(p, slot)
                || !(p.getMainHandItem().getItem() instanceof BlockItem item)
                || !p.getMainHandItem().getComponentsPatch().isEmpty()) return Outcome.FAILED;
        var at = piece.at();
        boolean lamp = piece.kind() == Kind.LIGHT;
        boolean useWall = piece.backing() != null && (piece.kind() != Kind.STOVE || !clear(p, claims, at));
        if (useWall && !claims.acquire(p, at.relative(piece.facing()), this)) return Outcome.FAILED;
        var hit = useWall ? wall(p, claims, piece)
                : Sight.aim(p, at.below(), Vec3.atBottomCenterOf(at).add(0, -0.01, 0));
        var face = useWall ? piece.facing().getOpposite() : Direction.UP;
        if (hit == null || hit.getDirection() != face || p.getDirection() != piece.facing()
                || !p.mayUseItemAt(at, face, p.getMainHandItem())
                || !p.mayUseItemAt(piece.head(), face, p.getMainHandItem())) return Outcome.FAILED;
        int before = p.getInventory().countItem(item);
        clicked = true;
        UseBlock.click(p, hit);
        var state = p.level().getBlockState(at);
        if (!state.is(lamp ? Blocks.WALL_TORCH : item.getBlock()) || p.getInventory().countItem(item) != before - 1
                || p.containerMenu != p.inventoryMenu) return Outcome.FAILED;
        boolean verified = switch (piece.kind()) {
            case LIGHT -> state.getValue(BlockStateProperties.HORIZONTAL_FACING) == face;
            case BED -> {
                var head = p.level().getBlockState(piece.head());
                yield state.getValue(BedBlock.PART) == BedPart.FOOT && state.getValue(BedBlock.FACING) == piece.facing()
                        && head.is(item.getBlock()) && head.getValue(BedBlock.PART) == BedPart.HEAD
                        && head.getValue(BedBlock.FACING) == piece.facing();
            }
            case STOVE -> state.getValue(BlockStateProperties.HORIZONTAL_FACING) == piece.facing().getOpposite()
                    && p.level().getBlockEntity(at) != null;
            case CHEST -> state.getValue(BlockStateProperties.HORIZONTAL_FACING) == piece.facing().getOpposite()
                    && state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                    == net.minecraft.world.level.block.state.properties.ChestType.SINGLE
                    && p.level().getBlockEntity(at) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity;
            case PANTRY -> p.level().getBlockEntity(at) != null;
            case SHELF -> state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP;
            case BENCH -> state.is(Blocks.CRAFTING_TABLE);
            case BOOKCASE -> state.is(Blocks.BOOKSHELF);
            case FLOOR -> false;
        };
        if (!verified) return Outcome.FAILED;
        FinishReceipt.record(p, at, "furniture");
        Olympus.LOG.info("event=home_fitted agent={} item={} pos={}", p.getScoreboardName(), stock.get(slot).id(), at.toShortString());
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return "fitting " + piece.kind().name().toLowerCase(java.util.Locale.ROOT); }
    @Override public void stop(EntityPlayerMPFake p) { claims.release(this); }
}
