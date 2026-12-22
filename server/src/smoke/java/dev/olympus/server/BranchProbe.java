package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Disposable flat fixture. A hidden four-block vein alongside, not inside, a branch. */
public final class BranchProbe {
    private int ticks;
    private Tasks.Completion end;
    private Prospect order;
    private final MineTrail trail = new MineTrail();

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        boolean wall = "wall".equals(System.getProperty("olympus.test.ironRoute"));
        boolean side = "side".equals(System.getProperty("olympus.test.ironRoute"));
        boolean deep = "deepSample".equals(System.getProperty("olympus.test.ironRoute"));
        boolean far = "farSample".equals(System.getProperty("olympus.test.ironRoute"));
        boolean high = "highSeam".equals(System.getProperty("olympus.test.ironRoute"));
        boolean ledge = "ledgeDrop".equals(System.getProperty("olympus.test.ironRoute"));
        boolean offset = "offsetSeam".equals(System.getProperty("olympus.test.ironRoute"));
        boolean iron = wall || "sampleIron".equals(System.getProperty("olympus.test.ironRoute"));
        var start = new BlockPos(48, iron ? 16 : Prospect.DIAMOND_LEVEL, 0);
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(120);
            // Leave a solid wall beyond the deepest seam, as in a buried branch.
            for (int x = -1; x <= 9; x++) for (int z = -5; z <= 6; z++) for (int y = -1; y < 3; y++) {
                boolean face = (wall ? x >= 5 && x <= 6 && z == 0 : x == 3 && (z == 2 || z == 3))
                        && (y == 0 || y == 1);
                if (side) face = x == 4 && (z == 2 || z == 3) && (y == 0 || y == 1);
                if (deep) face = x == 4 && (z == 3 || z == 4) && (y == 0 || y == 1);
                if (far) face = x == 4 && (z == 4 || z == 5) && (y == 0 || y == 1);
                if (high) face = y == 1 && (x == 3 || x == 4) && (z == 3 || z == 4);
                if (offset) face = x == 3 && z == 2 && y == 1
                        || x == 4 && (z == 3 && (y == 0 || y == 1) || z == 4 && y == 1);
                boolean open = x == 0 && z == 0 && (y == 0 || y == 1);
                if (ledge) {
                    face = x == 0 && y == 1 && z == 1;
                    open |= x == 0 && y == 1 && z == 2;
                }
                if (wall && x >= 1 && x <= 3) open = true;
                var rock = iron ? Blocks.STONE : Blocks.DEEPSLATE;
                if (z == -1 && x == 1 && y == 1) rock = Blocks.COPPER_ORE;
                if (z == -1 && x == 2 && y == 1) rock = Blocks.GOLD_ORE;
                var ore = iron ? Blocks.IRON_ORE : Blocks.DEEPSLATE_DIAMOND_ORE;
                level.setBlockAndUpdate(start.offset(x, y, z), (open ? Blocks.AIR : face ? ore : rock).defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(iron ? Items.STONE_PICKAXE : Items.DIAMOND_PICKAXE));
            if (ledge) {
                // Older loose gem at the back of a one-high opening. The
                // front ore must be mined normally before the item is visible.
                var at = Vec3.atBottomCenterOf(start.south(2).above());
                var loose = new net.minecraft.world.entity.item.ItemEntity(level, at.x, at.y, at.z,
                        new ItemStack(Items.DIAMOND), 0, 0, 0);
                level.addFreshEntity(loose);
            }
            if (wall) p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 8));
        }
        if (ticks == 6) {
            if (offset) {
                // Open a familiar eastbound corridor. A fresh side branch
                // remains available even when nearby treads score poorly.
                for (int y = 0; y <= 1; y++) level.setBlockAndUpdate(start.east().above(y), Blocks.AIR.defaultBlockState());
                var old = new MineTrail();
                var lanes = new MiningLanes();
                for (int i = 1; i <= 8; i++) {
                    lanes.report(start.getX(),start.getY(),start.getZ()+i);
                    lanes.report(start.getX(),start.getY(),start.getZ()-i);
                }
                old.record(start.west());
                old.record(start);
                if (Civilization.freshBranch(p,tasks.claims(),old,lanes,Direction.EAST) != Direction.EAST)
                    throw new AssertionError("Ignored a fresh corridor");
                for (int i = 0; i < 12; i++) old.explored(start.getY());
                var sideWall = Civilization.freshBranch(p,tasks.claims(),old,lanes,Direction.EAST);
                if (sideWall.getAxis() != Direction.Axis.Z) throw new AssertionError("Still walking in circles");
                for (int i = 12; i < 64; i++) old.explored(start.getY());
                if (!old.exhausted()) throw new AssertionError("Open loop was not retired");
                old.mined();
                if (old.seekWall()) throw new AssertionError("Fresh cut did not restart the survey");
                for (int y = 0; y <= 1; y++) level.setBlockAndUpdate(start.east().above(y), Blocks.DEEPSLATE.defaultBlockState());
            }
            if (Sight.sees(p, start.offset(wall ? 5 : side || deep || far ? 4 : 3, 1,
                    wall ? 0 : far ? 4 : deep || high ? 3 : 2)))
                throw new AssertionError("Visible before mining");
            order = new Prospect(tasks, Direction.EAST, false, trail, Prospect.Goal.DIAMOND);
            tasks.start(new Agent("Hades", "Hades"), p, UUID.randomUUID(), order, result -> end = result);
        }
        if (end == null && ticks < 2500) return false;
        var product = iron ? Items.RAW_IRON : Items.DIAMOND;
        int gathered = p.getInventory().countItem(product);
        if (wall) for (int i = 1; i <= 3; i++)
            if (!level.getBlockState(start.offset(i, -1, 0)).is(Blocks.COBBLESTONE))
                throw new AssertionError("Bridge missing at " + i + " " + end + " " + order.detail());
        if (ledge && (p.getStats().getValue(net.minecraft.stats.Stats.BLOCK_MINED, Blocks.DEEPSLATE_DIAMOND_ORE) != 1
                || !level.getBlockState(start.south()).isAir() || !level.getBlockState(start.south().below()).is(Blocks.DEEPSLATE)))
            throw new AssertionError("Did not clear the accessible ledge safely, gathered " + gathered + " " + end);
        if (end == null || !end.status().equals("succeeded") || gathered != (ledge ? 2 : 4) || !wall
                && (!level.getBlockState(start.offset(1, 1, -1)).is(Blocks.COPPER_ORE)
                || !level.getBlockState(start.offset(2, 1, -1)).is(Blocks.GOLD_ORE)))
            throw new AssertionError("Branch gathered " + gathered + " at " + p.blockPosition() + " " + end
                    + " " + order.detail() + " drops=" + p.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    p.getBoundingBox().inflate(5)).stream().map(i -> i.getItem() + " " + i.position()).toList()
                    + " remaining=" + BlockPos.betweenClosedStream(start, start.offset(7, 1, 5))
                    .filter(cell -> level.getBlockState(cell).is(iron ? Blocks.IRON_ORE : Blocks.DEEPSLATE_DIAMOND_ORE))
                    .map(BlockPos::toShortString).toList());
        if (!wall && iron) {
            p.getInventory().add(new ItemStack(Items.STONE_AXE));
            p.getInventory().add(new ItemStack(Items.STONE_SHOVEL));
            p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
            p.getInventory().add(new ItemStack(Items.OAK_PLANKS, 8));
            p.getInventory().add(new ItemStack(Items.STICK, 4));
            var next = new VillageWork().outfit(new Agent("Hades", "Hades"), p, tasks, tasks.settlement,
                    0, 0, trail, false);
            if (!trail.miningOre() || trail.returning() || next == null || next.action() == null)
                throw new AssertionError("Volunteer mistook ore trip for a finished quarry");
        }
        Olympus.LOG.info("BRANCH gathered {} {} at Y {} after {} ticks", gathered, product, start.getY(), ticks);
        return true;
    }
}
