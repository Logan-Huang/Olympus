package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.animal.sheep.Sheep;

/** Clip an unclaimed wild sheep with the normal interaction packet, then walk over the wool. */
final class StudioWool implements Skill {
    private final Sheep sheep;
    private final Claims claims;
    private final Settlement town;
    private final Navigator route = new Navigator();
    private final String wool;
    private final PickupRoute pickup = new PickupRoute();
    private int ticks, before, wait;
    private BlockPos drop;

    private StudioWool(Sheep sheep, Claims claims, Settlement town, String wool) {
        this.wool = wool;
        this.sheep = sheep;
        this.claims = claims;
        this.town = town;
    }

    /** One stair batch at most. A promised or already paid load has no outstanding gather cost. */
    static SupplyPlan.Load firstLoad(SupplyPlan supply, java.util.Map<String, Integer> held, boolean equipped,
                                     boolean shield, java.util.function.IntPredicate flock,
                                     java.util.function.BooleanSupplier spare) {
        int count = Math.min(6, supply.gather().getOrDefault("white_wool", 0));
        if (count <= 0 || held.getOrDefault("string", 0) >= 4
                || !equipped && (shield || held.getOrDefault("iron_ingot", 0) < 2 || held.containsKey("shears"))
                || !flock.test(count) || !equipped && !spare.getAsBoolean()) return null;
        return new SupplyPlan.Load(SupplyPlan.Work.GATHER, "white_wool", count, true);
    }

    /** Count only the minimum drop. Leave the actual claims, clicks and pickups to the trip. */
    static boolean flock(EntityPlayerMPFake p, Claims claims, Settlement town, int count) {
        for (var sheep : TradeSight.nearby(p, Sheep.class)) {
            if (sheep.getHealth() == sheep.getMaxHealth() && !sheep.isOnFire() && claims.animalFree(sheep.getUUID())
                    && new StudioWool(sheep, claims, town, "white_wool").allowed(p) && --count == 0) return true;
        }
        return false;
    }

    static StudioWool find(EntityPlayerMPFake p, Claims claims, Settlement town, String wool) {
        if (StudioHarvest.shears(p) < 0) return null;
        for (var sheep : TradeSight.nearby(p, Sheep.class)) {
            var order = new StudioWool(sheep, claims, town, wool);
            // A flock of another colour is worth remembering too.
            if (!sheep.isSheared()) claims.vision.forage.remember(fleece(sheep), sheep.getBlockX(), sheep.getBlockY(), sheep.getBlockZ(),
                        p.level().getServer().getTickCount());
            if (order.allowed(p) && claims.reserveAnimal(sheep.getUUID(), order)) return order;
        }
        return null;
    }

    private static String fleece(Sheep sheep) { return sheep.getColor().getName() + "_wool"; }

    private boolean allowed(EntityPlayerMPFake p) {
        return !sheep.isSheared() && fleece(sheep).equals(wool) && !sheep.isInLove()
                && !sheep.isInLiquid() && TradeSight.visible(p, sheep)
                && !Hunt.kept(p, sheep, claims, town) && claims.salvage.safePath(p, sheep.position());
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 260 || !Farm.ready(p) || p.isInLiquid()) return Outcome.FAILED;
        if (drop != null) {
            if (Procure.stock(p, wool) > before) return Outcome.SUCCESS;
            var fleece = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(wool));
            if (++wait > 100 || pickup.station(p, route, claims, drop, fleece, wait) == Navigator.Result.UNSAFE)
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
        before = Procure.stock(p, wool);
        if (!Craft.select(p, StudioHarvest.shears(p)) || !TradeSight.interact(p, sheep, claims, this)
                || !sheep.isSheared()) return Outcome.FAILED;
        drop = sheep.blockPosition().immutable();
        return Outcome.RUNNING;
    }

    @Override public String detail() { return drop == null ? "shearing a wild sheep" : "collecting " + wool.replace('_', ' '); }
    @Override public void stop(EntityPlayerMPFake p) {
        route.stop(p);
        claims.release(this);
    }
}
