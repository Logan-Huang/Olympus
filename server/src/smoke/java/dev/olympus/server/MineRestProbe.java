package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Disposable mine entrance, prior house receipt and reported stairs. A miner
 * can harvest a neighbor's plot, accept a short delivery or time out. */
final class MineRestProbe {
    private static final BlockPos START = new BlockPos(24, 56, 12);
    private final Agent miner = new Agent("Hades", "Hades");
    private final boolean field = "rest".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean delivery = "restDonor".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean order = "restOrder".equals(System.getProperty("olympus.test.mineBay"));
    private final Agent donor = new Agent("Atlas", "Atlas");
    private final RiversideGarden.Site site = new RiversideGarden.Site(START.south(12), Direction.SOUTH, true);
    private Initiative brain;
    private int ticks, stop, launch;

    private void setup(EntityPlayerMPFake p, Tasks tasks) throws ReflectiveOperationException {
        var level = p.level();
        var manager = Olympus.class.getDeclaredField("manager");
        manager.setAccessible(true);
        var initiative = AgentManager.class.getDeclaredField("initiative");
        initiative.setAccessible(true);
        brain = (Initiative) initiative.get(manager.get(null));
        var plan = Blueprint.cottage("tide", 7, 7, "oak", 2);
        tasks.settlement.record(new ProjectJournal.Entry(1, "Tide house", "built", 18, 56, 2, 7, 7,
                List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                IntStream.range(0, plan.blocks().size()).boxed().toList()));
        for (var at : BlockPos.betweenClosed(START.offset(-18, -1, -12), START.offset(5, -1, 20)))
            level.setBlock(at, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        var witness = new MineTrail();
        for (int i = 0; i <= 42; i++) {
            var at = START.east(i).below(i);
            level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), 2);
            for (int j = 0; j <= 3; j++) level.setBlock(at.above(j), Blocks.AIR.defaultBlockState(), 2);
            if (i <= 40) witness.record(at);
        }
        var routes = Landmarks.class.getDeclaredField("routes");
        routes.setAccessible(true);
        p.snapTo(Vec3.atBottomCenterOf(START.east(40).below(40)));
        p.connection.resetPosition();
        ((MineRoutes) routes.get(tasks.landmarks)).report(p, witness);
        p.snapTo(Vec3.atBottomCenterOf(START.west(1)));
        p.connection.resetPosition();
        p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
        p.getInventory().add(new ItemStack(Items.STONE_AXE));
        p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
        p.getInventory().add(new ItemStack(Items.STICK, 12));
        p.getInventory().add(new ItemStack(Items.OAK_PLANKS, 32));
        p.getInventory().add(new ItemStack(Items.OAK_LOG, 16));
        if (order) p.getInventory().add(new ItemStack(Blocks.WOOL.white().asItem(), 3));
        if (!field) return;
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(site.center().relative(site.river(), i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : site.plots()) {
            level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(at, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
        }
        var farms = Initiative.class.getDeclaredField("village");
        farms.setAccessible(true);
        var village = (VillageWork) farms.get(brain);
        village.gardenFor(new Agent("Demeter", "Demeter")).restore(site.plots().stream()
                .map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
        p.getInventory().add(new ItemStack(Items.WHEAT_SEEDS, 3));
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!(server.getPlayerList().getPlayer(miner.id()) instanceof EntityPlayerMPFake p)) return false;
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            if (delivery) command.accept("spawn Atlas");
            server.tickRateManager().setTickRate(120);
            try { setup(p, tasks); }
            catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
        }
        var helper = server.getPlayerList().getPlayer(donor.id());
        if (delivery && ticks == 20) {
            if (helper == null) { ticks--; return false; }
            command.accept("mode Atlas manual");
            helper.snapTo(Vec3.atBottomCenterOf(START.west(6)));
            helper.connection.resetPosition();
            helper.getInventory().add(new ItemStack(Items.BREAD));
            command.accept("mode Atlas civilization");
        }
        if (ticks == 20) {
            p.setHealth(7.87f);
            p.getFoodData().setFoodLevel(14);
            p.getFoodData().setSaturation(0);
            command.accept("mode Hades civilization");
        }
        if (stop == 0 && brain.awaitingMeal(miner, server.getTickCount())) {
            stop = ticks;
            if (order) {
                command.accept("work Hades bed");
                if (brain.awaitingMeal(miner, server.getTickCount())) throw new AssertionError("Blocking explicit order");
            }
        }
        String status = tasks.report(miner) + " at " + p.position() + " stop=" + stop
                + " health=" + p.getHealth() + " food=" + p.getFoodData().getFoodLevel();
        if (order && stop > 0) {
            if (ticks - stop >= 360) throw new AssertionError("Delayed order " + status);
            if (tasks.busy(miner) || p.getInventory().countItem(Blocks.BED.white().asItem()) != 1) return false;
            if (p.getInventory().countItem(Blocks.WOOL.white().asItem()) != 0
                    || p.getStats().getValue(Stats.ITEM_CRAFTED, Blocks.BED.white().asItem()) != 1)
                throw new AssertionError("Missing bed payment " + status);
            Olympus.LOG.info("MINE_REST order=bed ticks={} {}", ticks, status);
            return true;
        }
        if (launch == 0 && status.contains("following the shared mine staircase")) {
            launch = ticks;
            if (stop == 0 || ((field || delivery) ? p.getHealth() < 10 : ticks - stop < 360))
                throw new AssertionError("Missed recovery " + status);
            Olympus.LOG.info("MINE_REST launch={} {}", ticks, status);
        }
        if (ticks > 2400) throw new AssertionError("Did not resume " + status);
        if (ticks < 20 || p.getBlockY() > START.getY() - 4) return false;
        if (launch == 0) throw new AssertionError("Missed staircase " + status);
        if (delivery && (helper == null || helper.getInventory().countItem(Items.BREAD) > 0
                || p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) != 1))
            throw new AssertionError("Missed delivery " + status);
        if (field && (p.getHealth() < 10 || p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) < 1
                || p.getInventory().countItem(Items.BREAD) != 0
                || p.getInventory().countItem(Items.CRAFTING_TABLE) != 1
                || site.plots().stream().anyMatch(at -> !p.level().getBlockState(at).is(Blocks.WHEAT))))
            throw new AssertionError("Skipped meal or replant " + status);
        Olympus.LOG.info("MINE_REST field={} helper={} ticks={} {}", field, delivery, ticks, status);
        return true;
    }
}
