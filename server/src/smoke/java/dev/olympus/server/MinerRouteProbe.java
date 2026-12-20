package dev.olympus.server;

import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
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
import java.util.Map;
import java.util.function.Consumer;

/** A loaded miner leaves a flat tunnel with a dead end nearer home.
 * A second miner has an exposed seam beside the next planned cut. */
final class MinerRouteProbe {
    private static final BlockPos FACE = new BlockPos(-18, -53, 10);
    private static final BlockPos LIP = new BlockPos(25, 91, 74);
    private static final BlockPos HOME = new BlockPos(-10, 94, 20);
    private int ticks, sprint;
    private boolean invited, collected, sawTurn, repaired, reachedMouth;

    void prepare(MinecraftServer server) {
        var path = new ArrayList<FieldNotes.Point>();
        for (int i = 60; i >= 42; i--) path.add(new FieldNotes.Point(25, 91, i));
        var notes = new FieldNotes(1, path, List.of(), 0, true, 0, null, 0, List.of());
        try {
            Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-field-notes.json"),
                    new Gson().toJson(Map.of(new Agent("Orion", "Orion").id(), notes)), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void stage(MinecraftServer server, ServerPlayer orion, ServerPlayer miner) {
        server.tickRateManager().setTickRate(85);
        var level = server.overworld();
        for (int x = -14; x <= 37; x++) for (int z = 12; z <= 90; z++)
            level.setBlock(new BlockPos(x, LoadedReturnProbe.surface(x) - 1, z), Blocks.STONE.defaultBlockState(), 2);
        var tunnel = new ArrayList<BlockPos>();
        for (int z = 42; z <= 74; z++) tunnel.add(new BlockPos(25, 91, z));
        for (int z = 62; z <= 70; z++) tunnel.add(new BlockPos(23, 91, z));
        tunnel.add(new BlockPos(24, 91, 66));
        for (int y = 93; y <= 99; y++) tunnel.add(new BlockPos(25, y, y - 18));
        LoadedReturnProbe.carve(level, tunnel);
        level.setBlock(LIP.above(3), Blocks.AIR.defaultBlockState(), 2);
        orion.snapTo(new Vec3(25.5, 91, 42.5), 180, 0);
        orion.connection.resetPosition();
        var bag = orion.getInventory();
        if (!bag.isEmpty() || !miner.getInventory().isEmpty()) throw new AssertionError("Expected fresh workers");
        for (int n = 5; n < 36; n++) bag.setItem(n, new ItemStack(Items.COBBLESTONE, 64));
        bag.setItem(0, new ItemStack(Items.IRON_PICKAXE));
        bag.setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
        bag.setItem(2, new ItemStack(Items.DIAMOND, 1));
        bag.setItem(3, new ItemStack(Items.COBBLESTONE, 24));
        bag.setItem(4, new ItemStack(Items.DIRT, 10));
        for (var cell : BlockPos.betweenClosed(FACE.offset(-2, -1, -3), FACE.offset(3, 2, 2)))
            level.setBlock(cell, Blocks.DEEPSLATE.defaultBlockState(), 2);
        for (int i = 0; i < 2; i++) level.setBlock(FACE.above(i), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(FACE.north(), Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState(), 2);
        level.setBlock(FACE.north().above(), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(FACE.north(2), Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState(), 2);
        level.setBlock(FACE.north(2).above(), Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState(), 2);
        miner.snapTo(Vec3.atBottomCenterOf(FACE), -90, 0);
        miner.connection.resetPosition();
        miner.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
        miner.getInventory().setItem(1, new ItemStack(Items.STONE_PICKAXE));
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Orion");
            command.accept("spawn Hades");
        }
        var orion = server.getPlayerList().getPlayerByName("AI.Orion");
        var miner = server.getPlayerList().getPlayerByName("AI.Hades");
        if (orion == null || miner == null) return false;
        if (++ticks == 1) stage(server, orion, miner);
        if (ticks == 20) {
            command.accept("mode Orion civilization");
            command.accept("mode Hades civilization");
        }
        if (ticks < 20) return false;
        if (ticks % 200 == 0) {
            command.accept("inspect Orion");
            command.accept("inspect Hades");
        }
        if (ticks > 1800) throw new AssertionError("Return stalled " + orion.blockPosition()
                + " sprint=" + sprint + " seam=" + collected + " repair=" + repaired);
        var level = server.overworld();
        if (!collected) {
            if (!level.getBlockState(FACE.east()).is(Blocks.DEEPSLATE)
                    || !level.getBlockState(FACE.east().above()).is(Blocks.DEEPSLATE))
                throw new AssertionError("Tunneled ahead past useful ore");
            if (miner.getInventory().countItem(Items.REDSTONE) >= 4
                    && miner.getInventory().countItem(Items.DIAMOND) == 2) {
                collected = true;
                command.accept("mode Hades manual");
            }
        }
        if (orion.getBlockZ() >= 60) reachedMouth = true;
        if (reachedMouth && orion.getBlockZ() < 59 && orion.getY() == 91)
            throw new AssertionError("Walked straight back into the recorded mine");
        if (orion.getZ() < 59 && orion.getBlockX() == 25 && orion.getY() == 91
                && orion.getDeltaMovement().horizontalDistance() > 0.04) {
            if (orion.getDeltaMovement().dot(orion.getViewVector(1)) <= 0)
                throw new AssertionError("Backpedaling through a tunnel");
            if (orion.isSprinting()) sprint++;
        }
        if (orion.getBlockZ() >= 74) sawTurn = true;
        if (level.getBlockState(LIP).is(Blocks.DIRT)) repaired = true;
        if (!collected || !orion.onGround() || orion.blockPosition().distSqr(HOME) > 9 * 9) return false;
        var bag = orion.getInventory();
        if (orion.getHealth() != 20 || !sawTurn || sprint < 15 || !repaired || bag.countItem(Items.DIRT) != 9
                || bag.countItem(Items.DIAMOND) != 1 || bag.countItem(Items.COBBLESTONE) != 31 * 64 + 24
                || !bag.getItem(0).is(Items.IRON_PICKAXE) || bag.getItem(0).getDamageValue() != 0)
            throw new AssertionError("Unpaid repair, lost cargo, damaged tool or sprint=" + sprint);
        Olympus.LOG.info("MINER_ROUTE ticks={} sprint={} paidSupport=1 diamonds=2 redstone={} home=true",
                ticks, sprint, miner.getInventory().countItem(Items.REDSTONE));
        return true;
    }
}
