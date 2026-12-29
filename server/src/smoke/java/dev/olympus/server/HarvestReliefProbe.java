package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Isolated two-terrace setup. A later yard reservation closes the nearer
 * recorded field. Neither player starts with a ration or harvested wheat. */
final class HarvestReliefProbe {
    private final BlockPos start = new BlockPos(12, 72, 12);
    private final Agent helper = new Agent("Atlas", "Atlas");
    private final VillageWork village = new VillageWork();
    private final RiversideGarden.Site near = new RiversideGarden.Site(start.south(8), Direction.SOUTH, true);
    private final RiversideGarden.Site far = new RiversideGarden.Site(start.east(32), Direction.EAST, true);
    private Skill job;
    private RationMeeting meeting;
    private int ticks;
    private boolean ready, delivered;

    private void plant(MinecraftServer server, Agent owner, RiversideGarden.Site site) {
        var level = server.overworld();
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(site.center().relative(site.river(), i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var at : site.plots()) {
            level.setBlockAndUpdate(at.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(at, Blocks.WHEAT.defaultBlockState());
        }
        village.gardenFor(owner).restore(site.plots().stream()
                .map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            command.accept("mode Hades manual");
            command.accept("spawn Atlas");
            return false;
        }
        var level = server.overworld();
        var donor = (EntityPlayerMPFake) server.getPlayerList().getPlayer(helper.id());
        var patient = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (ticks > 2400) throw new AssertionError("No loaf " + (job == null ? "setup" : job.detail()));
        if (donor == null || patient == null) return false;
        var tasks = StockProbe.tasks();
        if (!ready) {
            ready = true;
            command.accept("mode Atlas manual");
            for (var pos : BlockPos.betweenClosed(start.offset(-6,-1,-4), start.offset(37,-1,11)))
                level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            plant(server, new Agent("Demeter", "Demeter"), near);
            plant(server, new Agent("Persephone", "Persephone"), far);
            tasks.claims().reserveYard(new AABB(near.center()));
            donor.snapTo(Vec3.atBottomCenterOf(start));
            patient.snapTo(Vec3.atBottomCenterOf(start.west(3)));
            donor.connection.resetPosition();
            patient.connection.resetPosition();
            patient.getFoodData().setFoodLevel(16);
            patient.getFoodData().setSaturation(0);
            patient.setHealth(3);
            donor.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));
            donor.getInventory().add(new ItemStack(Items.BONE, 6));
            return false;
        }
        if (!delivered) {
            if (job == null) {
                if (!donor.onGround() || !patient.onGround()) return false;
                job = new ReliefScout().plan(donor, tasks, tasks.settlement, patient,
                        () -> patient.getHealth() <= 6, false, plan -> {
                            if (meeting != null || donor.getInventory().countItem(Items.BREAD) != 1)
                                throw new AssertionError("Meeting before baking or repeated announcement");
                            meeting = plan;
                        },
                        () -> village.helpFields(helper, donor, tasks, patient));
                if (job == null) throw new AssertionError("No emergency harvest");
            }
            var result = job.tick(donor);
            if (result == Skill.Outcome.RUNNING) return false;
            job.stop(donor);
            if (result != Skill.Outcome.SUCCESS || meeting == null || patient.getInventory().countItem(Items.BREAD) != 1
                    || donor.getInventory().countItem(Items.BONE) == 6
                    || donor.getInventory().countItem(Items.OAK_PLANKS) > 0
                    || donor.getInventory().countItem(Items.CRAFTING_TABLE) != 1
                    || donor.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) != 1
                    || donor.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT) != 3
                    || far.plots().stream().anyMatch(at -> !level.getBlockState(at).is(Blocks.WHEAT))
                    || near.plots().stream().anyMatch(at -> !level.getBlockState(at).is(Blocks.WHEAT)))
                throw new AssertionError(job.detail() + " at " + donor.position() + " pack=" + MenuActions.inventory(donor));
            delivered = true;
            tasks.claims().releaseYard();
            command.accept("mode Hades civilization");
        }
        if (patient.getHealth() <= 6) return false;
        if (patient.getInventory().countItem(Items.BREAD) != 0 || patient.getFoodData().getFoodLevel() < 18)
            throw new AssertionError("Bread not consumed");
        Olympus.LOG.info("HARVEST_RELIEF ticks={} food={} health={} harvested=3 replant=6", ticks,
                patient.getFoodData().getFoodLevel(), patient.getHealth());
        return true;
    }
}
