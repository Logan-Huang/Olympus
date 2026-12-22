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

/** Search a shoreline in rings. The actual use packet traces source fluids from the current crosshair. */
final class FillBucket implements Skill {
    private static final List<BlockPos> PROBES = probes();
    /** From the eyes to the surface. A cliff three blocks over the sea is near enough. */
    static final double REACH = 4.3;
    private final Claims claims;
    private BlockPos source;
    private Walk walk;
    private int cursor;
    private String detail = "looking for an exposed water source";

    FillBucket(Claims claims) { this.claims = claims; }

    private static List<BlockPos> probes() {
        var result = new ArrayList<BlockPos>();
        for (int x = -16; x <= 16; x++) for (int z = -16; z <= 16; z++) {
            if (x * x + z * z <= 256) for (int y : new int[]{0, -1, -3, -6}) result.add(new BlockPos(x, y, z));
        }
        result.sort(Comparator.comparingDouble(pos -> pos.distSqr(BlockPos.ZERO)));
        return List.copyOf(result);
    }

    // Aim just inside the surface. A ray to the middle of a shallow pool hits its bank first.
    static Vec3 surface(BlockPos pos) {
        return Vec3.atBottomCenterOf(pos).add(0, 0.88, 0);
    }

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
            if (movement == Outcome.FAILED) return fail("cannot approach the shoreline");
        }
        if (!p.onGround() || p.isInLiquid() || !MenuActions.canUseMenu(p)) return fail("need a dry bank");
        if (source == null) {
            for (int rays = 0; rays < 32 && cursor < PROBES.size(); rays++) {
                var point = surface(p.blockPosition().offset(PROBES.get(cursor++)));
                var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) continue;
                var pos = hit.getBlockPos();
                if (!p.level().getBlockState(pos).is(Blocks.WATER) || !suitable(p, pos)
                        || !claims.acquire(p, pos, this)) continue;
                source = pos.immutable();
                if (p.getEyePosition().distanceTo(surface(pos)) > REACH) {
                    detail = "approaching water at " + pos.toShortString();
                    walk = new Walk(pos, 2.4);
                    return Outcome.RUNNING;
                }
                break;
            }
            if (source == null) return cursor == PROBES.size()
                    ? fail("no visible source water within 16 blocks, try asking at a shoreline") : Outcome.RUNNING;
        }
        if (!suitable(p, source)) return fail("source water unavailable");
        var inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < 36; i++) if (MenuActions.read(inv.getItem(i)).id().equals("bucket")) {
            slot = i;
            break;
        }
        if (slot < 0 || inv.getItem(slot).getCount() > 1 && inv.getFreeSlot() < 0 || !Craft.select(p, slot))
            return fail("need a bucket and pack space");
        var hit = Sight.aim(p, source, surface(source), ClipContext.Fluid.SOURCE_ONLY);
        if (hit == null || !p.mayUseItemAt(source.relative(hit.getDirection()), hit.getDirection(), p.getMainHandItem()))
            return fail("water outside reach or obstructed");
        int empty = inv.countItem(Items.BUCKET);
        int filled = inv.countItem(Items.WATER_BUCKET);
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        if (inv.countItem(Items.BUCKET) != empty - 1 || inv.countItem(Items.WATER_BUCKET) != filled + 1)
            return fail("bucket fill unconfirmed");
        detail = "filled one water bucket";
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return detail; }
    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        claims.release(this);
    }
}
