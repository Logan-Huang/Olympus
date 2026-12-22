package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Fill glass bottles one use at a time from visible source water, the way a player scoops from a pond. */
final class FillBottles implements Skill {
    private static final List<BlockPos> PROBES = probes();
    private final Claims claims;
    private final int wanted;
    private BlockPos source;
    private Walk walk;
    private int cursor;
    private int filled;
    private String detail = "looking for source water to fill bottles";

    FillBottles(Claims claims, int wanted) {
        if (wanted < 1 || wanted > AlchemyPlan.BOTTLES) throw new IllegalArgumentException("Fill one to three bottles");
        this.claims = claims;
        this.wanted = wanted;
    }

    private static List<BlockPos> probes() {
        var result = new ArrayList<BlockPos>();
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) {
            if (x * x + z * z <= 144) for (int y : new int[]{0, -1, -2}) result.add(new BlockPos(x, y, z));
        }
        result.sort(Comparator.comparingDouble(pos -> pos.distSqr(BlockPos.ZERO)));
        return List.copyOf(result);
    }

    /** Just under the surface. A ray to the middle of a shallow pool would hit its bank. */
    private static Vec3 surface(BlockPos pos) { return Vec3.atBottomCenterOf(pos).add(0, 0.88, 0); }

    private boolean suitable(EntityPlayerMPFake p, BlockPos pos) {
        if (!Protection.permits(p, pos) || claims.inYard(pos) || claims.building(pos)
                || !Sight.hits(Sight.ray(p, surface(pos), Sight.RANGE, ClipContext.Fluid.ANY), pos)) return false;
        var state = p.level().getBlockState(pos);
        return state.is(Blocks.WATER) && state.getFluidState().isSource();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (walk != null) {
            var movement = walk.tick(p);
            if (movement == Outcome.RUNNING) return movement;
            walk.stop(p);
            walk = null;
            if (movement == Outcome.FAILED) return fail("cannot reach the water's edge");
        }
        if (!p.onGround() || p.isInLiquid() || !MenuActions.canUseMenu(p)) return fail("need a dry bank");
        if (source == null) {
            for (int rays = 0; rays < 32 && cursor < PROBES.size(); rays++) {
                var hit = Sight.ray(p, surface(p.blockPosition().offset(PROBES.get(cursor++))), Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) continue;
                var pos = hit.getBlockPos();
                if (!suitable(p, pos)) continue;
                source = pos.immutable();
                if (p.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 4.3) {
                    detail = "walking to water at " + pos.toShortString();
                    walk = new Walk(pos, 2.4);
                    return Outcome.RUNNING;
                }
                break;
            }
            if (source == null) return cursor == PROBES.size()
                    ? fail("no visible source water within 12 blocks to fill bottles") : Outcome.RUNNING;
        }
        if (!suitable(p, source)) return fail("source water gone or out of sight");
        int slot = Stations.plain(p, "glass_bottle");
        if (slot < 0) return fail("no glass bottle left to fill");
        if (p.getInventory().getItem(slot).getCount() > 1 && p.getInventory().getFreeSlot() < 0)
            return fail("need a free pack slot for each water bottle");
        if (!Craft.select(p, slot)) return fail("cannot take a bottle in hand");
        var hit = Sight.aim(p, source, surface(source), ClipContext.Fluid.SOURCE_ONLY);
        if (hit == null || !p.mayUseItemAt(source.relative(hit.getDirection()), hit.getDirection(), p.getMainHandItem()))
            return fail("water out of reach or blocked");
        int empty = p.getInventory().countItem(Items.GLASS_BOTTLE);
        int water = Potions.count(p, "water");
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        if (p.getInventory().countItem(Items.GLASS_BOTTLE) != empty - 1 || Potions.count(p, "water") != water + 1)
            return fail("bottle fill not confirmed");
        filled++;
        detail = "filled " + filled + "/" + wanted + " water bottles";
        if (filled < wanted) return Outcome.RUNNING;
        Olympus.LOG.info("event=bottles_filled agent={} count={} source={}", p.getScoreboardName(), filled, source.toShortString());
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return detail; }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        claims.release(this);
    }
}
