package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.UUID;

/** One fish, verified by the server fishing statistic and a corresponding inventory gain. */
final class Fishing implements Skill {
    private static final int BEARINGS = 16;
    private static final int HEIGHTS = 3;
    private static final double[] DISTANCES = {5, 6.5, 4, 7.5, 10, 13, 16};
    // A longer line gives the catch enough upward momentum to clear a raised bank.
    private static final double[] BANK_CASTS = {7.5, 6.5, 5, 4, 10, 13, 16};
    private final Claims claims;
    private final Navigator nav = new Navigator();
    private int samples;
    private int approaches;
    private Vec3 shore;
    private int ticks;
    private int started;
    private int casts;
    private boolean touchedWater;
    private UUID line;
    private int before;
    private int tally;
    private boolean landed;
    private String detail = "looking for a clear cast from shore";

    Fishing(Claims claims) { this.claims = claims; }

    static boolean nearWater(EntityPlayerMPFake player) {
        for (int i = 0; i < 2 * BEARINGS; i += 4) if (pond(player, i) != null) return true;
        return false;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 5000 || !Farm.ready(p)) return fail("unsafe or out of time");
        if (landed) {
            if (fish(p) > before) {
                detail = "caught and collected a fish in " + casts + (casts == 1 ? " cast" : " casts");
                return Outcome.SUCCESS;
            }
            if (ticks - started < 45) return Outcome.RUNNING;
            if (casts >= 4) return fail("fish did not reach my inventory");
            landed = false;
            detail = "recasting from shore after a missed pickup";
        }
        if (line != null) return watch(p);
        if (p.fishing != null || p.getOffhandItem().is(Items.FISHING_ROD)) return fail("another rod in use");
        if (Husbandry.rod(p) < 0 || p.getInventory().getFreeSlot() < 0) return fail("need usable rod and free slot");
        if (shore != null) {
            var result = nav.tick(p, shore, 5.5);
            if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
            if (result != Navigator.Result.ARRIVED) return fail("shore " + result);
            shore = null;
            samples = 0;
        }
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.03) return Outcome.RUNNING;
        if (casts >= 4) return fail("four casts without a fish");
        for (int i = 0; i < 8; i++) {
            if (samples >= BEARINGS * HEIGHTS * DISTANCES.length) return fail("no visible open pond within 16 blocks");
            var water = pond(p, samples++);
            if (water == null) continue;
            if (p.position().subtract(water).horizontalDistance() > 8) {
                if (++approaches > 2) return fail("no safe bank within casting distance");
                detail = "walking to a visible fishing spot";
                shore = water;
                return Outcome.RUNNING;
            }
            if (!clearLane(p, water) || !claims.acquire(p, BlockPos.containing(water), this)) continue;
            return cast(p, water);
        }
        return Outcome.RUNNING;
    }

    private Outcome cast(EntityPlayerMPFake p, Vec3 water) {
        if (!Craft.select(p, Husbandry.rod(p)) || !p.getMainHandItem().is(Items.FISHING_ROD))
            return fail("cannot select rod");
        var eye = p.getEyePosition();
        double range = eye.subtract(water).horizontalDistance();
        double slope = FishingLine.slope(range, eye.y - water.y);
        Survival.inputs(p).lookAt(new Vec3(water.x, eye.y - slope * range, water.z));
        p.setYHeadRot(p.getYRot());
        before = fish(p);
        tally = stat(p);
        use(p);
        if (p.fishing == null || p.fishing.getPlayerOwner() != p) return fail("cast rejected");
        line = p.fishing.getUUID();
        touchedWater = false;
        started = ticks;
        detail = "watching the float on cast " + ++casts;
        return Outcome.RUNNING;
    }

    private Outcome watch(EntityPlayerMPFake p) {
        var hook = p.fishing;
        if (hook == null || !line.equals(hook.getUUID()) || hook.getPlayerOwner() != p
                || !p.getMainHandItem().is(Items.FISHING_ROD) || !FieldTools.usable(p.getMainHandItem())
                || hook.getHookedIn() != null || !p.onGround() || !Protection.permits(p, hook.blockPosition()))
            return fail("line obstructed or changed");
        int elapsed = ticks - started;
        var view = Sight.ray(p, hook.position());
        if (view == null || view.getType() != HitResult.Type.MISS) return fail("float no longer visible");
        // The float naturally breaks the surface between waves. Require splashdown, not constant immersion.
        if (!touchedWater && hook.isInWater()) {
            if (!claims.acquire(p, hook.blockPosition(), this)) return fail("fishing spot already taken");
            touchedWater = true;
        }
        if (elapsed > 30 && (!touchedWater || hook.onGround())) return fail("cast missed open water");
        if (elapsed > 1450) return fail("no bite");
        if (!touchedWater || !FishingLine.bite(elapsed, hook.getDeltaMovement().y)) return Outcome.RUNNING;

        use(p);
        if (p.fishing != null) return fail("reel rejected");
        line = null;
        claims.release(this);
        started = ticks;
        landed = stat(p) > tally;
        if (!landed) samples = 0;
        detail = landed ? "reeling in a fish" : "checking the next cast";
        return Outcome.RUNNING;
    }

    /** Only the first block or fluid seen on each ray can be a candidate. */
    private static Vec3 pond(EntityPlayerMPFake p, int sample) {
        double angle = Math.PI * 2 * (sample % BEARINGS) / BEARINGS;
        int band = sample / BEARINGS;
        int drop = band % HEIGHTS;
        double range = (drop == 0 ? DISTANCES : BANK_CASTS)[band / HEIGHTS];
        var eye = p.getEyePosition();
        var end = p.position().add(Math.sin(angle) * range, -0.2 - drop, Math.cos(angle) * range);
        if (!NavigationTerrain.loaded(p.level(), p.blockPosition(), BlockPos.containing(end))) return null;
        var hit = p.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, p));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP
                || hit.getLocation().subtract(eye).horizontalDistance() < 3.5
                || !Protection.permits(p, hit.getBlockPos())) return null;
        var water = p.level().getBlockState(hit.getBlockPos());
        if (!water.is(Blocks.WATER) || !water.getFluidState().isSource()) return null;
        return hit.getLocation().add(0, -0.03, 0);
    }

    private static boolean clearLane(EntityPlayerMPFake p, Vec3 water) {
        var eye = p.getEyePosition();
        var obstacles = new ArrayList<Entity>();
        p.level().getEntities(EntityTypeTest.forClass(Entity.class), new AABB(eye, water).inflate(1),
                other -> other != p && (other.isPickable() || other instanceof net.minecraft.world.entity.item.ItemEntity),
                obstacles, 1);
        return obstacles.isEmpty();
    }

    private static int stat(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.CUSTOM, Stats.FISH_CAUGHT); }

    private static int fish(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        return inv.countItem(Items.COD) + inv.countItem(Items.SALMON)
                + inv.countItem(Items.PUFFERFISH) + inv.countItem(Items.TROPICAL_FISH);
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public int step() { return landed ? 2 : 1; }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        nav.stop(p);
        claims.release(this);
        // Switch away to sever the line without pulling any entity that wandered into the cast.
        if (line == null || p.fishing == null || !line.equals(p.fishing.getUUID())
                || !p.getMainHandItem().is(Items.FISHING_ROD) || p.isRemoved()) return;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (!p.getInventory().getItem(i).is(Items.FISHING_ROD)) {
                Craft.select(p, i);
                return;
            }
        }
    }
}
