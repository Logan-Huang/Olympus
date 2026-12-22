package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Daedalus's two headings and Hermes's last branch. Reconstruct the
 * approach only. Leave every solid and liquid face ahead untouched. */
final class ProspectLavaProbe {
    private final String scenario = System.getProperty("olympus.test.shaftReturn", "");
    private final boolean overhead = scenario.equals("prospectOverhead");
    private final boolean hermes = overhead || scenario.equals("prospectPocket");
    private final String agent = hermes ? "Hermes" : "Daedalus";
    private final BlockPos start = hermes ? new BlockPos(69, -58, overhead ? 263 : 258) : new BlockPos(20, -58, 17);
    private final MineTrail trail = new MineTrail();
    private int ticks, stopped;
    private boolean invited, south;
    private Skill job;
    private Tasks tasks;

    boolean enabled() { return hermes || scenario.equals("prospectLava"); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + agent);
        }
        if (!(server.getPlayerList().getPlayerByName("AI." + agent) instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(90);
            var level = p.level();
            level.getChunkAt(start);
            for (int n = 4; n >= 0; n--) {
                var cell = hermes ? start.north(n) : start.west(n);
                for (var hole : new BlockPos[]{cell, cell.above()}) {
                    if (Excavate.stairRock(level.getBlockState(hole)))
                        level.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
                }
                trail.record(cell);
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            if (!hermes) p.getInventory().setItem(2, new ItemStack(Items.DIAMOND, 3));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            if (hermes) p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        }
        if (ticks < 50) return false;
        if (ticks == 50) {
            tasks = StockProbe.tasks();
            south = hermes;
            job = new Prospect(tasks, south ? Direction.SOUTH : Direction.EAST, false, trail, Prospect.Goal.DIAMOND);
        }
        if (!p.isAlive() || p.getHealth() < 20 || p.isInLava() || p.isOnFire()
                || !hermes && p.getInventory().countItem(Items.DIAMOND) < 3 || !p.getOffhandItem().is(Items.SHIELD)
                || !p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                || hermes && !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS))
            throw new AssertionError("Breach tick=" + ticks + " at " + p.position() + " HP " + p.getHealth());
        if (job != null) {
            var result = Solo.tick(job, p);
            if (result != Skill.Outcome.RUNNING) {
                Olympus.LOG.info("PROSPECT_LAVA stop={} at={} detail={}", result, p.position(), job.detail());
                job.stop(p);
                if (job instanceof Walk) {
                    if (result != Skill.Outcome.SUCCESS || !p.blockPosition().equals(start))
                        throw new AssertionError("Could not reach the second heading");
                    south = true;
                    job = new Prospect(tasks, Direction.SOUTH, false, trail, Prospect.Goal.DIAMOND);
                } else if (!south) {
                    // The earlier warning can take us back one extra block.
                    // Exercise the exact same second heading, on foot.
                    job = new Walk(start, .18, true);
                } else {
                    job = null;
                    stopped = ticks;
                }
            }
        }
        if (ticks > 2000) throw new AssertionError("Stalled at " + p.position());
        if (stopped == 0 || ticks - stopped < 240) return false;
        int paid = p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE);
        var seals = overhead ? new BlockPos[]{new BlockPos(70, -57, 264)}
                : hermes ? new BlockPos[]{new BlockPos(72, -57, 261)}
                : new BlockPos[]{new BlockPos(24, -57, 18), new BlockPos(23, -57, 21)};
        if (paid != seals.length) throw new AssertionError("Unexpected stone debit " + paid + " at " + p.position());
        for (var seal : seals)
            if (!p.level().getBlockState(seal).is(Blocks.COBBLED_DEEPSLATE)
                    || !p.level().getBlockState(seal.above()).is(Blocks.LAVA))
                throw new AssertionError("Unsealed lava at " + seal);
        Olympus.LOG.info("PROSPECT_LAVA survived={} hp={} paid={} tick={}", p.position(), p.getHealth(), paid, ticks);
        return true;
    }
}
