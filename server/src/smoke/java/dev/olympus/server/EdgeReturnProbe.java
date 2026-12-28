package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Poseidon's westbound descent from the coal seam. Recreate only the
 * approach to the working face in a disposable generated world. */
final class EdgeReturnProbe {
    private static final BlockPos START = new BlockPos(-27, 57, 32);
    private final MineTrail trail = new MineTrail();
    private final EmergencyExit exit = new EmergencyExit();
    private int ticks, phase;
    private boolean invited, crossed;
    private Skill job;
    private Tasks tasks;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Poseidon");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Poseidon") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(90);
            var level = p.level();
            level.getChunkAt(START);
            for (int n = 5; n >= 0; n--) {
                var cell = START.south(n).above(n);
                for (var hole : new BlockPos[]{cell, cell.above(), cell.above(2)}) {
                    var state = level.getBlockState(hole);
                    if (Excavate.stairRock(state) || Excavate.ore(state) || Excavate.loose(state))
                        level.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
                }
                trail.record(cell);
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 26);
            p.getInventory().setItem(0, pick);
            p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 64));
            p.getInventory().setItem(2, new ItemStack(Items.OAK_PLANKS, 17));
            p.getInventory().setItem(3, new ItemStack(Items.STICK, 2));
            p.getInventory().setItem(4, new ItemStack(Items.CRAFTING_TABLE));
            p.getInventory().setItem(5, new ItemStack(Items.COAL, 16));
        }
        if (ticks < 50) return false;
        if (ticks == 50) {
            tasks = StockProbe.tasks();
            job = new Prospect(tasks, Direction.WEST, true, trail, Prospect.Goal.DIAMOND);
        }
        if (!p.isAlive() || p.getHealth() < 20 || p.isInLava() || p.isOnFire() || ticks > 900)
            throw new AssertionError("Stuck tick=" + ticks + " at " + p.position() + " HP " + p.getHealth());
        if (p.isInWater()) {
            exit.escape(p, true, tasks.claims(), tasks.claims());
            return false;
        }
        exit.remember(p, ticks);
        if (!p.onGround() && job == null) return false;
        if (phase == 2 && p.onGround()) {
            var tread = new BlockPos(-33, 54, 32);
            if (p.blockPosition().equals(tread) && p.getBoundingBox().minX < tread.getX()
                    && p.level().getBlockState(tread.west().below()).is(Blocks.WATER)) crossed = true;
            if (p.getBlockY() >= START.getY() && p.getBlockX() >= START.getX() - 1) {
                job.stop(p);
                var pick = p.getInventory().getItem(0);
                if (!crossed || !pick.is(Items.STONE_PICKAXE) || pick.getMaxDamage() - pick.getDamageValue() != 4)
                    throw new AssertionError("Expected a wet edge and the last four cuts intact");
                Olympus.LOG.info("EDGE_RETURN tick={} pos={} hp={}", ticks, p.position(), p.getHealth());
                return true;
            }
        }
        if (job == null) {
            if (phase == 1) job = new Prospect(tasks, Direction.NORTH, true, trail, Prospect.Goal.DIAMOND);
            else {
                var back = trail.retrace(tasks, p, false, true);
                if (back == null) throw new AssertionError("Lost the return trail");
                job = back.action();
            }
        }
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING) return false;
        if (phase == 2) throw new AssertionError("Failed first return " + p.position() + " " + job.detail());
        if (!p.blockPosition().equals(new BlockPos(-34, 53, 32)) || !job.detail().contains("water at the lip"))
            throw new AssertionError("Did not descend to the bank " + p.position() + " " + job.detail());
        Olympus.LOG.info("EDGE_RETURN tick={} at={} detail={}", ticks, p.position(), job.detail());
        job.stop(p);
        job = null;
        phase++;
        return false;
    }
}
