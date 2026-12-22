package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** A real first harvest records two trunks, then the worker has to find the
 * same forest from beyond sight. The second job gets no coordinates. */
public final class ForestRevisitProbe {
    private final Agent worker = new Agent("Atlas", "Atlas");
    private final BlockPos home = new BlockPos(8, -60, 22);
    private int ticks, phase, cut;
    private Tasks.Completion result;

    public boolean tick(ServerPlayer player) {
        var p = (EntityPlayerMPFake) player;
        var tasks = StockProbe.tasks();
        var level = p.level();
        var root = home.east(128);
        if (++ticks == 1) {
            level.getServer().tickRateManager().setTickRate(120);
            if (!p.getInventory().isEmpty()) throw new AssertionError("Expected empty pack");
            for (int dz : new int[]{0, 7, 14}) {
                var tree = root.south(dz);
                for (int y = 0; y < 4; y++) level.setBlockAndUpdate(tree.above(y), Blocks.OAK_LOG.defaultBlockState());
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                    level.setBlockAndUpdate(tree.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(root.west(2)), 0, 0);
            p.connection.resetPosition();
        }
        if (ticks > 5600 || p.getHealth() != 20 || result != null && !result.status().equals("succeeded"))
            throw new AssertionError("Forest phase " + phase + " at " + p.blockPosition() + " " + result);
        if (ticks < 8 || phase != 0 && result == null) return false;
        int received = p.getInventory().countItem(Items.OAK_LOG);
        Skill action;
        if (phase == 0) action = tasks.nearbyWood(7);
        else if (phase == 1) {
            if (received != 8) throw new AssertionError("Expected two complete trees, got " + received);
            cut = ticks;
            action = ForestReturn.homeward(tasks, p, home, 1.5);
        } else if (phase == 2) {
            if (ticks - cut < 1250) return false;
            if (p.blockPosition().distSqr(root) < 100 * 100) throw new AssertionError("Stand still in sight");
            tasks.claims().missedTimber(p);
            action = tasks.forage(worker, p, 2, 1);
            if (!action.detail().contains("shared timber")) throw new AssertionError("No forest bearing " + action.detail());
        } else {
            if (received != 12 || p.blockPosition().distSqr(home) > 16)
                throw new AssertionError("Second harvest not delivered " + received + " at " + p.blockPosition());
            Olympus.LOG.info("FOREST_REVISIT range=128 trees=3 logs={} ticks={}", received, ticks);
            return true;
        }
        phase++;
        result = null;
        tasks.start(worker, p, UUID.randomUUID(), action, end -> result = end);
        return false;
    }
}
