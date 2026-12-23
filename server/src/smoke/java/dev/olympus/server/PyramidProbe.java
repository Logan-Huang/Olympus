package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.structures.DesertPyramidPiece;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.Vec3;

/** A disposable trap chamber with actual TNT, a live plate and four unopened structure chests. */
public final class PyramidProbe {
    private Skill trip;
    private BlockPos center;
    private int tick;
    private boolean testedClues;

    public boolean tick(MinecraftServer server, ServerPlayer worker, java.util.function.Consumer<String> command) {
        var p = (EntityPlayerMPFake) worker;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        var vision = tasks.claims().vision;
        check(++tick < 3600 && p.isAlive(), "timeout or death");
        if (center == null) {
            server.tickRateManager().setTickRate(80);
            center = p.blockPosition().above(18).south(16);
            setup(level);
            p.snapTo(Vec3.atBottomCenterOf(center.north(15).above()));
            p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            return false;
        }
        check(level.getBlockState(center.below(11)) == Blocks.STONE_PRESSURE_PLATE.defaultBlockState(), "trap triggered");
        if (trip == null) {
            if (!p.onGround()) return false;
            if (!testedClues) {
                var lintel = center.north(10).above(5);
                for (var pos : new BlockPos[]{lintel.east(), lintel.west(8).below()}) {
                    var hit = Sight.ray(p, Vec3.atCenterOf(pos).add(0, 0, -.499));
                    check(Sight.hits(hit, pos), "missing visible facade clue");
                    var finds = new PyramidFinds();
                    finds.seen(p, pos, level.getBlockState(pos), hit.getDirection(), server.getTickCount());
                    var visit = finds.plan(p, tasks);
                    check(visit != null, "failed to recognize " + pos.toShortString());
                    visit.stop(p);
                }
                testedClues = true;
            }
            vision.observe(p);
            trip = vision.pyramids.plan(p, tasks);
            if (trip == null) return false;
            check(vision.pyramids.plan(p, tasks) == null, "duplicate trip");
        }
        if (tick % 80 == 0) Olympus.LOG.info("PYRAMID tick={} at={} work={}", tick, p.position(), trip.detail());
        var result = trip.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        trip.stop(p);
        check(result == Skill.Outcome.SUCCESS, trip.detail() + " at " + p.position());
        check(p.getBlockY() == center.getY() + 1 && p.getHealth() == p.getMaxHealth(), "unsafe return");
        check(p.containerMenu == p.inventoryMenu && p.getInventory().countItem(Items.SANDSTONE) > 0, "inventory");
        for (var side : Direction.Plane.HORIZONTAL) {
            var box = (ChestBlockEntity) level.getBlockEntity(center.below(11).relative(side, 2));
            check(box != null && box.getLootTable() == null && box.isEmpty(), "missed " + side + " loot");
        }
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            check(level.getBlockState(center.offset(x, -13, z)).is(Blocks.TNT), "TNT changed");
        check(vision.pyramids.plan(p, tasks) == null, "immediate repeat");
        Olympus.LOG.info("PYRAMID_PASS ticks={} chests=4 plate=untouched health={} returned=true", tick, p.getHealth());
        return true;
    }

    private void setup(ServerLevel world) {
        // Lift the complete vanilla structure above the shallow flat-world bedrock.
        for (int x = -10; x <= 10; x++) for (int z = -17; z <= 10; z++)
            world.setBlockAndUpdate(center.offset(x, 0, z), Blocks.SANDSTONE.defaultBlockState());
        int x = center.getX(), z = center.getZ();
        var piece = new DesertPyramidPiece(RandomSource.create(7), x - 10, z - 10);
        piece.setOrientation(Direction.SOUTH); // Door faces north.
        var box = new BoundingBox(x - 10, world.getMinY(), z - 10, x + 10, world.getMaxY(), z + 10);
        piece.postProcess(world, world.structureManager(), world.getChunkSource().getGenerator(),
                RandomSource.create(2), box, ChunkPos.containing(center), center);
        center = new BlockPos(x, piece.getBoundingBox().minY(), z);
        check(world.getBlockState(center).is(Blocks.DYED_TERRACOTTA.blue()), "missing floor");
        check(world.getBlockState(center.north(10).above(5)).is(Blocks.CHISELED_SANDSTONE), "missing lintel");
        for (var side : Direction.Plane.HORIZONTAL) {
            var boxEntity = (ChestBlockEntity) world.getBlockEntity(center.below(11).relative(side, 2));
            check(boxEntity != null && BuiltInLootTables.DESERT_PYRAMID.equals(boxEntity.getLootTable()),
                    "missing vanilla " + side + " chest");
            boxEntity.setLootTableSeed(817 + side.get2DDataValue());
        }
    }

    private static void check(boolean good, String detail) {
        if (!good) throw new AssertionError("pyramid " + detail);
    }
}
