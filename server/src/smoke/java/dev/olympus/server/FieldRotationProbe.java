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

/** An idle resident has enough timber for a bench, no bread, two recorded fields and no planter present. */
final class FieldRotationProbe {
    private final Agent helper = new Agent("Hades", "Hades");
    private final VillageWork village = new VillageWork();
    private final BlockPos start = new BlockPos(12, 72, 12);
    private final RiversideGarden.Site young = new RiversideGarden.Site(start.south(6), Direction.SOUTH, true);
    private final RiversideGarden.Site old = new RiversideGarden.Site(start.east(16), Direction.EAST, true);
    private Skill visit;
    private int ticks;
    private String result;

    private void field(MinecraftServer server, String name, RiversideGarden.Site site) {
        var level = server.overworld();
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(site.center().relative(site.river(), i).below(), Blocks.DIRT_PATH.defaultBlockState());
        for (var plot : site.plots()) {
            level.setBlockAndUpdate(plot.below(), Blocks.FARMLAND.defaultBlockState());
            level.setBlockAndUpdate(plot, ((CropBlock) Blocks.WHEAT).getStateForAge(site == old ? 7 : 0));
        }
        var garden = village.gardenFor(new Agent(name, name));
        garden.restore(site.plots().stream().map(at -> new FieldNotes.Point(at.getX(), at.getY(), at.getZ())).toList(), true);
        if (site == young) garden.checking(server.getTickCount());
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var player = (EntityPlayerMPFake) server.getPlayerList().getPlayer(helper.id());
        if (player == null) return false;
        var level = server.overworld();
        var pack = player.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            command.accept("mode Hades manual");
            for (var pos : BlockPos.betweenClosed(start.offset(-5,-1,-4), start.offset(21,-1,10)))
                level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            field(server, "Demeter", young);
            field(server, "Apollo", old);
            // One trampled plant, one empty tilled plot and a player's different crop.
            level.setBlockAndUpdate(old.plots().get(0), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(old.plots().get(0).below(), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(old.plots().get(1), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(old.plots().get(2), Blocks.CARROTS.defaultBlockState());
            player.snapTo(Vec3.atBottomCenterOf(start));
            player.connection.resetPosition();
            player.getFoodData().setFoodLevel(9);
            pack.add(new ItemStack(Items.OAK_PLANKS, 4));
            pack.add(new ItemStack(Items.WOODEN_HOE));
            pack.add(new ItemStack(Items.WHEAT_SEEDS, 5));
            return false;
        }
        if (ticks > 1000) throw new AssertionError("No loaf " + (visit == null ? "waiting" : visit.detail()));
        if (!player.onGround() && visit == null) return false;
        if (visit == null) {
            visit = village.helpFields(helper, player, StockProbe.tasks(), player);
            if (visit == null) throw new AssertionError("Hungry worker overlooked the second recorded field");
            StockProbe.tasks().start(helper, player, java.util.UUID.randomUUID(), visit, end -> result = end.status());
            return false;
        }
        if (result == null || result.equals("succeeded") && player.getFoodData().getFoodLevel() <= 9) return false;
        if (!result.equals("succeeded") || player.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) != 1
                || pack.countItem(Items.BREAD) != 0 || pack.countItem(Items.OAK_PLANKS) != 0
                || pack.countItem(Items.CRAFTING_TABLE) != 1 || player.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT) != 3
                || Cultivate.tool(player, true, 1) < 0 || pack.getItem(Cultivate.tool(player, true, 1)).getDamageValue() < 1
                || young.plots().stream().anyMatch(at -> !level.getBlockState(at).is(Blocks.WHEAT)))
            throw new AssertionError("Incomplete second harvest " + player.position() + " " + visit.detail()
                    + " wheat=" + pack.countItem(Items.WHEAT) + " planted=" + old.plots().stream()
                    .map(at -> level.getBlockState(at) + " low=" + Sight.hits(Sight.ray(player,
                            Vec3.atBottomCenterOf(at).add(0, .08, 0)), at) + " high=" + Sight.hits(Sight.ray(player,
                            Vec3.atBottomCenterOf(at).add(0, .8, 0)), at)).toList());
        for (int i = 0; i < 6; i++)
            if (!level.getBlockState(old.plots().get(i)).is(i == 2 ? Blocks.CARROTS : Blocks.WHEAT))
                throw new AssertionError("Missing or replaced crop at " + i);
        Olympus.LOG.info("ROTATION_PASSED ticks={} food={} bread=1 harvested=3 replanted=3 repaired=2", ticks,
                player.getFoodData().getFoodLevel());
        return true;
    }
}
