package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import org.slf4j.LoggerFactory;

/** Disposable phase 64. Furnish the actual paid shell with a known inventory. */
public final class StudioRoomProbe {
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final Tasks tasks = StockProbe.tasks();
    private final ProjectJournal.Entry home = tasks.settlement.completed().getFirst();
    private final Interior room = Interior.from(home);
    private final String wood = StudioTimber.species(room.entrance());
    // Reproduce a lived-in Hearthwest. One worker can fit the stove straight
    // away but needs to cut actual birch for the rest while another build waits.
    private final boolean resupply = home.name().equals("Hearthwest house") && home.width() == 7 && wood.equals("birch");
    private int ticks, errands, shifts;
    private Skill shift;

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake) actor;
        var bag = p.getInventory();
        var world = p.level();
        if (++ticks == 1) {
            // A previously landscaped entrance has no full-height threshold to stand on.
            for (int i = 0; i < 3; i++)
                world.setBlockAndUpdate(room.outside().relative(room.inward().getOpposite(), i).below(),
                        Blocks.DIRT_PATH.defaultBlockState());
            bag.clearContent();
            bag.add(new ItemStack(Blocks.WOOL.red().asItem(), 3));
            bag.add(new ItemStack(Items.OAK_SLAB, 16));
            bag.add(new ItemStack(Items.COBBLESTONE, 8));
            if (!resupply) bag.add(new ItemStack(wood.equals("spruce") ? Items.SPRUCE_LOG : Items.BIRCH_LOG, 16));
            bag.add(new ItemStack(Items.CRAFTING_TABLE));
            bag.add(new ItemStack(Blocks.WOOL.white().asItem(), 3));
            if (!resupply) bag.add(new ItemStack(Items.BOOK, 3));
            else {
                tasks.settlement.expand(1);
                bag.add(new ItemStack(Items.IRON_AXE));
                bag.add(new ItemStack(Items.LEATHER, 3));
                bag.add(new ItemStack(Items.SUGAR_CANE, 9));
                var front = room.inward().getOpposite();
                for (int side : new int[]{-5, 0, 5, 10}) {
                    var root = room.outside().relative(front, 10).relative(front.getClockWise(), side);
                    for (int y = 0; y < 5; ++y) world.setBlockAndUpdate(root.above(y), Blocks.BIRCH_LOG.defaultBlockState());
                    for (int y = 3; y <= 5; ++y) for (int x = -1; x <= 1; ++x) for (int z = -1; z <= 1; ++z) {
                        if (x == 0 && z == 0 && y < 5) continue;
                        world.setBlockAndUpdate(root.offset(x, y, z), Blocks.BIRCH_LEAVES.defaultBlockState()
                                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE,
                                        Math.abs(x) + Math.abs(z) + (y == 5 ? 1 : 0)));
                    }
                }
            }
        }
        check(ticks < (resupply ? 4200 : 1800), "Room timeout " + p.position() + (shift == null ? "" : shift.detail()));
        if (shift == null) {
            var job = tasks.furnishings.plan(agent, p, tasks, tasks.settlement, false);
            if (job == null) return false;
            shift = job.action();
            if (shift instanceof RoomSupplies) errands++;
            else shifts++;
        }
        var outcome = shift.tick(p);
        if (outcome == Skill.Outcome.RUNNING) return false;
        shift.stop(p);
        check(outcome == Skill.Outcome.SUCCESS, "Room failed " + shift.detail() + " " + p.position());
        var archive = FinishReceipt.archive(world);
        var receipts = archive.forHome(home);
        var planned = Interior.planned(home);
        if (resupply && receipts.stream().filter(r -> r.role().equals("furniture")).count() < planned.size()) {
            check(receipts.stream().anyMatch(r -> r.item().equals("furnace")), "Stocked stove waited for the rest");
            LoggerFactory.getLogger("olympus-test").info("STUDIO_ROOM_STEP progress={} ticks={}", shift.detail(), ticks);
            shift = null;
            return false;
        }
        if (resupply) check(errands > 0 && shifts > 1 && bag.countItem(Items.SUGAR_CANE) == 0
                && bag.countItem(Items.LEATHER) == 0 && tasks.settlement.pending() == 1,
                "No genuine split shift, resupply or paid books");
        int furniture = 0, boards = 0;
        for (var part : StudioFittings.parts(home.name(), home.width())) {
            var pos = room.door().relative(room.inward(), part.row())
                    .relative(room.inward().getCounterClockWise(), part.across()).above(part.height());
            String item = switch (part.job()) {
                case FLOOR -> wood + "_planks";
                case SHELF -> wood + "_slab";
                case BED -> "white_bed";
                default -> part.group().equals("furniture") ? part.job().name().toLowerCase(java.util.Locale.ROOT) : "";
            };
            if (item.isEmpty()) continue;
            var observed = BuiltInRegistries.BLOCK.getKey(world.getBlockState(pos).getBlock()).getPath();
            check(item.equals(observed), "Expected " + item + " at " + pos + ", saw " + observed + " " + shift.detail());
            check(receipts.stream().anyMatch(r -> r.x() == pos.getX() && r.y() == pos.getY() && r.z() == pos.getZ()
                    && r.item().equals(item) && r.role().equals(part.group())), "Missing receipt for " + part);
            if (part.job() == StudioFittings.Job.FLOOR) boards++;
            else {
                check(item.equals(planned.get(pos)), "Unplanned fitting at " + pos);
                furniture++;
            }
        }
        check(planned.size() == furniture && bag.countItem(Blocks.WOOL.red().asItem()) == 3, "Wrong manifest or bed color");
        check(!world.getBlockState(room.door()).getValue(DoorBlock.OPEN), "Unsecured front door");
        check(bag.countItem(Items.COBBLESTONE) == 0 && bag.countItem(Items.BOOK) == 0
                && bag.countItem(Blocks.WOOL.white().asItem()) == 0 && bag.countItem(Items.CRAFTING_TABLE) == 1,
                "Incorrect stove, bed, shelf or bench debit");
        LoggerFactory.getLogger("olympus-test").info("STUDIO_ROOM width={} floor={} furniture={} ticks={}",
                home.width(), boards, furniture, ticks);
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
