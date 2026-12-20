package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.LoggerFactory;
import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** Raw supplies only, after an ordinary crew has completed and verified the exterior. */
final class FurnishingProbe {
    private final boolean gallery;
    private final boolean compact = Boolean.getBoolean("olympus.test.gallerySeven");
    private final boolean carried = Boolean.getBoolean("olympus.test.sharedHome");
    private final BlockPos door;
    private int ticks;
    private boolean inside;
    private int closures;
    private boolean open;
    private int returnAt;
    private ChestBlockEntity guest;

    FurnishingProbe(boolean gallery, BlockPos origin) {
        this.gallery = gallery;
        door = origin.east(compact ? 3 : gallery ? 5 : 1);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        var bag = p.getInventory();
        var level = p.level();
        check(++ticks < 3800 && p.getHealth() == p.getMaxHealth(), "Furnishing timeout or injury");
        if (ticks == 1) {
            // The two starter wall builders finish standing on the porch sockets.
            // End their manual shift, just as the crew would leave for other work.
            if (!gallery) {
                command.accept("remove Hermes");
                command.accept("remove Athena");
            }
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            bag.clearContent();
            if (compact && carried) {
                // First visit mirrors a partly furnished room with no light or shared storage.
                bag.add(new ItemStack(Items.BARREL, 2));
                bag.add(new ItemStack(Items.BIRCH_STAIRS, 4));
                bag.add(new ItemStack(Items.BIRCH_SLAB, 4));
                command.accept("priority Atlas balanced");
                command.accept("mode Atlas civilization");
                return false;
            }
            bag.add(new ItemStack(Items.COBBLED_DEEPSLATE, 8));
            bag.add(new ItemStack(Items.BIRCH_LOG, gallery ? 18 : 3));
            bag.add(new ItemStack(Items.CRAFTING_TABLE));
            if (gallery) {
                bag.add(new ItemStack(Blocks.WOOL.white().asItem(), 6));
                bag.add(new ItemStack(Blocks.WOOL.red().asItem(), 3));
                bag.add(new ItemStack(Items.BOOK, 3));
            }
            if (compact) {
                bag.add(new ItemStack(Items.CHARCOAL));
                bag.add(new ItemStack(Items.STICK));
            }
            command.accept("priority Atlas balanced");
            command.accept("mode Atlas civilization");
            return false;
        }
        if (guest != null) HomeChestProbe.verifyGuest(server, door, guest);
        if (returnAt > 0 && ticks <= returnAt) {
            if (ticks == returnAt) command.accept("mode Atlas civilization");
            return false;
        }
        if (ticks % 200 == 0) command.accept("inspect Atlas");
        var state = level.getBlockState(door);
        check(state.is(gallery ? Blocks.BIRCH_DOOR : Blocks.OAK_DOOR), "Door lost");
        if (open && !state.getValue(DoorBlock.OPEN)) closures++;
        open = state.getValue(DoorBlock.OPEN);
        inside |= p.getBlockZ() > door.getZ();
        if (!inside || open || closures < 2 || p.getBlockZ() >= door.getZ()) return false;
        int span = compact ? 2 : 3;
        var stove = gallery ? door.south(5).west(span) : door.south(2);
        var pantry = gallery ? door.south(4).west(span) : door.north().east();
        if (compact && carried && returnAt == 0) {
            check(level.getBlockState(pantry).is(Blocks.BARREL) && level.getBlockState(pantry.above(2)).isAir()
                    && level.getBlockState(door.south(5).west()).isAir() && bag.countItem(Items.BIRCH_STAIRS) == 4
                    && bag.countItem(Items.BIRCH_SLAB) == 0, "Wrong initial furnishings");
            LoggerFactory.getLogger("olympus-test").info("PARTLY_FURNISHED barrels=2 shelves=4 stairsUsed=0 chest=false light=false");
            command.accept("mode Atlas manual");
            if (HomeChestProbe.GUEST) {
                var pos = door.south(5).west();
                check(level.getBlockState(HomeChestProbe.locker(door)).isAir(), "Alternate bay already occupied");
                level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                guest = (ChestBlockEntity) level.getBlockEntity(pos);
                check(guest != null, "Could not install resident's chest");
                guest.setItem(0, new ItemStack(Items.DIAMOND, 2));
                HomeChestProbe.verifyGuest(server, door, guest);
            }
            bag.add(new ItemStack(Items.COBBLED_DEEPSLATE, 8));
            bag.add(new ItemStack(Items.BIRCH_LOG, 16));
            bag.add(new ItemStack(Items.CRAFTING_TABLE));
            if (HomeChestProbe.GUEST) {
                bag.add(new ItemStack(Blocks.WOOL.white().asItem(), 6));
                bag.add(new ItemStack(Blocks.WOOL.red().asItem(), 3));
            } else bag.add(new ItemStack(Items.STRING, 12));
            bag.add(new ItemStack(Items.BOOK, 3));
            bag.add(new ItemStack(Items.TORCH));
            returnAt = ticks + 170;
            closures = 0;
            inside = false;
            return false;
        }
        if (compact) {
            var torch = level.getBlockState(pantry.above(2));
            check(torch.is(Blocks.WALL_TORCH) && torch.getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.EAST
                    && level.getBlockState(pantry.above()).isAir(), "Wrong wall light or obstructed barrel");
            check(bag.countItem(Items.TORCH) == (carried ? 0 : 3) && bag.countItem(Items.CHARCOAL) == 0
                    && bag.countItem(Items.STICK) == 0, "Torch debit");
            LoggerFactory.getLogger("olympus-test").info("WALL_LIGHT carried={} spareTorches={} verified=true",
                    carried, bag.countItem(Items.TORCH));
        }
        check(level.getBlockEntity(stove) instanceof FurnaceBlockEntity
                && level.getBlockEntity(pantry) instanceof BarrelBlockEntity, "Missing working stove or pantry");
        check(bag.countItem(Items.COBBLED_DEEPSLATE) == 0 && bag.countItem(Items.FURNACE) == 0
                && bag.countItem(Items.BARREL) == 0 && bag.countItem(Items.CRAFTING_TABLE) == 1, "Furniture debit");
        for (int row = 1; row <= (gallery ? 5 : 1); row++) {
            var pos = door.south(row);
            check((gallery && !compact && row == 4 ? level.getBlockState(pos).is(Blocks.TORCH) : level.getBlockState(pos).isAir())
                    && level.getBlockState(pos.above()).isAir(), "Blocked aisle");
        }
        if (gallery) {
            var locker = HomeChestProbe.locker(door);
            check(level.getBlockEntity(locker) instanceof ChestBlockEntity
                    && level.getBlockState(locker.above()).isAir() && bag.countItem(Items.CHEST) == 0,
                    "Missing paid interior chest or blocked lid");
            var bed = door.south(5).east(span - 1);
            for (var part : new BlockPos[]{bed, bed.east()}) {
                var block = level.getBlockState(part);
                check(BuiltInRegistries.BLOCK.getKey(block.getBlock()).getPath().equals("white_bed") && block.getValue(BedBlock.FACING) == Direction.EAST
                        && block.getValue(BedBlock.PART) == (part.equals(bed) ? BedPart.FOOT : BedPart.HEAD), "Invalid bed");
            }
            int boards = 0;
            boolean checked = !(compact && carried) || HomeChestProbe.GUEST;
            for (int row = 1; row <= 5; row++) {
                int extent = compact ? 2 : row >= 4 ? 3 : row == 3 ? 2 : 1;
                for (int side = -extent; side <= extent; side++) {
                    var at = door.south(row).east(side);
                    if (row <= 3 && Math.abs(side) <= 1)
                        check(level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir(), "Blocked entrance " + at);
                    if (!compact && row == 4 && side == 0) continue;
                    // A second visit may only replace exposed earth. Neither an
                    // occupied cabinet base nor a guest's chest may be undermined.
                    if (compact && carried && (side == -2 && (row == 2 || row == 4)
                            || HomeChestProbe.GUEST && row == 5 && side < 0)) {
                        var old = level.getBlockState(at.below());
                        check(old.is(Blocks.GRASS_BLOCK) || old.is(Blocks.DIRT), "Altered occupied footing");
                        continue;
                    }
                    if (!compact && row == 3 && Math.abs(side) == 2 && !level.getBlockState(at).isAir()) continue;
                    boolean rug = checked && (row == 2 || row == 3) && Math.abs(side) <= 1;
                    var expected = !rug ? Blocks.BIRCH_PLANKS : (row + side) % 2 == 0 ? Blocks.WOOL.white() : Blocks.WOOL.red();
                    check(level.getBlockState(at.below()).is(expected), "Wrong floor " + at + " " + level.getBlockState(at.below()));
                    if (!rug) boards++;
                }
            }
            check(level.getBlockState(compact ? door.south(3).west(2) : door.south(5).west(2)).is(Blocks.CRAFTING_TABLE)
                    && level.getBlockState(stove.above(2)).is(Blocks.BARREL)
                    && level.getBlockState(door.south(4).east(span)).is(Blocks.BOOKSHELF)
                    && level.getBlockState(door.south(4).east(span).above(2)).is(Blocks.BIRCH_SLAB), "Incomplete kitchen or book nook");
            check(bag.countItem(Blocks.WOOL.white().asItem()) == 0 && bag.countItem(Blocks.WOOL.red().asItem()) == 0
                    && bag.countItem(Items.BOOK) == 0 && bag.countItem(Items.STRING) == 0,
                    "Wool, bed or book debit");
            LoggerFactory.getLogger("olympus-test").info("FIT_FLOOR planks={} checks={} bench=true pantry=true storage=true", boards, checked ? 6 : 0);
            int billed = boards + 8 + 3 + 4 + 6 + (compact && carried ? 0 : compact ? 18 : 15);
            check((compact && carried ? 64 : 72) - billed == bag.countItem(Items.BIRCH_LOG) * 4
                    + bag.countItem(Items.BIRCH_PLANKS), "Furniture and flooring over- or undercharged");
        }
        int wood = bag.countItem(Items.BIRCH_LOG) * 4 + bag.countItem(Items.BIRCH_PLANKS);
        if (!gallery) check(wood == 3, "Wood balance " + wood);
        LoggerFactory.getLogger("olympus-test").info("FURNISHED gallery={} doorCycles={} woodSpent={} stoneSpent=8 ticks={}",
                gallery, closures, (gallery ? compact && carried ? 64 : 72 : 12) - wood, ticks);
        return true;
    }
}
