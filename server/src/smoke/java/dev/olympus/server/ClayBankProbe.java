package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** The same shallow bed from a diagonal arrival and then one real step along the dry bank. */
public final class ClayBankProbe implements SiteLab {
    private static final Agent SCOUT = new Agent("Atlas", "Atlas");
    private static final BlockPos BANK = new BlockPos(100, SiteStage.FLOOR, 100);
    private static final BlockPos BED = BANK.south().below(2);
    private int ticks, ready, before, loose;
    private boolean diagonal = true;
    private Walk walk;
    private Seam seam;

    @Override public int limit() { return 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("spawn Atlas");
            return false;
        }
        var p = SiteStage.player(server, SCOUT);
        if (p == null) return false;
        if (ready == 0) {
            if (!p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            SiteStage.put(p, BANK.west());
            p.getInventory().clearContent();
            before = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY);
            p.level().setBlockAndUpdate(BED, Blocks.CLAY.defaultBlockState());
            p.level().setBlockAndUpdate(BED.above(), Blocks.WATER.defaultBlockState());
            ready = ticks + 20;
            // MaterialTrip's surface approach projects the target onto the scout's floor.
            walk = new Walk(BED.atY(BANK.getY()), 1.8).surfaceTrip(p.blockPosition());
        }
        if (ticks < ready) return false;
        check(p.isAlive() && !p.isInLiquid(), "Left the dry bank at " + p.position());
        if (seam == null) {
            var result = walk.tick(p);
            if (result == Skill.Outcome.RUNNING) return false;
            walk.stop(p);
            check(result == Skill.Outcome.SUCCESS, "Approach failed at " + p.position() + " " + walk.detail());
            arrive(p);
            return false;
        }
        return dig(p);
    }

    private void arrive(EntityPlayerMPFake p) {
        check(p.onGround() && p.blockPosition().equals(diagonal ? BANK.west() : BANK), "Wrong stance " + p.position());
        var claims = StockProbe.tasks().claims();
        var sight = new OutcropSight(claims, "clay_ball", null, null);
        var find = sight.inspect(p, Sight.ray(p, Vec3.atBottomCenterOf(BED).add(0, .98, 0)));
        check(find != null && find.pos().equals(BED), "Did not see the bed from " + p.position());
        check(p.getEyePosition().distanceTo(find.point()) <= 4.25 && Sight.aim(p, BED, find.point()) != null,
                "Bed out of reach or crosshair blocked at " + p.position());
        check(Sight.hits(Sight.soil(p, Vec3.atCenterOf(BED.above())), BED.above())
                && Protection.permits(p, BED.above()) && p.level().getBlockState(BED.above()).is(Blocks.WATER),
                "Missing permitted water above the bed");
        var cut = sight.cut(p, find);
        if (diagonal) {
            check(cut == null, "Admitted an unsafe diagonal dig");
            check(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY) == before
                    && p.getInventory().countItem(Items.CLAY_BALL) == 0, "Unexplained clay before the dig");
            Olympus.LOG.info("CLAY_BANK diagonal={} walk=arrived aim=true cut=false mined=0", p.position());
            diagonal = false;
            walk = sight.bankStep(p, find);
            check(walk != null, "No approach to the visible dry bank");
            return;
        }
        check(cut != null, "No cut admitted from the cardinal bank at " + p.position());
        seam = new Seam(claims, cut, 1, Set.of(Items.CLAY_BALL), sight::beside);
    }

    private boolean dig(EntityPlayerMPFake p) {
        var result = seam.tick(p);
        int mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY) - before;
        if (mined > 0 && loose < 4) {
            var drops = new ArrayList<ItemEntity>();
            p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), p.getBoundingBox().inflate(3),
                    d -> d.isAlive() && d.getItem().is(Items.CLAY_BALL) && Recovery.visible(p, d), drops, 4);
            loose = Math.max(loose, drops.stream().mapToInt(d -> d.getItem().getCount()).sum());
        }
        if (result == Skill.Outcome.RUNNING) return false;
        seam.stop(p);
        int balls = p.getInventory().countItem(Items.CLAY_BALL);
        Olympus.LOG.info("CLAY_BANK cardinal={} cut=true mined={} verified={} visiblePeak={} balls={} result={} detail={}",
                p.position(), mined, seam.cuts(), loose, balls, result, seam.detail());
        check(mined == 1, "Admitted dig did not mine one clay block: " + seam.detail());
        check(seam.cuts() == 1, "Server mined clay but break verification failed: " + seam.detail());
        check(balls == 4, "Incomplete pickup, peak visible balls=" + loose + " collected=" + balls);
        check(result == Skill.Outcome.SUCCESS, "Pickup was not credited: " + seam.detail());
        return true;
    }
}
