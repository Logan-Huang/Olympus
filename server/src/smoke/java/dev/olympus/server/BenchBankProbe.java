package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Somebody with the stones for three furnaces and one log stands below a bank four blocks high. A crafting table of the crew stands on top of it, nine
 * blocks away, and the only way up is a stair on the other side. In the first round another table stands on the level, twelve blocks away, and in
 * the second one there is only the log. At a lodge of the 25th somebody with forty-two stones took 890 ticks to such a table.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class BenchBankProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final BlockPos START = new BlockPos(40, -51, 40), ABOVE = START.offset(9, 4, 0), LEVEL = START.offset(-2, 0, 12);
    private static final int FURNACES = 3, SOON = 240, BUDGET = 2400, HIGH = 4, WIDE = 12;

    private final Agent agent = new Agent("Hephaestus", "Hephaestus");
    private List<SchematicMaterials.Recipe> recipes;
    private Skill skill;
    private Tasks.Completion end;
    private int ticks, age, round, late;

    @Override public int limit() { return 2 * (BUDGET + 100) + 200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks == 0 && recipes == null) {
            recipes = SchematicRecipes.capture(server);
            command.accept("spawn " + agent.alias());
        }
        if (!(server.getPlayerList().getPlayer(agent.id()) instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 40) command.accept("mode " + agent.alias() + " manual");
        if (ticks == 60) bank(server.overworld());
        if (ticks < 80) return false;
        if (age++ == 0) stage(server.overworld(), p);
        if (age < 20) return false;
        boolean made = SchematicSupply.held(p).getOrDefault("furnace", 0) >= FURNACES;
        if (!made && age < BUDGET) {
            work(p);
            return false;
        }
        LOG.info("LAB_RESULT bench-bank round={} ticks={} at={}", round == 0 ? "level" : "log", made ? age - 20 : "never", p.blockPosition().subtract(START).toShortString());
        if (!made || age - 20 > SOON) late++;
        StockProbe.tasks().cancel(agent, p);
        skill = null;
        end = null;
        age = 0;
        if (++round < 2) return false;
        if (!REPORT && late > 0) throw new AssertionError("Bench bank: " + late + " of 2 came too late to a table");
        return true;
    }

    private void work(EntityPlayerMPFake p) {
        if (skill != null && end == null) return;
        if (end != null && !end.status().equals("succeeded")) LOG.info("LAB_FAILED bench-bank age={} status={} reason=\"{}\"", age, end.status(), skill.detail());
        end = null;
        skill = p.onGround() ? SchematicSupply.next(StockProbe.tasks(), agent, p, "furnace", FURNACES, 0, recipes, null, null) : null;
        if (skill != null) StockProbe.tasks().start(agent, p, UUID.randomUUID(), skill, done -> end = done);
    }

    /** Four blocks high and as long as it is wide, with a stair in the middle of the far side. */
    private void bank(ServerLevel level) {
        for (int x = 0; x < WIDE; x++) for (int z = -WIDE; z <= WIDE; z++) for (int y = 0; y < HIGH; y++) level.setBlockAndUpdate(START.offset(8 + x, y, z), Blocks.STONE.defaultBlockState());
        for (int step = 0; step < HIGH; step++) for (int z = -1; z <= 1; z++) for (int y = 0; y < HIGH - 1 - step; y++)
            level.setBlockAndUpdate(START.offset(8 + WIDE + step, y, z), Blocks.STONE.defaultBlockState());
    }

    private void stage(ServerLevel level, EntityPlayerMPFake p) {
        for (var table : List.of(ABOVE, LEVEL)) {
            boolean stands = table == ABOVE || round == 0;
            var station = new SharedStations.Station(level.dimension().identifier().toString(), false, table.getX(), table.getY(), table.getZ());
            Workshop.STATIONS.forget(station);
            level.setBlockAndUpdate(table, (stands ? Blocks.CRAFTING_TABLE : Blocks.AIR).defaultBlockState());
            if (stands) Workshop.STATIONS.learn(station);
        }
        p.getInventory().clearContent();
        p.level().getChunk(START.getX() >> 4, START.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(START));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
        Map.of("cobblestone", 8 * FURNACES, "oak_log", 1).forEach((item, count) -> {
            if (!p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item)), count))) throw new AssertionError("Bench bank: cannot carry " + item);
        });
    }
}
