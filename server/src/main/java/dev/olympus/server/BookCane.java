package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Harvest one visible top segment for paper. The rooted stalk is left growing. */
final class BookCane extends JobSteps {
    private final Claims claims;
    private final BlockPos top;
    private int before = -1;
    private boolean approached;
    private int waiting;
    private BlockPos bank;

    private BookCane(Claims claims, BlockPos top) {
        this.claims = claims;
        this.top = top;
    }

    static BookCane find(EntityPlayerMPFake p, Tasks tasks) {
        var claims = tasks.claims();
        for (var seen : claims.vision.reeds(p)) {
            boolean nearbyHome = tasks.settlement.completed().stream().anyMatch(home ->
                    seen.getX() >= home.x() - 4 && seen.getX() < home.x() + home.width() + 4
                            && seen.getZ() >= home.z() - 4 && seen.getZ() < home.z() + home.depth() + 4);
            if (nearbyHome) continue;
            for (int rise = 0; rise <= 2; ++rise) {
                var point = seen.above(rise);
                if (upper(p, claims, point)) return new BookCane(claims, point);
            }
        }
        return null;
    }

    static boolean upper(EntityPlayerMPFake p, Claims claims, BlockPos top) {
        if (p.level() != p.level().getServer().overworld() || !PorchGardener.permitted(p, claims, top)
                || !PorchGardener.permitted(p, claims, top.below()) || !PorchGardener.permitted(p, claims, top.above())
                // From one step away a center ray to the lower segment can clip
                // the top segment first. Aim low enough to see the stalk itself.
                || !Sight.sees(p, top) || !Sight.hits(Sight.ray(p,
                        Vec3.atBottomCenterOf(top.below()).add(0, 0.08, 0)), top.below())
                || !p.level().getBlockState(top).is(Blocks.SUGAR_CANE)
                || !p.level().getBlockState(top.below()).is(Blocks.SUGAR_CANE)) return false;
        // Look into the near side of the air cell so the top of a three-high
        // stalk cannot occlude it when standing one step from the bank.
        var air = Vec3.atBottomCenterOf(top.above()).add(0, 0.92, 0);
        var above = Sight.ray(p, air.add(p.getEyePosition().subtract(air).horizontal().normalize().scale(0.43)));
        return above != null && above.getType() == HitResult.Type.MISS && p.level().getBlockState(top.above()).isAir();
    }

    @Override String name() { return "cutting sugar cane for books"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || p.getInventory().getFreeSlot() < 0 && before < 0) return fail("unsafe harvest");
        if (!p.onGround()) return new BuildRow.Settle();
        if (!approached) {
            approached = true;
            return new Walk(top.atY(p.getBlockY()), 1.07).surfaceTrip(p.blockPosition());
        }
        if (before < 0) {
            if (!upper(p, claims, top) || !p.isWithinBlockInteractionRange(top, 0)) return fail("cane changed");
            before = p.getInventory().countItem(Items.SUGAR_CANE);
            return Excavate.reed(claims, top, p.level().getBlockState(top));
        }
        // The drop bounces toward either side of the bank. Cross the open
        // stalk instead of waiting one block short. Back out to the proven
        // cutting position so another top segment remains visible.
        boolean collected = p.getInventory().countItem(Items.SUGAR_CANE) > before;
        if (bank != null && (collected || waiting > 32)) {
            var step = bank;
            bank = null;
            return new Walk(step, 0.16).surfaceTrip(p.blockPosition());
        }
        if (collected) return null;
        if (++waiting == 4) {
            bank = p.blockPosition();
            // Brake a little before the center, allowing the player to coast
            // onto the stalk without stepping into the adjacent water.
            return new Walk(top.atY(p.getBlockY()), 0.42).surfaceTrip(bank);
        }
        return waiting > 32 ? fail("cane drop out of reach") : new BuildRow.Settle();
    }
}
