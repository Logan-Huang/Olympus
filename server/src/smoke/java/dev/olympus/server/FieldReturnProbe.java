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

import java.util.function.Consumer;

/** A reconstructed rain-fed terrace on the generated hillside. One blocked
 * approach, six ripe plants, one workbench, no bread or harvested wheat. */
final class FieldReturnProbe {
    private final boolean miner = "fieldMiner".equals(System.getProperty("olympus.test.shaftReturn"));
    private final boolean hurt = "fieldHurt".equals(System.getProperty("olympus.test.shaftReturn"));
    private final boolean starving = "fieldStarving".equals(System.getProperty("olympus.test.shaftReturn"));
    private final BlockPos start = miner ? new BlockPos(-17, 90, 41) : new BlockPos(1, 103, 92);
    private final RiversideGarden.Site site = new RiversideGarden.Site(new BlockPos(3, 102, 88), Direction.NORTH, true);
    private final Agent grower = miner ? new Agent("Daedalus", "Daedalus") : new Agent("Apollo", "Apollo");
    private final KitchenGarden garden = new KitchenGarden();
    private final boolean automatic = miner || hurt || starving || "fieldLunch".equals(System.getProperty("olympus.test.shaftReturn"));
    private boolean invited;
    private Skill job;
    private int ticks;
    private final java.util.Set<BlockPos> cut = new java.util.HashSet<>();
    private int replanted;

    private void remember(KitchenGarden target) {
        target.restore(site.plots().stream().map(at ->
                new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
    }

    /** Supply a neighbor's field report. Leave the decision to the scheduler. */
    private void lunch(EntityPlayerMPFake p, Consumer<String> command) {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var brain = AgentManager.class.getDeclaredField("initiative");
            brain.setAccessible(true);
            var farms = Initiative.class.getDeclaredField("village");
            farms.setAccessible(true);
            var village = (VillageWork) farms.get(brain.get(manager.get(null)));
            remember(village.gardenFor(new Agent("Demeter", "Demeter")));
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
        p.getFoodData().setFoodLevel(miner ? 9 : starving ? 0 : hurt ? 15 : 10);
        p.getFoodData().setSaturation(0);
        if (hurt) {
            p.setHealth(5);
            p.getInventory().add(new ItemStack(Items.WHEAT, 2));
        }
        if (starving) {
            // The field setup sheds forest litter. Keep it stackable so it
            // cannot occupy the one free slot on the walk to the aisle.
            p.getInventory().setItem(2, new ItemStack(Items.LEAF_LITTER));
            for (int i = 3; i < 35; i++) p.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            if (p.getInventory().getFreeSlot() != 35) throw new AssertionError("Expected one free slot");
        }
        if ((hurt || starving) && Farm.ready(p)) throw new AssertionError("Ordinary farming should be suspended");
        if (miner) {
            p.setHealth(9.367546f);
            command.accept("sethome " + grower.slot());
            command.accept("combat " + grower.slot() + " true");
        }
        command.accept("mode " + grower.slot() + " civilization");
        // Let the existing self-service and donor checks run while still on shift.
        StockProbe.tasks().start(grower, p, java.util.UUID.randomUUID(), new StudioFloor.Pause(240), ignored -> {});
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) { invited = true; command.accept("spawn " + grower.slot()); }
        if (!(server.getPlayerList().getPlayer(grower.id()) instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        if (++ticks == 1) {
            command.accept("mode " + grower.slot() + " manual");
            server.tickRateManager().setTickRate(120);
            level.getChunkAt(start);
            // Trial 12 had a worked step one block below the original surface.
            if (miner) level.setBlockAndUpdate(start, Blocks.AIR.defaultBlockState());
            var path = site.center();
            level.getChunkAt(path);
            for (int i = -1; i <= 1; i++) {
                var at = path.relative(site.river(), i);
                level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(at.below(), Blocks.DIRT_PATH.defaultBlockState());
            }
            for (var at : site.plots()) {
                level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(at, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
            }
            for (int y = 0; y < 3; y++)
                level.setBlockAndUpdate(path.south(2).above(y), Blocks.OAK_LOG.defaultBlockState());
            remember(garden);
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
            if (!miner) p.getInventory().add(new ItemStack(Items.WHEAT_SEEDS, 3));
        }
        if (ticks < 30) return false;
        if (automatic) {
            if (hurt || starving) for (var at : site.plots()) {
                var state = level.getBlockState(at);
                if (state.isAir()) cut.add(at);
                if (cut.contains(at) && state == ((CropBlock) Blocks.WHEAT).getStateForAge(0)) {
                    cut.remove(at);
                    replanted++;
                }
            }
            if (ticks == 30) {
                if (miner && (!p.onGround() || !p.blockPosition().equals(start) || !level.noCollision(p, p.getBoundingBox())))
                    throw new AssertionError("Bad miner start " + p.position());
                lunch(p, command);
            }
            if (miner && StockProbe.tasks().skill(grower).equals("foodtrip"))
                throw new AssertionError("Launched a hunt with an available plot at " + p.position());
            if (ticks > 3000) throw new AssertionError("No lunch at " + p.position()
                    + " wheat=" + p.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT)
                    + " food=" + p.getFoodData().getFoodLevel()
                    + " inventory=" + StorageLedger.totals(MenuActions.inventory(p)));
            if (p.getFoodData().getFoodLevel() <= (hurt ? 17 : starving ? 0 : 10)
                    || p.getInventory().countItem(Items.CRAFTING_TABLE) != 1) return false;
            int harvested = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT);
            int needed = hurt ? 1 : 3;
            int allowed = needed + (miner || starving || hurt ? 1 : 0);
            if (p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) != 1
                    // As on the miner trip, one lost pickup may need one extra ripe plant.
                    || harvested < needed || harvested > allowed
                    || (hurt || starving) && (replanted != harvested || !cut.isEmpty()
                    || p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) != 1)
                    || starving && p.getInventory().countItem(Items.COBBLESTONE) != 32 * 64
                    || p.getInventory().countItem(Items.BREAD) != 0
                    || site.plots().stream().anyMatch(at -> !level.getBlockState(at).is(Blocks.WHEAT)))
                throw new AssertionError("Unexpected harvest at " + p.position() + " harvested=" + harvested
                        + " replanted=" + replanted + " eaten=" + p.getStats().getValue(Stats.ITEM_USED, Items.BREAD)
                        + " crafted=" + p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD)
                        + " inventory=" + StorageLedger.totals(MenuActions.inventory(p)));
            Olympus.LOG.info("FIELD_LUNCH ticks={} harvested={} plants=6 eaten=1 food={} worker={}", ticks,
                    harvested, p.getFoodData().getFoodLevel(), grower.slot());
            return true;
        }
        if (job == null) {
            if (!p.onGround() || !p.blockPosition().equals(start)) throw new AssertionError("Bad start " + p.position());
            job = garden.plan(grower, p, StockProbe.tasks(), 0).action();
            if (!(job instanceof FieldHelp)) throw new AssertionError("No field trip");
        }
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING && ticks < 1600) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS || p.getInventory().countItem(Items.BREAD) != 1
                || p.getInventory().countItem(Items.CRAFTING_TABLE) != 1
                || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT) != 3
                || site.plots().stream().anyMatch(at -> !level.getBlockState(at).is(Blocks.WHEAT))
                || !level.getBlockState(site.center().south(2)).is(Blocks.OAK_LOG))
            throw new AssertionError("Field at " + p.position() + " " + job.detail() + " " + MenuActions.inventory(p));
        Olympus.LOG.info("FIELD_RETURN ticks={} harvested=3 plants=6 bread=1", ticks);
        return true;
    }
}
