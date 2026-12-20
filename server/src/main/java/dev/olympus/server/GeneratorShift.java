package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mines a cobblestone generator's output cell over and over from where the agent stands. Every
 * break is an ordinary survival {@link Excavate} with a real pickaxe; the hopper floor stores the drop. The agent
 * only works a cell it can see within reach, and only while the cell holds stone it watched form.
 */
final class GeneratorShift implements Skill {
    private static final Logger LOG = LoggerFactory.getLogger("olympus");
    static final int MAX = 256;
    private static final double REACH = 4.5;
    private static final int WAIT = 200;
    private final Claims claims;
    private final BlockPos cell;
    private final int target;
    private Excavate cut;
    private int mined;
    private int idle;
    private int linger;
    private int start = -1;
    private String detail;

    GeneratorShift(Claims claims, BlockPos cell, int count) {
        if (count < 1 || count > MAX) throw new IllegalArgumentException("Mine 1 to " + MAX + " blocks");
        this.claims = claims;
        this.cell = cell.immutable();
        this.target = count;
        detail = "working the generator at " + cell.toShortString();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) start = p.getInventory().countItem(Items.COBBLESTONE);
        // The server delays pickup after a break. Stay put long enough for the last drop.
        if (mined >= target) return ++linger < 20 ? Outcome.RUNNING : end(p, null);
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.FAILED) return end(p, "cut failed");
            mined++;
            idle = 0;
            return Outcome.RUNNING;
        }
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.getHealth() <= 8
                || p.getFoodData().getFoodLevel() <= 6 || !Protection.permits(p, cell))
            return end(p, "unsafe");
        var point = Vec3.atCenterOf(cell);
        if (p.getEyePosition().distanceTo(point) > REACH) return end(p, "stand within reach of the generator");
        if (p.getInventory().getFreeSlot() < 0 && !MenuActions.hasRoom(p, new net.minecraft.world.item.ItemStack(Items.COBBLESTONE)))
            return end(p, "inventory full");
        if (Excavate.pick(p, Blocks.COBBLESTONE.defaultBlockState()) < 0) return end(p, "needs a pickaxe");
        var state = p.level().getBlockState(cell);
        var hit = Sight.ray(p, point);
        boolean visible = Sight.hits(hit, cell);
        if (!visible || !(state.is(Blocks.COBBLESTONE) || state.is(Blocks.STONE) || state.is(Blocks.BASALT))) {
            // Wait for the flow to refill the cell. Give up if nothing forms in view.
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(cell))
                return end(p, "the generator cell is out of sight");
            if (++idle > WAIT) return end(p, "the generator stopped producing");
            return Outcome.RUNNING;
        }
        cut = Excavate.generated(claims, cell, state, point);
        return Outcome.RUNNING;
    }

    private Outcome end(EntityPlayerMPFake p, String failure) {
        int gained = p.getInventory().countItem(Items.COBBLESTONE) - Math.max(0, start);
        detail = "generator · " + mined + " mined" + (failure == null ? "" : " · " + failure);
        LOG.info("event=generator_shift agent={} cell={} mined={} gained={} outcome={}", p.getScoreboardName(),
                cell.toShortString(), mined, gained, failure == null ? "done" : failure.replace(' ', '_'));
        return failure == null || mined > 0 && failure.equals("inventory full") ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
    }
}
