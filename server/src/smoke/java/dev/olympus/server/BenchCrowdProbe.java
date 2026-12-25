package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One crafting table of the crew, one resident on the way to it from twenty-two blocks off, and two beside it. All three have the stones
 * for three furnaces. In the game any number of players can use one table at the same time. At a lodge of the 25th somebody was on the way
 * for 800 ticks and kept the table all that time, and the first stones of the crew went back to the pit because of that.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class BenchCrowdProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final BlockPos TABLE = new BlockPos(40, -51, 40);
    private static final int FURNACES = 3, SOON = 60, BUDGET = 1200;

    private static final class Seat {
        final Agent agent;
        final BlockPos start;
        Skill skill;
        Tasks.Completion end;
        int done = -1, failed;

        Seat(String name, BlockPos start) {
            agent = new Agent(name, name);
            this.start = start;
        }
    }

    private final Seat walker = new Seat("Iris", TABLE.offset(-22, 0, 0));
    private final List<Seat> seats = List.of(walker, new Seat("Atlas", TABLE.offset(1, 0, 1)), new Seat("Hermes", TABLE.offset(0, 0, -1)));
    private List<SchematicMaterials.Recipe> recipes;
    private int ticks, age;

    @Override public int limit() { return BUDGET + 400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks == 0 && recipes == null) {
            recipes = SchematicRecipes.capture(server);
            seats.forEach(seat -> command.accept("spawn " + seat.agent.alias()));
        }
        if (seats.stream().anyMatch(seat -> player(server, seat) == null)) return false;
        if (++ticks == 40) seats.forEach(seat -> command.accept("mode " + seat.agent.alias() + " manual"));
        if (ticks == 60) stage(server);
        // The walker has set out before the two beside the table begin.
        if (ticks < 80) return false;
        age++;
        for (var seat : seats) if (seat == walker || age > 10) work(server, seat);
        if (seats.stream().anyMatch(seat -> seat.done < 0) && age < BUDGET) return false;
        for (var seat : seats) {
            LOG.info("LAB_RESULT bench-crowd agent={} away={} ticks={} failed={}", seat.agent.alias(), seat == walker ? 22 : 1, seat.done, seat.failed);
            StockProbe.tasks().cancel(seat.agent, player(server, seat));
        }
        if (!REPORT && seats.stream().anyMatch(seat -> seat.done < 0 || seat != walker && seat.done > SOON))
            throw new AssertionError("Bench crowd: somebody beside the table had to wait for one on the way to it");
        return true;
    }

    private void work(MinecraftServer server, Seat seat) {
        if (seat.done >= 0) return;
        var p = player(server, seat);
        if (seat.skill != null && seat.end == null) return;
        if (seat.end != null && !seat.end.status().equals("succeeded")) {
            seat.failed++;
            LOG.info("LAB_FAILED bench-crowd agent={} age={} status={} reason=\"{}\"", seat.agent.alias(), age, seat.end.status(), seat.skill.detail());
        }
        seat.end = null;
        seat.skill = null;
        if (SchematicSupply.held(p).getOrDefault("furnace", 0) >= FURNACES) seat.done = age;
        if (seat.done >= 0 || !p.onGround()) return;
        seat.skill = SchematicSupply.next(StockProbe.tasks(), seat.agent, p, "furnace", FURNACES, 0, recipes, null, null);
        if (seat.skill != null) StockProbe.tasks().start(seat.agent, p, UUID.randomUUID(), seat.skill, done -> seat.end = done);
    }

    private void stage(MinecraftServer server) {
        var level = server.overworld();
        level.setBlockAndUpdate(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState());
        Workshop.STATIONS.learn(new SharedStations.Station(level.dimension().identifier().toString(), false, TABLE.getX(), TABLE.getY(), TABLE.getZ()));
        for (var seat : seats) {
            var p = player(server, seat);
            p.getInventory().clearContent();
            p.level().getChunk(seat.start.getX() >> 4, seat.start.getZ() >> 4);
            p.snapTo(Vec3.atBottomCenterOf(seat.start));
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.resetPosition();
            if (!p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace("cobblestone")), 8 * FURNACES)))
                throw new AssertionError("Bench crowd: cannot carry the stones");
        }
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Seat seat) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(seat.agent.id()); }
}
