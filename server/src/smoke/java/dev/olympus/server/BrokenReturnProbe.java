package dev.olympus.server;

import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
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

/** A saved route ending two above the miner, with a lower stair the ordinary
 * search can climb but which cannot put the miner back on the saved route. */
final class BrokenReturnProbe {
    private final boolean dripstone = Boolean.getBoolean("olympus.test.dripstoneReturn");
    private final boolean capped = dripstone || Boolean.getBoolean("olympus.test.cappedReturn");
    private final BlockPos start = new BlockPos(31,55,52);
    private final List<BlockPos> steps = new ArrayList<>();
    private int ticks;
    private boolean invited;

    void prepare(MinecraftServer server) {
        for (int i = 8; i >= 1; i--) steps.add(start.offset(0,capped ? i : i+1,-i));
        if (capped) steps.add(start);
        var path = steps.stream().map(p -> new FieldNotes.Point(p.getX(),p.getY(),p.getZ())).toList();
        var notes = new FieldNotes(1, path, List.of(), 0, true, 0, null, 0, List.of());
        try {
            Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-field-notes.json"),
                    new Gson().toJson(Map.of(new Agent("Hades","Hades").id(), notes)), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) { throw new AssertionError(e); }
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Hades");
        }
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(200);
            if (capped) {
                // Enclose the stair in a hillside. A one-block skin lets a lateral
                // cut reach open sky below the height being measured.
                for (var cell : BlockPos.betweenClosed(start.offset(-12,-1,-12), start.offset(12,7,12)))
                    server.overworld().setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            } else {
                steps.add(start);
                steps.add(start.south().below());
            }
            LoadedReturnProbe.carve(server.overworld(), steps);
            if (dripstone) {
                server.overworld().setBlock(start.above(4), Blocks.STONE.defaultBlockState(), 2);
                server.overworld().setBlock(start.above(3), Blocks.POINTED_DRIPSTONE.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.PointedDripstoneBlock.TIP_DIRECTION, net.minecraft.core.Direction.DOWN), 2);
            } else if (capped) server.overworld().setBlock(start.above(2), Blocks.COBBLESTONE.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(start),180,0);
            p.connection.resetPosition();
            p.getInventory().add(new ItemStack(Items.DIAMOND));
            p.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().add(new ItemStack(Items.COBBLESTONE,32));
        }
        if (ticks == 20) command.accept("mode Hades civilization");
        if (dripstone && !server.overworld().getBlockState(start.above(3)).is(Blocks.POINTED_DRIPSTONE))
            throw new AssertionError("Dislodged a stalactite");
        if (!dripstone && capped && !server.overworld().getBlockState(start.above(2)).is(Blocks.COBBLESTONE))
            throw new AssertionError("Broke an unowned ceiling");
        if (ticks > 650 || !p.isAlive()) throw new AssertionError("Miner stalled at " + p.blockPosition());
        if (!p.onGround() || p.getBlockY() < start.getY()+8) return false;
        if (p.getInventory().countItem(Items.DIAMOND) != 1) throw new AssertionError("Lost the diamond");
        Olympus.LOG.info("BROKEN_RETURN ticks={} at={} diamond=1", ticks,p.blockPosition().toShortString());
        return true;
    }
}
