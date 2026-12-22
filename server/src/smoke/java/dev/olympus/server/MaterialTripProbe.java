package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Disposable flat world only. The supplier receives a bill, a pick and no outcrop coordinates. */
public final class MaterialTripProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private final int distance = Math.clamp(Integer.getInteger("olympus.test.materialRoute", 128), 110, 4000);
    private int ticks, farthest;
    private BlockPos home;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private boolean firing;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(180);
            home = p.blockPosition().immutable();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.BREAD, 24));
            var order = SchematicSupply.next(tasks, miner, p, "red_glazed_terracotta", 4, 0, List.of(),
                    home.offset(-2, 0, -2), home.offset(2, 3, 2));
            if (!(order instanceof MaterialTrip field)) throw new AssertionError("expected a terracotta run, got " + order);
            trip = field;
            var wall = home.relative(trip.heading(), distance);
            for (int side = -3; side <= 3; side++) {
                var at = wall.relative(trip.heading().getClockWise(), side);
                level.getChunkAt(at);
                level.setBlockAndUpdate(at, BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("red_terracotta")).defaultBlockState());
            }
            tasks.start(miner, p, UUID.randomUUID(), trip, result -> end = result);
        }
        farthest = Math.max(farthest, (int) Math.sqrt(p.blockPosition().distSqr(home)));
        if (ticks % 500 == 0) Olympus.LOG.info("OUTCROP {} at={} stock={} ticks={}", trip.detail(), p.blockPosition(),
                Procure.stock(p, "red_terracotta"), ticks);
        if (end == null && ticks < 2600 + 30 * distance) return false;
        if (firing) {
            if (end == null || !end.status().equals("succeeded") || Procure.stock(p, "red_glazed_terracotta") != 4
                    || Procure.stock(p, "red_terracotta") != 0) throw new AssertionError("Kiln " + end);
            Olympus.LOG.info("OUTCROP glazed the four collected blocks, ticks={}", ticks);
            return true;
        }
        if (end == null || !end.status().equals("succeeded") || farthest < distance - 5
                || Procure.stock(p, "red_terracotta") < 4 || p.blockPosition().distSqr(home) > 9)
            throw new AssertionError("Material run " + end + " at " + p.blockPosition() + " home " + home
                    + " farthest " + farthest + " " + trip.detail() + " stock=" + Procure.stock(p, "red_terracotta"));
        Olympus.LOG.info("OUTCROP brought 4 red terracotta home from {} blocks in {} ticks", farthest, ticks);
        firing = true;
        end = null;
        level.setBlockAndUpdate(p.blockPosition().east(2), net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
        p.getInventory().setItem(8, new ItemStack(Items.COAL));
        var kiln = SchematicSupply.next(tasks, miner, p, "red_glazed_terracotta", 4, 1, List.of(), null, null);
        if (kiln == null || kiln instanceof MaterialTrip) throw new AssertionError("Expected kiln, got " + kiln);
        tasks.start(miner, p, UUID.randomUUID(), kiln, result -> end = result);
        return false;
    }
}
