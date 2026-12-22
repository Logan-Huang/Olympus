package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Phase 79 fixture. A miner has walked into a pocket beside a broken recorded branch. */
final class CappedBranchProbe {
    private final String scenario = System.getProperty("olympus.test.shaftReturn", "");
    private final boolean knocked = scenario.equals("sulfurBacktrack");
    private final boolean fence = scenario.equals("fenceBacktrack");
    private final BlockPos start = new BlockPos(0, 26, -17);
    private final MineTrail trail = new MineTrail();
    private Skill work;
    private boolean invited, escaping;
    private int ticks, retries;

    boolean enabled() { return knocked || fence || scenario.equals("patchBacktrack"); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            command.accept("spawn Daedalus");
            invited = true;
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Daedalus") instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(90);
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = -2; y <= 8; y++)
                level.setBlock(start.offset(x,y,z), Blocks.SULFUR.defaultBlockState(), 2);
            level.setBlock(start, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(start.above(), Blocks.AIR.defaultBlockState(), 2);
            if (knocked) {
                trail.record(start.east(3).below(2));
                trail.record(start.east(2).below(2));
            } else {
                trail.record(start.east(2).above(2));
                trail.record(start.east().above());
                for (var at : trail.witnessedSteps()) for (int dy=0; dy<=2; dy++)
                    level.setBlock(at.above(dy), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(start.above(2), (fence ? Blocks.AIR : Blocks.COBBLESTONE).defaultBlockState(), 2);
                if (fence) level.setBlock(start.above(3), Blocks.OAK_FENCE.defaultBlockState(), 2);
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().setItem(2, new ItemStack(Items.COBBLESTONE,64));
            p.getInventory().setItem(3, new ItemStack(Items.DIRT,64));
        }
        if (ticks < 60) return false;
        if (p.getHealth() < 20 || p.isInLiquid() || ticks > 1200)
            throw new AssertionError("Lost ascent at " + p.position());
        if (work == null) work = trail.backtrack(tasks,p);
        if (work == null) throw new AssertionError("Expected an active branch");
        var result = Solo.tick(work, p);
        if (escaping && p.onGround() && p.getBlockY() >= start.getY() + 3) {
            work.stop(p);
            int cuts = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SULFUR);
            if (cuts == 0 || retries != 2 || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLESTONE) != 0
                    || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.OAK_FENCE) != 0)
                throw new AssertionError("Damaged cap or failed to make a paid climb");
            Olympus.LOG.info("CAPPED_BRANCH mode={} tick={} retries={} at={} cuts={}", scenario, ticks, retries, p.position(), cuts);
            return true;
        }
        if (result == Skill.Outcome.RUNNING) return false;
        var why = work.detail();
        work.stop(p);
        Olympus.LOG.info("CAPPED_BRANCH tick={} at={} {}",ticks,p.position(),why);
        if (escaping || ++retries > 2 || result != Skill.Outcome.FAILED) throw new AssertionError("Blocked " + why);
        work = null;
        if (trail.blockedReturn(retries, why)) {
            var rescue = CaveAscent.rescue(p, tasks, retries, true);
            if (rescue == null) throw new AssertionError("No alternate exit");
            work = rescue.reconnect(trail);
            escaping = true;
        }
        return false;
    }
}
