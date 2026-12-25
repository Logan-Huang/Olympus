package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** One resident on an island of its own in the End, far from the dragon's, with an open fountain, goes home by itself, as an idle resident does. */
public final class EndStoneProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(3000, 70, 0), FOUNTAIN = START.east(16);
    private final Agent agent;
    private Tasks tasks;
    private int age = -100;
    private String end;

    public EndStoneProbe() { this(0); }

    EndStoneProbe(int first) { agent = new Agent(Roster.SLOTS.get(first), Roster.SLOTS.get(first)); }

    @Override public int limit() { return 8000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        age++;
        if (age == -99) command.accept("spawn " + agent.alias());
        if (age == -51 && !SiteStage.here(server, List.of(agent))) age--;
        if (age == -50) command.accept("mode " + agent.alias() + " manual");
        var p = SiteStage.player(server, agent);
        if (age == -30) {
            tasks = StockProbe.tasks();
            var level = server.getLevel(Level.END);
            island(level);
            SiteStage.kit(p, Map.of("iron_pickaxe", 1, "bread", 8, "cobblestone", 32));
            SiteStage.check(p.teleportTo(level, START.getX() + 0.5, START.getY(), START.getZ() + 0.5, Set.of(), 0, 0, true), "entry failed");
            p.connection.resetPosition();
        }
        if (age < 40) return false;
        if (age == 40) tasks.start(agent, p, UUID.randomUUID(), EndStone.home(p), result -> end = age + ":" + result.status() + ":" + result.detail());
        if (age % 400 == 0) Olympus.LOG.info("LAB_END age={} at={} stone={} doing=\"{}\"", age, p.blockPosition().toShortString(),
                p.getInventory().countItem(Items.END_STONE), tasks.state(agent));
        if (end == null && age < 7500) return false;
        Olympus.LOG.info("LAB_RESULT scene=end end={} home={} endStone={} health={}", end, p.level() == server.overworld(), p.getInventory().countItem(Items.END_STONE), p.getHealth());
        SiteStage.check(p.level() == server.overworld(), "Not home from the End");
        return true;
    }

    private static void island(ServerLevel level) {
        // Open sky over it, whatever the End has grown here.
        for (int x = -12; x <= 24; x++) for (int z = -14; z <= 14; z++) for (int y = -8; y < 12; y++)
            level.setBlock(START.offset(x, y, z), (y < 0 ? Blocks.END_STONE : Blocks.AIR).defaultBlockState(), 2);
        // The basin as the dragon leaves it: a ring of portal around a pillar, and a rim.
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            int r = x * x + z * z;
            if (r > 12) continue;
            level.setBlock(FOUNTAIN.offset(x, -1, z), Blocks.BEDROCK.defaultBlockState(), 2);
            if (r == 0) for (int y = 0; y < 4; y++) level.setBlock(FOUNTAIN.above(y), Blocks.BEDROCK.defaultBlockState(), 2);
            else level.setBlock(FOUNTAIN.offset(x, 0, z), (r <= 6 ? Blocks.END_PORTAL : Blocks.BEDROCK).defaultBlockState(), 2);
        }
    }
}
