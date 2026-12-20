package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Disposable winding stairs. Both routes include a blind corner away from the destination. */
public final class LoadedReturnProbe {
    private final StairQueueProbe queue = new StairQueueProbe();
    private final MinerRouteProbe miner = new MinerRouteProbe();
    private final ForestReturnProbe forest = new ForestReturnProbe();
    private final DeepReturnProbe deep = new DeepReturnProbe();
    private static final BlockPos HOME = new BlockPos(-10, 94, 20);
    private static final BlockPos GRAVEL = new BlockPos(-3, 59, 44);
    private boolean invited;
    private int ticks;
    private int highest;
    private boolean turned, scoutHome, escortHome, cleared;

    public void prepare(MinecraftServer server) {
        if (Boolean.getBoolean("olympus.test.orionRoute")) miner.prepare(server);
        if (Boolean.getBoolean("olympus.test.stairQueue")) queue.prepare(server);
        var cells = Blueprint.house("rustic", 7, 7, "oak", 1).blocks();
        var entry = new ProjectJournal.Entry(1, "Rustic house", "built", -13, 94, 17, 7, 7,
                List.of("Atlas", "Hermes", "Athena"), cells, IntStream.range(0, cells.size()).boxed().toList());
        try {
            Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-project.json"),
                    new Gson().toJson(entry), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static int surface(int x) { return Math.clamp(x + 81, 94, 99); }

    private static void mine(ServerLevel level) {
        for (int x = -14; x <= 27; x++) for (int z = 12; z <= 49; z++)
            level.setBlock(new BlockPos(x, surface(x) - 1, z), Blocks.STONE.defaultBlockState(), 2);
        var stairs = new ArrayList<BlockPos>();
        stairs.add(new BlockPos(10, 80, 16));
        stairs.add(new BlockPos(10, 80, 17));
        for (int x = 10; x <= 14; x++) stairs.add(new BlockPos(x, 80, 15));
        for (int z = 17; z <= 30; z++) stairs.add(new BlockPos(9, z + 64, z));
        stairs.add(new BlockPos(-5, 57, 46));
        stairs.add(new BlockPos(-5, 57, 45));
        for (int x = -4; x <= 1; x++) stairs.add(new BlockPos(x, x + 62, 45));
        stairs.add(new BlockPos(1, 63, 44));
        for (int x = 1; x <= 22; x++) stairs.add(new BlockPos(x, x + 62, 43));
        // At Y84 the next level step goes east, away from home. Then the
        // only way through the roof continues five blocks above the home.
        stairs.add(new BlockPos(23, 84, 43));
        for (int z = 42; z >= 28; z--) stairs.add(new BlockPos(23, 127 - z, z));
        carve(level, stairs);
        level.setBlock(new BlockPos(-5, 57, 44), Blocks.FURNACE.defaultBlockState(), 2);
        // The direct route towards home is soft enough to dig by hand.
        level.setBlock(GRAVEL, Blocks.GRAVEL.defaultBlockState(), 2);
    }

    static void carve(ServerLevel level, List<BlockPos> stairs) {
        for (var foot : stairs) {
            for (var cell : BlockPos.betweenClosed(foot.offset(-1, -1, -1), foot.offset(1, 3, 1)))
                if (cell.getY() < surface(cell.getX())) level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
        }
        for (var foot : stairs) {
            var tread = foot.getY() <= 58 ? Blocks.DIRT : Blocks.STONE;
            level.setBlock(foot.below(), tread.defaultBlockState(), 2);
            for (int i = 0; i < 3; i++) level.setBlock(foot.above(i), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static void equip(ServerPlayer p, Vec3 feet) {
        p.snapTo(feet);
        p.connection.resetPosition();
        var inv = p.getInventory();
        if (!inv.isEmpty()) throw new AssertionError("Expected a fresh worker");
        for (int n = 5; n < 36; n++) inv.setItem(n, new ItemStack(Items.COBBLESTONE, 64));
        inv.setItem(0, new ItemStack(Items.STONE_PICKAXE));
        inv.setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
        inv.setItem(2, new ItemStack(Items.DIAMOND, 2));
        inv.setItem(3, new ItemStack(Items.COBBLESTONE, 24));
        inv.setItem(4, new ItemStack(Items.DIRT, 11));
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (Boolean.getBoolean("olympus.test.orionRoute")) return miner.tick(server, command);
        if (Boolean.getBoolean("olympus.test.stairQueue")) return queue.tick(server, command);
        if (Boolean.getBoolean("olympus.test.deepReturn")) return deep.tick(server, command);
        if (Boolean.getBoolean("olympus.test.forestReturn")) return forest.tick(server, command);
        if (!invited) {
            invited = true;
            command.accept("spawn Hades");
            command.accept("spawn Hephaestus");
            command.accept("spawn Poseidon");
        }
        var a = server.getPlayerList().getPlayerByName("AI.Hades");
        var b = server.getPlayerList().getPlayerByName("AI.Hephaestus");
        var scout = server.getPlayerList().getPlayerByName("AI.Atlas");
        var escort = server.getPlayerList().getPlayerByName("AI.Poseidon");
        if (a == null || b == null || scout == null || escort == null) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            mine(server.overworld());
            equip(a, new Vec3(10.5, 80, 16.4));
            equip(b, new Vec3(-4.5, 57, 46.5));
            scout.snapTo(new Vec3(-4.5, 57, 45.4));
            scout.connection.resetPosition();
            // A lightly equipped miner with room in his pack blocks the narrow
            // stairs. He has gear for another trip but two workers behind him.
            escort.snapTo(new Vec3(-2.5, 59, 45.5));
            escort.connection.resetPosition();
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(21);
            escort.getInventory().setItem(0, pick);
            escort.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 5));
        }
        if (ticks == 20) {
            command.accept("mode Atlas civilization");
            command.accept("mode Hades civilization");
            command.accept("mode Hephaestus civilization");
        }
        if (ticks == 75) {
            if (scout.getBlockY() >= escort.getBlockY() || escort.distanceToSqr(scout) > 9
                    || !escort.hasLineOfSight(scout) || !(escort instanceof EntityPlayerMPFake miner)
                    || !LoadedReturn.hasClimberBelow(miner)) throw new AssertionError("Missing visible queue on the lower stairs");
            command.accept("mode Poseidon civilization");
        }
        if (ticks > 1800) throw new AssertionError("Haul timed out at " + a.blockPosition() + " / " + b.blockPosition()
                + " / " + scout.blockPosition() + " / " + escort.blockPosition());
        if (ticks % 120 == 0) command.accept("inspect Hephaestus");
        if (!server.overworld().getBlockState(GRAVEL).is(Blocks.GRAVEL))
            throw new AssertionError("Dug through the gravel instead of clearing the stairs");
        if (b.onGround()) {
            if (highest < 99 && b.getBlockY() < highest - 1)
                throw new AssertionError("Returned down mine from Y" + highest + " to " + b.blockPosition());
            highest = Math.max(highest, b.getBlockY());
            turned |= b.blockPosition().equals(new BlockPos(23, 84, 43));
        }
        for (var p : List.of(a, b)) {
            var inv = p.getInventory();
            if (!p.isAlive() || p.getHealth() != 20 || !inv.getItem(0).is(Items.STONE_PICKAXE)
                    || inv.getItem(0).getDamageValue() != 0 || inv.countItem(Items.DIAMOND) != 2
                    || inv.countItem(Items.COBBLESTONE) != 31 * 64 + 24 || inv.countItem(Items.DIRT) != 11)
                throw new AssertionError("Damage, loss or unexpected excavation");
        }
        if (!scoutHome) {
            if (!scout.getInventory().isEmpty() || scout.getHealth() != 20) throw new AssertionError("Lost the empty-handed scout");
            if (scout.blockPosition().distSqr(HOME) <= 81) {
                scoutHome = true;
                command.accept("mode Atlas manual");
            }
        }
        if (!escortHome) {
            var inv = escort.getInventory();
            if (!escort.isAlive() || escort.getHealth() != 20 || !inv.getItem(0).is(Items.STONE_PICKAXE)
                    || inv.getItem(0).getDamageValue() != 21 || inv.countItem(Items.COBBLESTONE) != 5
                    || inv.getFreeSlot() < 0) throw new AssertionError("Miner with spare room lost goods or dug a new route");
            cleared |= escort.onGround() && escort.getBlockY() == 99;
            if (escort.blockPosition().distSqr(HOME) <= 81) {
                if (!cleared) throw new AssertionError("Did not clear the occupied staircase");
                escortHome = true;
                command.accept("mode Poseidon manual");
            }
        }
        if (!scoutHome || !escortHome || a.blockPosition().distSqr(HOME) > 81 || b.blockPosition().distSqr(HOME) > 81)
            return false;
        if (!turned || highest < 99) throw new AssertionError("Missed the high exit");
        Olympus.LOG.info("LOADED_RETURN ticks={} Hades={} Hephaestus={} peak={} cuts=0 diamonds=4 unarmedScout=true spareRoom=true",
                ticks, a.blockPosition(), b.blockPosition(), highest);
        return true;
    }
}
