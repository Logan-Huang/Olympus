package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity;
import net.minecraft.world.level.levelgen.feature.EndGatewayFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.function.Consumer;

/**
 * Test-only: an outer-island stand-in with a vanilla End gateway above it, whose exit is set to a second
 * island carrying a hand-built exit-portal fountain. The agent throws a real pearl into the gateway, lands
 * on the second island, walks off the fountain's rim into the portal, sits through the credits and
 * respawns in the Overworld.
 */
public final class EndGatewayProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent HADES = new Agent("Hades", "Hades");
    static final int FEET = 60;
    static final BlockPos START = new BlockPos(-343, FEET, 0);
    static final BlockPos GATEWAY = new BlockPos(-338, FEET + 4, 0);
    static final BlockPos EXIT = new BlockPos(-296, FEET, 0);
    static final BlockPos FOUNTAIN = new BlockPos(-290, FEET, 0);
    private int ticks, stage, mark;
    private Tasks tasks;
    private float before;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        check(p != null, "missing worker");
        // During the credits the old entity is removed from the End but not dead.
        check(!p.isDeadOrDying() && (p.isAlive() || p.wonGame), "agent died at " + p.position());
        check(++ticks < 9000, "End gateway trip stalled at stage " + stage + ": "
                + (tasks == null ? "" : tasks.state(HADES)) + " at " + p.position());
        var end = server.getLevel(Level.END);
        check(end != null, "no End dimension");
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            build(end);
            check(p.teleportTo(end, START.getX() + 0.5, FEET, START.getZ() + 0.5, Set.of(), -90, 0, true), "entry failed");
            p.connection.resetPosition();
            var inv = p.getInventory();
            inv.clearContent();
            inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
            inv.add(new ItemStack(Items.END_STONE, 16));
            inv.add(new ItemStack(Items.ENDER_PEARL, 3));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setHealth(p.getMaxHealth());
            tasks = StockProbe.tasks();
            return false;
        }
        switch (stage) {
            case 0 -> {
                if (p.level() != end || ticks < 40) return false;
                before = p.getHealth();
                command.accept("work Hades end_gateway");
                stage = 1;
                mark = ticks;
            }
            case 1 -> {
                if (tasks.busy(HADES) || ticks < mark + 20) return false;
                double fromExit = Math.hypot(p.getX() - EXIT.getX() - 0.5, p.getZ() - EXIT.getZ() - 0.5);
                var passage = GatewayUse.last(p.getUUID());
                LOG.info("END_GATEWAY ticks={} at={} fromExit={} pearls={} placed={} health={}->{} passage={} state={}",
                        ticks - mark, p.position(), Math.round(fromExit * 100) / 100.0, p.getInventory().countItem(Items.ENDER_PEARL),
                        16 - p.getInventory().countItem(Items.END_STONE), before, p.getHealth(), passage, tasks.state(HADES));
                check(p.level() == end && fromExit < 3, "did not come through the gateway: " + p.position());
                check(passage != null && passage.entered().equals(GATEWAY), "gateway passage not remembered");
                command.accept("work Hades end_exit");
                stage = 2;
                mark = ticks;
            }
            case 2 -> {
                if (tasks.busy(HADES) || ticks < mark + 20) return false;
                LOG.info("END_EXIT ticks={} dimension={} at={} credits={} health={} state={}", ticks - mark,
                        p.level().dimension().identifier(), p.position(), p.seenCredits, p.getHealth(), tasks.state(HADES));
                check(p.level().dimension() == Level.OVERWORLD, "not back in the Overworld");
                check(p.seenCredits && !p.wonGame, "credits not completed");
                check(p.getInventory().countItem(Items.DIAMOND_PICKAXE) == 1, "inventory lost on the way home");
                stage = 3;
                mark = ticks;
            }
            default -> {
                return ticks > mark + 5;
            }
        }
        return false;
    }

    private static void build(ServerLevel end) {
        for (int cx = -24; cx <= -17; cx++) for (int cz = -2; cz <= 1; cz++) end.getChunk(cx, cz);
        var stone = Blocks.END_STONE.defaultBlockState();
        for (int x = -350; x <= -334; x++) for (int z = -6; z <= 6; z++) for (int y = FEET - 4; y < FEET; y++)
            end.setBlock(new BlockPos(x, y, z), stone, 2);
        for (int x = -300; x <= -280; x++) for (int z = -10; z <= 10; z++) for (int y = FEET - 4; y < FEET; y++)
            end.setBlock(new BlockPos(x, y, z), stone, 2);
        // Exit fountain: bedrock basin, a ring of portal blocks around a bedrock pillar, a bedrock rim.
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int r = dx * dx + dz * dz;
            if (r > 12) continue;
            var floor = FOUNTAIN.offset(dx, -1, dz);
            end.setBlock(floor, Blocks.BEDROCK.defaultBlockState(), 2);
            var top = FOUNTAIN.offset(dx, 0, dz);
            if (r == 0) for (int y = 0; y < 4; y++) end.setBlock(top.above(y), Blocks.BEDROCK.defaultBlockState(), 2);
            else end.setBlock(top, (r <= 6 ? Blocks.END_PORTAL : Blocks.BEDROCK).defaultBlockState(), 2);
        }
        EndGatewayFeature.knownExit(EXIT, true).place(end, end.getChunkSource().getGenerator(), end.getRandom(), GATEWAY);
        check(end.getBlockState(GATEWAY).is(Blocks.END_GATEWAY) && end.getBlockEntity(GATEWAY) instanceof TheEndGatewayBlockEntity,
                "gateway fixture missing");
        LOG.info("END_GATEWAY_FIXTURE start={} gateway={} exit={} fountain={}", START.toShortString(),
                GATEWAY.toShortString(), EXIT.toShortString(), FOUNTAIN.toShortString());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
