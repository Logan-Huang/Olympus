package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.function.Consumer;

/** A single dry scout must discover a distant tree, collect the real drops and walk them back. */
public final class TimberRangeProbe {
    private final Agent agent = new Agent("Iris", "Iris");
    private boolean invited;
    private BlockPos start;
    private Skill trip;
    private int ticks, farthest;
    private BlockPos secondStart;
    private int turnAt;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            server.tickRateManager().setTickRate(100);
            command.accept("spawn Iris");
        }
        if (!(server.getPlayerList().getPlayer(agent.id()) instanceof EntityPlayerMPFake p)) return false;
        if (trip == null) {
            if (!p.onGround()) return false;
            start = p.blockPosition().immutable();
            if (!p.getInventory().isEmpty()) throw new AssertionError("Expected an empty pack");
            // Six misses put Iris on the south bearing. No tree location is shared with the task.
            var tasks = StockProbe.tasks();
            for (int i = 0; i < 6; i++) tasks.claims().missedTimber(p);
            trip = tasks.forage(agent, p, 4, 0);
            if (!(trip instanceof MaterialTrip) || !trip.skillName().equals("forage"))
                throw new AssertionError("Repeated misses did not trigger an expedition");
            var root = start.south(424);
            var level = p.level();
            level.getChunkAt(root);
            for (int y = 0; y < 4; y++) level.setBlockAndUpdate(root.above(y), Blocks.OAK_LOG.defaultBlockState());
            var crown = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                level.setBlockAndUpdate(root.offset(x, 4, z), crown);
        }
        if (secondStart != null) {
            int distance = (int) Math.sqrt(secondStart.distSqr(p.blockPosition()));
            if (turnAt == 0 && distance >= 24) {
                turnAt = distance;
                p.getFoodData().setFoodLevel(12);
                p.getFoodData().setSaturation(0);
            }
            if (turnAt > 0 && distance > turnAt + 2)
                throw new AssertionError("Hungry scout kept going away from home");
            var result = trip.tick(p);
            if (result == Skill.Outcome.RUNNING && ++ticks < 1200) return false;
            trip.stop(p);
            if (turnAt == 0 || result != Skill.Outcome.FAILED || secondStart.distSqr(p.blockPosition()) > 9
                    || p.getInventory().countItem(Items.OAK_LOG) != 4)
                throw new AssertionError("Hungry scout failed to turn back safely " + trip.detail());
            Olympus.LOG.info("event=timber_hunger_return ticks={} turned={} food={}",
                    ticks, turnAt, p.getFoodData().getFoodLevel());
            return true;
        }
        farthest = Math.max(farthest, p.getBlockZ() - start.getZ());
        var result = trip.tick(p);
        if (++ticks % 500 == 0) Olympus.LOG.info("event=timber_probe ticks={} at={} detail={}",
                ticks, p.blockPosition().toShortString(), trip.detail());
        if (result == Skill.Outcome.RUNNING && ticks < 9000) return false;
        trip.stop(p);
        int logs = p.getInventory().countItem(Items.OAK_LOG);
        if (result != Skill.Outcome.SUCCESS || logs < 4 || farthest < 400 || start.distSqr(p.blockPosition()) > 9)
            throw new AssertionError("Unfinished timber trip at " + p.blockPosition() + " farthest=" + farthest
                    + " logs=" + logs + " detail=" + trip.detail());
        Olympus.LOG.info("event=timber_range_success ticks={} farthest={} logs={} food={}",
                ticks, farthest, logs, p.getFoodData().getFoodLevel());
        secondStart = p.blockPosition().immutable();
        trip = MaterialTrip.timber(StockProbe.tasks().claims(), p, 4, net.minecraft.core.Direction.SOUTH);
        ticks = 0;
        return false;
    }
}
