package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.item.DyeColor;

/** Clip an unclaimed wild sheep with the normal interaction packet, then walk over the wool. */
final class StudioWool implements Skill {
    private final Sheep sheep;
    private final Claims claims;
    private final Settlement town;
    private final Navigator route = new Navigator();
    private final PickupRoute pickup = new PickupRoute();
    private int ticks, before, wait;
    private BlockPos drop;

    private StudioWool(Sheep sheep, Claims claims, Settlement town) {
        this.sheep = sheep;
        this.claims = claims;
        this.town = town;
    }

    static StudioWool find(EntityPlayerMPFake p, Claims claims, Settlement town) {
        if (StudioHarvest.shears(p) < 0) return null;
        for (var sheep : TradeSight.nearby(p, Sheep.class)) {
            var order = new StudioWool(sheep, claims, town);
            if (order.allowed(p)) {
                claims.vision.forage.remember("white_wool", sheep.getBlockX(), sheep.getBlockY(), sheep.getBlockZ(),
                        p.level().getServer().getTickCount());
                if (claims.reserveAnimal(sheep.getUUID(), order)) return order;
            }
        }
        return null;
    }

    private boolean allowed(EntityPlayerMPFake p) {
        return !sheep.isSheared() && sheep.getColor() == DyeColor.WHITE && !sheep.isInLove()
                && !sheep.isInLiquid() && TradeSight.visible(p, sheep)
                && !Hunt.kept(p, sheep, claims, town) && claims.salvage.safePath(p, sheep.position());
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 260 || !Farm.ready(p) || p.isInLiquid()) return Outcome.FAILED;
        if (drop != null) {
            if (Procure.stock(p, "white_wool") > before) return Outcome.SUCCESS;
            var wool = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace("white_wool"));
            if (++wait > 100 || pickup.station(p, route, claims, drop, wool, wait) == Navigator.Result.UNSAFE)
                return Outcome.FAILED;
            return Outcome.RUNNING;
        }
        if (!allowed(p) || p.getInventory().getFreeSlot() < 0) return Outcome.FAILED;
        if (p.distanceToSqr(sheep) > 2.2 * 2.2) {
            var result = route.tick(p, sheep.position(), 1.5);
            return result == Navigator.Result.WALKING ? Outcome.RUNNING : Outcome.FAILED;
        }
        route.stop(p);
        if (!p.onGround()) return Outcome.RUNNING;
        before = Procure.stock(p, "white_wool");
        if (!Craft.select(p, StudioHarvest.shears(p)) || !TradeSight.interact(p, sheep, claims, this)
                || !sheep.isSheared()) return Outcome.FAILED;
        drop = sheep.blockPosition().immutable();
        return Outcome.RUNNING;
    }

    @Override public String detail() { return drop == null ? "shearing a wild sheep" : "collecting white wool"; }
    @Override public void stop(EntityPlayerMPFake p) {
        route.stop(p);
        claims.release(this);
    }
}
