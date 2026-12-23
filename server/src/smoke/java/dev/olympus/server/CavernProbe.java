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

/** Test-only side entrance seven blocks above a high-ceilinged chamber. */
public final class CavernProbe {
    private final MineTrail trail = new MineTrail();
    private final Agent miner = new Agent("Hades", "Hades");
    private final BlockPos lip = new BlockPos(20, 37, 10);
    private int ticks;
    private int trips;
    private Skill job;
    private boolean crossed;
    private int treads;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var inv = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(160);
            for (int x = -3; x <= 12; x++) for (int z = -10; z <= 10; z++)
                for (int y = -10; y <= 9; y++) {
                    boolean cut = x >= 1 && x < 12 && y >= -7 && y < 9 && Math.abs(z) < 10;
                    boolean tunnel = x <= 0 && y >= 0 && y <= 1 && z == 0;
                    boolean seam = x == 8 && Math.abs(z) >= 5 && Math.abs(z) <= 8 && (y == -6 || y == -7);
                    var block = x == 0 && Math.abs(z) == 1 && y == 1 ? Blocks.CINNABAR
                            : x == 0 && Math.abs(z) == 1 && y == 0 ? Blocks.SULFUR
                            : seam ? Blocks.IRON_ORE : cut || tunnel ? Blocks.AIR : Blocks.STONE;
                    server.overworld().setBlock(lip.offset(x, y, z), block.defaultBlockState(), 2);
                }
            trail.record(lip.west());
            p.snapTo(Vec3.atBottomCenterOf(lip), 0, 0);
            p.connection.resetPosition();
            inv.clearContent();
            inv.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            return false;
        }
        if (!p.onGround() && job == null && ticks < 20) return false;
        if (ticks > 2200 || trips > 4 || p.getHealth() < 20 || p.getBlockY() < lip.getY() - 7)
            throw new AssertionError("Lost the chamber " + p.blockPosition() + " ticks=" + ticks);
        if (job == null) {
            job = new Prospect(StockProbe.tasks(), Direction.EAST, false, trail, Prospect.Goal.IRON);
            trips++;
        }
        var result = Solo.tick(job, p);
        if (p.getBlockX() > lip.getX() + 3 && p.getBlockY() == lip.getY() - 7) crossed = true;
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError(job.detail() + " at " + p.blockPosition());
        job = null;
        int iron = inv.countItem(Items.RAW_IRON);
        if (iron < 1) return false;
        if (treads == 0) {
            if (!crossed || !trail.tread(lip.below()) || inv.getItem(0).getDamageValue() > 30)
                throw new AssertionError("Lost return stairs or mined past the cave");
            treads = trail.length();
        }
        if (!p.blockPosition().equals(lip) && !p.blockPosition().equals(lip.west())) {
            job = trail.backtrack(StockProbe.tasks(), p);
            if (job == null) throw new AssertionError("No return from " + p.blockPosition());
            return false;
        }
        Olympus.LOG.info("CAVERN_PASS ticks={} raw={} treads={} wear={} returned=true", ticks, iron, treads,
                inv.getItem(0).getDamageValue());
        return true;
    }
}
