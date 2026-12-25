package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;

/** Finish a visible cut by physically reaching the dropped item. A clear cell alone cannot pay a bill. */
final class FieldCut implements Skill {
    private final Claims claims;
    private final BlockPos at;
    private final Excavate cut;
    private final int before;
    private final Item drop;
    private final PickupRoute pickup = new PickupRoute();
    private final Navigator walk = new Navigator().detour().lavaMargin();
    private boolean dug;
    /** A stalk comes down in pieces. The first one in the pack is not the end of it. */
    private boolean pieces;
    /** Leaves and gravel often give something else or nothing at all. That is no failure. */
    private boolean chance;
    private int age;

    FieldCut(Claims claims, Excavate cut, EntityPlayerMPFake p, Item drop) {
        this.claims = claims;
        this.at = cut.target();
        this.drop = drop;
        this.cut = cut;
        this.before = p.getInventory().countItem(drop);
    }

    FieldCut pieces() { pieces = true; return this; }
    FieldCut chance() { chance = true; return this; }

    private boolean lying(EntityPlayerMPFake p) {
        return !p.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(at).inflate(4), d -> d.isAlive() && d.getItem().is(drop)
                        && Recovery.visible(p, d)).isEmpty();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!dug) {
            var result = cut.tick(p);
            if (result != Outcome.SUCCESS) return result;
            cut.stop(p);
            dug = true;
        }
        if (p.getInventory().countItem(drop) > before && (!pieces || age > 90 || age > 12 && !lying(p))) return Outcome.SUCCESS;
        if (chance && age == 12 && !lying(p)) return Outcome.SUCCESS;
        if (++age > 100 || p.isInLiquid() || p.getHealth() <= 6 || !p.isAlive()) return Outcome.FAILED;
        var result = pickup.station(p, walk, claims, at, drop, age);
        return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED && age < 28
                ? Outcome.RUNNING : Outcome.FAILED;
    }

    @Override public String detail() { return dug ? "collecting " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(drop).getPath() : cut.detail(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (!dug) return cut.yieldForRetreat(p);
        walk.stop(p);
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (!dug) cut.stop(p);
        pickup.stop(p);
        walk.stop(p);
    }
}
