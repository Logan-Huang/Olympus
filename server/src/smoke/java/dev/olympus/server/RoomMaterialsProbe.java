package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.BedBlock;
import org.slf4j.LoggerFactory;

/** Disposable phase 91. Exercise the exact two-cell bed click and wild cane errand. */
public final class RoomMaterialsProbe {
    private int ticks, layouts, cuttings;
    private Tasks tasks;
    private BlockPos root;
    private Skill harvest;

    public boolean tick(ServerPlayer player) {
        var p = (EntityPlayerMPFake) player;
        var world = p.level();
        var bag = p.getInventory();
        if (layouts > 0) {
            int index = layouts - 1;
            String style = StudioHouses.STYLES.get(index / 12);
            int span = new int[]{7, 11, 15}[index / 4 % 3];
            var plan = Blueprint.cottage(style, span, span == 15 ? 9 : 7, "oak", index % 4);
            String name = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
            var home = new ProjectJournal.Entry(1, name, "built", -13, 94, 17, plan.width(), plan.depth(),
                    java.util.List.of("Daedalus", "Orion", "Demeter"), plan.blocks(),
                    java.util.stream.IntStream.range(0, plan.blocks().size()).boxed().toList());
            var room = Interior.from(home);
            var orders = Interior.planned(home);
            int count = 0;
            for (var part : StudioFittings.parts(name, span)) {
                if (!part.group().equals("furniture")) continue;
                var pos = room.door().relative(room.inward(), part.row())
                        .relative(room.inward().getCounterClockWise(), part.across()).above(part.height());
                var id = switch (part.job()) {
                    case BED -> "white_bed";
                    case SHELF -> "oak_slab";
                    default -> part.job().name().toLowerCase(java.util.Locale.ROOT);
                };
                check(id.equals(orders.get(pos)), "Missing " + style + "/" + span + "/" + index%4 + " " + id + " " + pos);
                count++;
            }
            check(orders.size() == count, "Unplanned furniture");
            var extras = room.additions(home);
            String context = style + "/" + span + "/" + index%4 + " " + extras;
            check(extras.stream().filter(p0 -> p0.kind() == Interior.Kind.CHEST).count() == 2
                    && extras.stream().filter(p0 -> p0.kind() == Interior.Kind.BED).count() == 1,
                    "Missing expansion bays " + context);
            var occupied = new java.util.HashSet<BlockPos>();
            for (var piece : room.pieces()) {
                occupied.add(piece.at());
                occupied.add(piece.head());
            }
            for (var extra : extras) {
                check(occupied.add(extra.at()) && (extra.kind() != Interior.Kind.BED || occupied.add(extra.head()))
                        && !occupied.contains(extra.stance()) && extra.at().equals(extra.stance().relative(extra.facing()))
                        && extra.facing().getAxis() != room.inward().getAxis(), "Blocked aisle " + context);
            }
            check(extras.get(0).at().distManhattan(extras.get(1).at()) >= 2, "Adjacent chests " + context);
            if (layouts++ < StudioHouses.STYLES.size() * 12) return false;
            LoggerFactory.getLogger("olympus-test").info("STUDIO_LAYOUTS verified={}", layouts - 1);
            return true;
        }
        check(++ticks < 600, "No observed cane or timed out");
        if (ticks == 1) {
            tasks = StockProbe.tasks();
            var claims = tasks.claims();
            var plan = CustomHouse.create("hearth", 9, 10, "oak", null, null);
            var cell = plan.beds().keySet().iterator().next();
            var local = new BlockPos(cell.x(), cell.y(), cell.z());
            var foot = p.blockPosition().west();
            var facing = Direction.WEST;
            var head = foot.relative(facing);
            bag.clearContent();
            bag.add(new ItemStack(Blocks.BED.red().asItem()));
            bag.add(new ItemStack(Blocks.BED.white().asItem()));
            world.setBlockAndUpdate(foot.below(), Blocks.OAK_PLANKS.defaultBlockState());
            world.setBlockAndUpdate(head.below(), Blocks.STONE_BRICKS.defaultBlockState());
            var bed = FurnitureFit.forCustomBed(claims, foot, facing, "oak");
            check(bed.tick(p) == Skill.Outcome.FAILED, "No active yard");
            claims.reserveYard(foot.subtract(local).north(), plan);
            check(bed.tick(p) == Skill.Outcome.FAILED, "Wrong cell accepted");
            claims.reserveYard(foot.subtract(local), plan);
            check(bed.tick(p) == Skill.Outcome.SUCCESS, "Approved bed rejected");
            bed.stop(p);
            check(world.getBlockState(foot).is(Blocks.BED.white()) && world.getBlockState(head).is(Blocks.BED.white())
                    && world.getBlockState(foot).getValue(BedBlock.PART) == BedPart.FOOT
                    && world.getBlockState(head).getValue(BedBlock.PART) == BedPart.HEAD
                    && bag.countItem(Blocks.BED.red().asItem()) == 1 && bag.countItem(Blocks.BED.white().asItem()) == 0, "Incorrect bed payment");
            claims.releaseYard();
            root = p.blockPosition().south(5);
            world.setBlockAndUpdate(root.below().south(), Blocks.WATER.defaultBlockState());
            world.setBlockAndUpdate(root, Blocks.SUGAR_CANE.defaultBlockState());
            world.setBlockAndUpdate(root.above(), Blocks.SUGAR_CANE.defaultBlockState());
            world.setBlockAndUpdate(root.above(2), Blocks.SUGAR_CANE.defaultBlockState());
            check(!BookCane.upper(p, claims, root.above()), "Middle cut accepted");
            check(!BookCane.upper(p, claims, root), "Unsafe bottom cut accepted");
            return false;
        }
        if (harvest == null) {
            tasks.claims().vision.observe(p);
            harvest = BookCane.find(p, tasks);
            if (harvest == null) return false;
        }
        var result = harvest.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        harvest.stop(p);
        check(result == Skill.Outcome.SUCCESS, "Cane failed " + harvest.detail() + " " + p.position());
        cuttings++;
        int rise = cuttings % 2 == 1 ? 2 : 1;
        check(world.getBlockState(root).is(Blocks.SUGAR_CANE) && world.getBlockState(root.above(rise)).isAir()
                && bag.countItem(Items.SUGAR_CANE) == cuttings, "Unpaid cane or lost stalk");
        if (cuttings < 8) {
            if (rise == 2) check(world.getBlockState(root.above()).is(Blocks.SUGAR_CANE), "Harvested both at once");
            else {
                // The test fixture regrows the same column. Vanilla drops scatter
                // randomly, including to the far side of the rooted stalk.
                world.setBlockAndUpdate(root.above(), Blocks.SUGAR_CANE.defaultBlockState());
                world.setBlockAndUpdate(root.above(2), Blocks.SUGAR_CANE.defaultBlockState());
            }
            harvest = null;
            return false;
        }
        LoggerFactory.getLogger("olympus-test").info("ROOM_MATERIALS ticks={} whiteBed=1 cane=8 root=intact", ticks);
        layouts = 1;
        return false;
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
