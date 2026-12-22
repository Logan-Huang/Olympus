package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.Map;

/** Phase 93 only. A one-block schematic with no finished materials or ingredients in inventory. */
final class QuartzProbe {
    private static final String MODE = System.getProperty("olympus.test.quartzTrip", "false");
    private static final BlockPos AWAY = new BlockPos(0, 40, -1);
    private boolean entered, returned;

    private static final boolean SMOOTH = MODE.equals("smooth");
    private static final boolean SHORES = MODE.equals("shores");
    private static final boolean BANK = MODE.equals("bank");
    private static final boolean CAST = MODE.equals("cast") || SHORES || BANK;
    private static final boolean KIT = MODE.equals("kit");
    private static final boolean SLATE = MODE.equals("slate");
    private static final boolean BLACKSTONE = MODE.equals("blackstone") || SHORES;
    private static final boolean CRIMSON = MODE.equals("crimson");
    private static final boolean ESTATE = MODE.equals("estate");
    static boolean enabled() { return MODE.equals("true") || MODE.equals("gate") || MODE.equals("hidden")
            || SMOOTH || CAST || SLATE || BLACKSTONE || CRIMSON || ESTATE || KIT; }
    static SchematicProbe.Spec spec() {
        return new SchematicProbe.Spec("Quartz-test", 1, 1, 1,
                Map.of(BlockPos.ZERO, "minecraft:" + (SMOOTH ? "smooth_quartz" : SLATE ? "polished_deepslate"
                        : BLACKSTONE ? "polished_blackstone" : CRIMSON ? "crimson_planks" : "quartz_block")));
    }

    void prepare(MinecraftServer server, SchematicPlan plan) {
        if (ESTATE) {
            var minerals = plan.report.materials().stream().filter(l -> SchematicSupply.mineral(l.item())).toList();
            Olympus.LOG.info("ESTATE_SURVEY minerals={} supplied={} skipped={}", minerals,
                    plan.report.materials().stream().filter(l -> l.tier().equals("supplied")).toList(), plan.report.skipped());
            check(plan.bill.containsKey("cobbled_deepslate") && minerals.stream().noneMatch(l -> l.tier().equals("supplied")),
                    "Expected a deepslate design with self-sourced stone");
        } else check(plan.report.buildable() == 1 && plan.report.supplied() == 0, "No production route: " + plan.report);
        if (SLATE || ESTATE) {
            for (int x = -14; x <= -6; x++) for (int z = -8; z <= -4; z++)
                server.overworld().setBlock(new BlockPos(x, -60, z), Blocks.DEEPSLATE.defaultBlockState(), 2);
            for (var p : server.getPlayerList().getPlayers()) p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            return;
        }
        var nether = server.getLevel(Level.NETHER);
        nether.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        for (int x = -9; x <= 9; x++) for (int z = -9; z <= 9; z++) for (int y = -1; y <= 6; y++) {
            var pos = AWAY.offset(x, y, z);
            boolean solid = y == -1 || y == 6 || Math.abs(x) == 9 || Math.abs(z) == 9;
            nether.setBlock(pos, (solid ? Blocks.NETHERRACK : Blocks.AIR).defaultBlockState(), 2);
        }
        gate(nether, AWAY);
        int x = MODE.equals("hidden") ? 10 : 8;
        var material = BLACKSTONE ? Blocks.BLACKSTONE : CRIMSON ? Blocks.CRIMSON_STEM : Blocks.NETHER_QUARTZ_ORE;
        for (int y = 0; y <= 1; y++) for (int z = 1; z <= 2; z++)
            nether.setBlock(AWAY.offset(x, y, z), material.defaultBlockState(), 2);
        if (BANK) {
            // The dry ground around the pool is a tread below the
            // lookout. The mason starts without either bucket or igniter.
            for (int dx=4; dx<=21; dx++) for (int dz=-11; dz<=3; dz++)
                server.overworld().setBlock(new BlockPos(dx,-61,dz), Blocks.AIR.defaultBlockState(), 2);
            for (int dx=8; dx<=13; dx++) for (int dz=-5; dz<=-3; dz++)
                server.overworld().setBlock(new BlockPos(dx,-62,dz), Blocks.LAVA.defaultBlockState(), 2);
            for (int dx=-9; dx<=-6; dx++) for (int dz=-6; dz<=-3; dz++)
                server.overworld().setBlock(new BlockPos(dx,-61,dz), Blocks.WATER.defaultBlockState(), 2);
            server.overworld().setBlock(new BlockPos(-2,-60,-6), Blocks.CRAFTING_TABLE.defaultBlockState(),2);
        } else if (SHORES) {
            // The crew starts at x=1..5. Neither bank is in the portal
            // scan's twelve-block footprint or FillBucket's range.
            for (int dx = 33; dx <= 38; dx++) for (int dz = -5; dz <= -3; dz++)
                server.overworld().setBlock(new BlockPos(dx, -61, dz), Blocks.LAVA.defaultBlockState(), 2);
            for (int dx = -33; dx <= -26; dx++) for (int dz = -10; dz <= 1; dz++)
                server.overworld().setBlock(new BlockPos(dx, -61, dz), Blocks.WATER.defaultBlockState(), 2);
        } else if (CAST) {
            for (int dx = 7; dx <= 12; dx++) for (int dz = -1; dz <= 1; dz++)
                server.overworld().setBlock(new BlockPos(dx, -61, dz), Blocks.LAVA.defaultBlockState(), 2);
            for (int dx = -5; dx <= -2; dx++) for (int dz = -10; dz <= -8; dz++)
                server.overworld().setBlock(new BlockPos(dx, -60, dz), Blocks.GRAVEL.defaultBlockState(), 2);
        } else if (!MODE.equals("true") && !KIT) gate(server.overworld(), new BlockPos(1, -60, -10));
        for (var p : server.getPlayerList().getPlayers()) {
            var inv = p.getInventory();
            check(inv.isEmpty(), "Expected empty worker");
            if (KIT) inv.add(new ItemStack(Items.OAK_LOG, 3));
            else inv.add(new ItemStack(CAST ? Items.DIAMOND_PICKAXE : Items.STONE_PICKAXE));
            if (CAST) {
                inv.add(new ItemStack(Items.COBBLESTONE, 16));
                if (!BANK) inv.add(new ItemStack(SHORES ? Items.BUCKET : Items.WATER_BUCKET));
                if (SHORES || BANK) inv.add(new ItemStack(Items.FLINT));
                inv.add(new ItemStack(Items.IRON_INGOT, BANK ? 4 : 1));
            }
            if (SMOOTH || KIT) {
                inv.add(new ItemStack(Items.FURNACE));
                inv.add(new ItemStack(Items.COAL));
            }
            if (MODE.equals("true") || KIT) {
                inv.add(new ItemStack(Items.OBSIDIAN, 10));
                inv.add(new ItemStack(Items.DIRT, 8));
                inv.add(new ItemStack(Items.FLINT));
                inv.add(new ItemStack(KIT ? Items.RAW_IRON : Items.IRON_INGOT));
            }
        }
    }

    boolean observe(MinecraftServer server, SchematicBuild build) {
        var players = server.getPlayerList().getPlayers();
        if (ESTATE) {
            int mined = players.stream().mapToInt(p -> p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DEEPSLATE)).sum();
            int used = players.stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE)).sum();
            check(build.ticks() < 7200, "No paid deepslate installed, mined=" + mined + " used=" + used);
            if (mined <= 0 || used <= 0 || build.verified() <= build.prefilled()) return false;
            Olympus.LOG.info("ESTATE_PAYMENT ticks={} deepslate={} used={} verified={}", build.ticks(), mined, used, build.verified());
            return true;
        }
        long away = players.stream().filter(p -> p.level().dimension() == Level.NETHER).count();
        check(away <= 1 && build.scouting().size() <= 1, "Redundant expeditions");
        if (away > 0) {
            check(!returned, "Repeated the Nether survey");
            entered = true;
        }
        if (entered && away == 0) returned = true;
        var resource = SLATE ? Blocks.DEEPSLATE : BLACKSTONE ? Blocks.BLACKSTONE : CRIMSON ? Blocks.CRIMSON_STEM : Blocks.NETHER_QUARTZ_ORE;
        var result = SLATE ? Blocks.POLISHED_DEEPSLATE : BLACKSTONE ? Blocks.POLISHED_BLACKSTONE
                : CRIMSON ? Blocks.CRIMSON_PLANKS : Blocks.QUARTZ_BLOCK;
        int mined = players.stream().mapToInt(p -> p.getStats().getValue(Stats.BLOCK_MINED, resource)).sum();
        int crafted = players.stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_CRAFTED, result.asItem())).sum();
        var block = SMOOTH ? Blocks.SMOOTH_QUARTZ : result;
        int used = players.stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, block.asItem())).sum();
        int frames = players.stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_USED, Items.OBSIDIAN)).sum();
        if (MODE.equals("hidden")) {
            check(mined + crafted + used + build.verified() == 0, "Mined through an opaque wall");
            if (!returned || !build.scouting().isEmpty()) return false;
        } else {
            if (!build.status().contains("built")) return false;
            check(returned != SLATE && away == 0 && mined == (CRIMSON ? 1 : 4)
                    && crafted == (SMOOTH || result == Blocks.QUARTZ_BLOCK ? 1 : 4) && used == 1
                    && server.overworld().getBlockState(build.origin).is(block),
                    "Unpaid block: returned=" + returned + ", mined=" + mined + ", crafted=" + crafted + ", used=" + used);
        }
        check(frames == (MODE.equals("true") || CAST || KIT ? 10 : 0), "Wrong obsidian use: " + frames);
        if (KIT) {
            int picks = players.stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_CRAFTED, Items.WOODEN_PICKAXE)).sum();
            int ingots = players.stream().mapToInt(p -> p.getStats().getValue(Stats.ITEM_CRAFTED, Items.IRON_INGOT)).sum();
            check(picks > 0 && ingots > 0, "Missing kit not made: picks=" + picks + " iron=" + ingots);
        }
        if (CAST) check(players.stream().mapToInt(p -> p.getStats().getValue(Stats.BLOCK_MINED, Blocks.OBSIDIAN)).sum() >= 10,
                "No mined obsidian");
        if (SHORES || BANK) check(players.stream().anyMatch(p -> p.getInventory().countItem(Items.WATER_BUCKET) == 1
                && p.getStats().getValue(Stats.ITEM_USED, Items.OBSIDIAN) == 10), "Did not recover the water bucket");
        if (BANK) check(players.stream().anyMatch(p -> p.getStats().getValue(Stats.ITEM_CRAFTED,Items.BUCKET) == 1),
                "Did not craft a bucket");
        Olympus.LOG.info("QUARTZ_TRIP mode={} ticks={} obsidian={} mined={} crafted={} placed={} returned={}",
                MODE, build.ticks(), frames, mined, crafted, used, returned);
        return true;
    }

    private static void gate(ServerLevel level, BlockPos foot) {
        for (int x = -1; x <= 2; x++) for (int y = -1; y <= 3; y++) {
            boolean edge = x == -1 || x == 2 || y == -1 || y == 3;
            level.setBlock(foot.offset(x, y, 0), (edge ? Blocks.OBSIDIAN : Blocks.AIR).defaultBlockState(), 2);
        }
        level.setBlockAndUpdate(foot, Blocks.FIRE.defaultBlockState());
        check(level.getBlockState(foot).is(Blocks.NETHER_PORTAL), "Failed to light test portal");
    }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }
}
