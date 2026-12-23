package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

/** A break or kill is not a delivery. Walk to the drop and verify inventory growth. */
final class VillagePickup implements Skill {
    private final Navigator navigator = new Navigator();
    private final Claims claims;
    private final Vec3 source;
    private final Item item;
    private final int before;
    private int ticks;

    VillagePickup(Claims claims, Vec3 source, Item item, int before) {
        this.claims = claims;
        this.source = source;
        this.item = item;
        this.before = before;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (p.getInventory().countItem(item) > before) return Outcome.SUCCESS;
        if (++ticks > 160 || !Farm.ready(p)) return Outcome.FAILED;
        var found = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), AABB.ofSize(source, 10, 8, 10),
                e -> e.getItem().is(item) && Provisions.visible(p, e) && !claims.salvage.protectedDrop(e)
                        && claims.salvage.safe(p, e), found, 1);
        if (found.isEmpty() || p.getBoundingBox().inflate(1, .5, 1).intersects(found.getFirst().getBoundingBox())) {
            navigator.stop(p);
            return Outcome.RUNNING;
        }
        var result = navigator.tick(p, found.getFirst().position(), .45);
        return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED ? Outcome.RUNNING : Outcome.FAILED;
    }

    @Override public String detail() { return "collecting village supplies"; }
    @Override public void stop(EntityPlayerMPFake p) { navigator.stop(p); }
}
