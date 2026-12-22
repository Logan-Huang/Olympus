package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable setup. A scout sees two caves and a kiln. Only one cave remains open when the miner arrives. */
final class LandmarkProbe {
    private int ticks;
    private int stage;
    private BlockPos entrance;
    private BlockPos stale;
    private boolean checked;
    private boolean entered;

    private static void cave(ServerLevel level, BlockPos start, Direction direction) {
        for (int i = 1; i <= 9; i++) {
            var floor = start.relative(direction, i);
            level.setBlockAndUpdate(floor.below(), Blocks.STONE.defaultBlockState());
            for (int y = 0; y <= 3; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (z == 0 && y < 3 && i < 9) continue;
                    var pos = floor.above(y).relative(direction.getClockWise(), z);
                    level.setBlockAndUpdate(pos, Blocks.ANDESITE.defaultBlockState());
                }
            }
        }
    }

    private static String archive(MinecraftServer server) {
        var path = server.getWorldPath(LevelResource.ROOT).resolve("olympus-landmarks.json");
        try { return Files.exists(path) ? Files.readString(path) : ""; }
        catch (IOException e) { throw new AssertionError(e); }
    }

    boolean tick(MinecraftServer server, Consumer<String> command, int phase) {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (atlas == null || ticks == 0 && !atlas.onGround()) return false;
        var level = atlas.level();
        if (++ticks == 1) {
            check(phase == 73 && atlas.getInventory().isEmpty(), "Invalid landmarks fixture");
            server.tickRateManager().setTickRate(75);
            entrance = new BlockPos(72, 64, atlas.getBlockZ());
            stale = entrance.west(11);
            dev.olympus.server.SurfaceChoiceProbe.prepare(atlas, entrance.west(24).south(40));
            for (int x = -23; x <= 12; x++) for (int z = -11; z <= 5; z++)
                level.setBlockAndUpdate(entrance.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState());
            cave(level, entrance, Direction.EAST);
            cave(level, stale, Direction.NORTH);
            level.setBlockAndUpdate(entrance.east(5).south(), Blocks.DIAMOND_ORE.defaultBlockState());
            level.setBlockAndUpdate(entrance.east(5).south(2), Blocks.ANDESITE.defaultBlockState());
            level.setBlockAndUpdate(entrance.east(5).south(2).above(), Blocks.ANDESITE.defaultBlockState());
            level.setBlockAndUpdate(entrance.north(4), Blocks.FURNACE.defaultBlockState());
            atlas.snapTo(Vec3.atBottomCenterOf(stale));
            atlas.connection.resetPosition();
        }
        check(ticks < 2000, "Landmark trip timeout, stage " + stage);
        if (stage <= 1) {
            if (ticks % 20 != 0) return false;
            String data = archive(server);
            check(!data.contains("DIAMOND"), "Saw ore through stone");
            if (!data.contains("CAVE")) return false;
            if (stage == 0) {
                level.setBlockAndUpdate(stale.north(), Blocks.BEDROCK.defaultBlockState());
                level.setBlockAndUpdate(stale.north().above(), Blocks.BEDROCK.defaultBlockState());
                atlas.snapTo(Vec3.atBottomCenterOf(entrance));
                atlas.connection.resetPosition();
                stage++;
            } else if (data.indexOf("CAVE") != data.lastIndexOf("CAVE") && data.contains("FURNACE")) {
                check(data.contains(atlas.getUUID().toString()), "Missing scout identity");
                atlas.snapTo(Vec3.atBottomCenterOf(entrance.south(4)));
                atlas.connection.resetPosition();
                command.accept("spawn Hades");
                stage++;
            }
            return false;
        }
        var miner = server.getPlayerList().getPlayerByName("AI.Hades");
        if (miner == null || !miner.onGround()) return false;
        var inv = miner.getInventory();
        if (stage == 2) {
            check(inv.isEmpty(), "Unexpected miner kit");
            miner.snapTo(Vec3.atBottomCenterOf(entrance.west(20)));
            miner.connection.resetPosition();
            inv.setItem(0, new ItemStack(Items.IRON_PICKAXE));
            inv.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(2, new ItemStack(Items.OAK_PLANKS, 12));
            inv.setItem(3, new ItemStack(Items.STICK, 4));
            dev.olympus.server.SurfaceChoiceProbe.choose(miner);
            command.accept("mode Hades civilization");
            stage++;
        }
        if (ticks % 160 == 0) command.accept("inspect Hades");
        checked |= miner.blockPosition().equals(stale);
        entered |= checked && miner.blockPosition().equals(entrance.east());
        if (!entered || !miner.blockPosition().equals(entrance) || inv.countItem(Items.DIAMOND) != 1) return false;
        check(level.getBlockState(entrance.east(5).south()).isAir()
                && inv.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.IRON_PICKAXE)
                && s.getDamageValue() >= 1), "Missing paid ore cut");
        for (int x = 0; x <= 20; x++)
            check(level.getBlockState(entrance.west(x).below()).is(Blocks.GRASS_BLOCK), "Started a surface shaft");
        String data = archive(server);
        check(data.contains("CAVE") && data.indexOf("CAVE") == data.lastIndexOf("CAVE"), "Kept stale entrance");
        LoggerFactory.getLogger("olympus-test").info(
                "LANDMARKS scout=Atlas miner=Hades stale=1 kiln=1 entered=true diamond=1 returned=true sharedStair=true ticks={}", ticks);
        return true;
    }
}
