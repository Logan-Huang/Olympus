package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** A flat cave doubles back across the compass bearing. Never erase the way in. */
final class BendProbe {
    private final MineTrail trail = new MineTrail();
    private final Agent miner = new Agent("Hades", "Hades");
    private int ticks;
    private Skill job;
    private boolean turned;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var inv = p.getInventory();
        var start = new BlockPos(24, 25, 12);
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(160);
            for (int x = -2; x <= 10; ++x) for (int y = -1; y <= 3; ++y)
                for (int z = -2; z <= 2; ++z) {
                    boolean tunnel = x >= 0 && y >= 0 && y <= 1 && z == 0;
                    server.overworld().setBlock(start.offset(x, y, z),
                            (tunnel ? Blocks.AIR : Blocks.STONE).defaultBlockState(), 2);
                }
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            inv.clearContent();
            inv.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            return false;
        }
        if (ticks > 1000) throw new AssertionError("No progress " + p.blockPosition());
        if (!p.onGround() && job == null) return false;
        var tasks = StockProbe.tasks();
        if (job == null && !turned) job = new Prospect(tasks, Direction.WEST, false, trail, Prospect.Goal.IRON);
        if (job == null) {
            if (p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)) {
                if (inv.countItem(Items.DIAMOND) != 1 || inv.countItem(Items.CRAFTING_TABLE) != 1)
                    throw new AssertionError("Unpaid suit or lost table");
                int treads = trail.length();
                // The miner has walked back four blocks on a flat stretch.
                // Match a known landing and keep the old hazard, rather than
                // declaring the route lost and digging into the pool overhead.
                var retreat = new MineTrail();
                var landing = p.blockPosition();
                for (int i = -4; i <= 4; i++) retreat.record(landing.east(i));
                if (retreat.backtrack(tasks, p) == null || retreat.length() != 5)
                    throw new AssertionError("Lost known treads after a four-block retreat");
                // One slot free after an interrupted homecoming. An intact route
                // must return. A lost route must release the surface planner.
                for (int i = 0; i < 35; i++) if (inv.getItem(i).isEmpty())
                    inv.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
                var ret = trail.bankLoad(tasks, p);
                if (ret == null || !trail.returning()) throw new AssertionError("Ignored heavy return");
                var stranded = new MineTrail();
                stranded.record(p.blockPosition());
                if (stranded.bankLoad(tasks, p) != null || stranded.active() || !stranded.restock())
                    throw new AssertionError("Reopened a zero-length mining trip");
                Olympus.LOG.info("BRANCH_PASS ticks={} treads={} gems=1 chestplate=true packed=true", ticks, treads);
                return true;
            }
            var plan = FieldKit.plan(miner, p, tasks, Direction.EAST, trail, true, 0);
            if (plan == null) throw new AssertionError("No armor recipe despite paid table and gems");
            job = plan.action();
        }
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError(job.detail());
        if (!turned) {
            if (!p.blockPosition().equals(start.east(4)) || trail.length() != 5
                    || trail.branch(p.blockPosition(), Direction.WEST) == Direction.WEST)
                throw new AssertionError("Loop at " + p.blockPosition() + " length=" + trail.length());
            turned = true;
            inv.setItem(1, new ItemStack(Items.DIAMOND_PICKAXE));
            inv.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(3, new ItemStack(Items.DIAMOND, 9));
        }
        job = null;
        return false;
    }
}
