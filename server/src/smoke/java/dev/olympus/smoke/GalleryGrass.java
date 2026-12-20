package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Reproduce an east-facing paid rear post with short grass at the next inset. Disposable world only. */
final class GalleryGrass {
    private static final BlockPos POST = new BlockPos(-17, -60, 45);
    private static final BlockPos REAR = POST.west(4);

    static boolean tick(MinecraftServer server, Consumer<String> command, int ticks, boolean restore, List<String> crew)
            throws IOException {
        var level = server.overworld();
        var players = server.getPlayerList();
        var east = players.getPlayerByName("AI.Athena").getInventory();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(100);
            if (restore) {
                check(Files.isRegularFile(Path.of("gallery-saved")) && level.getBlockState(POST).is(Blocks.SHORT_GRASS)
                        && level.getBlockState(REAR.above(2)).is(Blocks.BIRCH_LOG), "Expected paid rear and grass");
                for (var member : crew) {
                    command.accept("priority " + member + " wood");
                    command.accept("mode " + member + " civilization");
                }
            } else {
                level.setBlockAndUpdate(POST, Blocks.SHORT_GRASS.defaultBlockState());
                var leader = players.getPlayerByName("AI.Atlas").getInventory();
                leader.add(new ItemStack(Items.BIRCH_LOG, 5));
                leader.add(new ItemStack(Items.TORCH, 3));
                for (var worker : List.of("Hermes", "Athena")) {
                    var bag = players.getPlayerByName("AI." + worker).getInventory();
                    bag.add(new ItemStack(Items.BIRCH_LOG, worker.equals("Hermes") ? 8 : 3));
                    bag.add(new ItemStack(Items.BIRCH_PLANKS, worker.equals("Hermes") ? 9 : 5));
                    bag.add(new ItemStack(Items.BIRCH_FENCE, 2));
                    bag.add(new ItemStack(Items.WOODEN_AXE));
                }
                command.accept("house rustic 11 7 local 1");
                command.accept("build Atlas Hermes Athena");
            }
            return false;
        }
        check(ticks < 4000, "No progress on east-facing inset");
        if (ticks % 100 != 0) return false;
        command.accept("project");
        var path = Path.of("olympus-live.json");
        if (!Files.exists(path)) return false;
        var frame = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        if (!frame.has("project")) return false;
        var project = frame.getAsJsonObject("project");
        var done = project.get("completed").getAsInt();
        var status = project.get("status").getAsString();
        if (restore && ticks < 400 && status.equals("halted in a previous session")) return false;
        check(!status.startsWith("halted"), status);
        if (!restore) {
            if (done < 33) return false;
            check(done == 33 && level.getBlockState(REAR.above(2)).is(Blocks.BIRCH_LOG)
                    && level.getBlockState(POST).is(Blocks.SHORT_GRASS), "Expected 33 paid cells");
            // Complete the disposable starting kit before saving. No setup on the recovery launch.
            east.add(new ItemStack(Items.BIRCH_LOG, 8));
            east.add(new ItemStack(Items.BIRCH_PLANKS, 8));
            LoggerFactory.getLogger("olympus-test").info("GRASS_SAVE paid=33 east=true");
            return true;
        }
        if (done < 42) return false;
        check(level.getBlockState(POST).is(Blocks.BIRCH_LOG) && level.getBlockState(POST.above()).is(Blocks.BIRCH_LOG),
                "Missing paid inset posts");
        // Covering a grass block with an opaque post naturally changes it into dirt.
        var ground = level.getBlockState(POST.below());
        check(ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT), "Disturbed support " + ground);
        LoggerFactory.getLogger("olympus-test").info("GRASS_RETURN east=true paid={} target={}", done, POST);
        return true;
    }
}
