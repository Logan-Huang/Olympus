package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;

/** One payment. Once the piglin accepts, never repeat the click, even if collection fails. */
final class PiglinBarter implements Skill {
    private final Claims claims;
    private final Navigator route = new Navigator();
    private Piglin partner;
    private ItemEntity reward;
    private ItemStack offer;
    private int previous;
    private int paid;
    private int ticks;
    private String detail = "looking for an adult piglin";

    PiglinBarter(Claims claims) { this.claims = claims; }
    @Override public int step() { return paid == 0 ? 1 : 2; }

    /** Only for the active barterer's danger scan. Brutes and angry or unidentified mobs still trigger retreat. */
    static boolean safePartner(EntityPlayerMPFake p, Mob target) {
        return target.getClass() == Piglin.class && target.getType() == EntityTypes.PIGLIN
                && !target.isBaby() && !target.isAggressive() && !target.hasCustomName()
                && PiglinAi.isWearingSafeArmor(p);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 480 || !Farm.ready(p) || !PiglinAi.isWearingSafeArmor(p))
            return fail(paid == 0 ? "unsafe or missing gold armor" : "interrupted after payment");
        if (reward != null) return collect(p);
        if (partner == null) {
            partner = TradeSight.nearby(p, Piglin.class).stream()
                    .filter(mob -> safePartner(p, mob) && mob.getOffhandItem().isEmpty())
                    .findFirst().orElse(null);
            if (partner == null) return fail("need a visible adult piglin with a free hand");
        }
        if (!TradeSight.visible(p, partner) || !safePartner(p, partner))
            return fail(paid == 0 ? "lost piglin" : "lost piglin after payment");
        if (paid > 0) return watch(p);
        if (!partner.getOffhandItem().isEmpty()) return fail("piglin already busy");
        int slot = Farm.slot(p, Items.GOLD_INGOT);
        if (slot < 0 || p.getInventory().getFreeSlot() < 0) return fail("need one plain gold ingot and pack space");
        if (p.distanceToSqr(partner) > 2.6 * 2.6 || !p.isWithinEntityInteractionRange(partner, 0)) {
            detail = "approaching piglin";
            return route.tick(p, partner.position(), 2) == Navigator.Result.WALKING
                    ? Outcome.RUNNING : fail("no safe approach");
        }
        route.stop(p);
        if (!p.onGround()) return Outcome.RUNNING;
        int before = p.getInventory().countItem(Items.GOLD_INGOT);
        if (!Craft.select(p, slot) || !p.getMainHandItem().is(Items.GOLD_INGOT)
                || !TradeSight.interact(p, partner, claims, this)
                || p.getInventory().countItem(Items.GOLD_INGOT) != before - 1
                || !partner.getOffhandItem().is(Items.GOLD_INGOT)) return fail("gold exchange unconfirmed");
        paid = ticks;
        detail = "paid one ingot, waiting for barter";
        return Outcome.RUNNING;
    }

    private Outcome watch(EntityPlayerMPFake p) {
        if (ticks - paid > 180) return fail("paid one ingot, no confirmed return");
        if (partner.getOffhandItem().is(Items.GOLD_INGOT)) return Outcome.RUNNING;
        // Pick up only a newly witnessed throw by this partner. A nearby player's drop is not proof.
        var candidates = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), partner.getBoundingBox().inflate(3),
                item -> item.tickCount < 10, candidates, 12);
        for (var drop : candidates) {
            if (!TradeSight.visible(p, drop) || drop.getOwner() != partner || drop.getItem().is(Items.GOLD_INGOT)) continue;
            reward = drop;
            offer = drop.getItem().copy();
            previous = count(p);
            detail = "collecting piglin barter";
            break;
        }
        return Outcome.RUNNING;
    }

    private int count(EntityPlayerMPFake p) {
        return p.getInventory().getNonEquipmentItems().stream()
                .filter(stack -> ItemStack.isSameItemSameComponents(stack, offer)).mapToInt(ItemStack::getCount).sum();
    }

    private Outcome collect(EntityPlayerMPFake p) {
        if (reward.isRemoved() && count(p) >= previous + offer.getCount()) {
            detail = "bartered one gold ingot for " + offer.getCount() + " "
                    + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(offer.getItem()).getPath();
            return Outcome.SUCCESS;
        }
        if (!TradeSight.visible(p, reward) || !ItemStack.matches(offer, reward.getItem()))
            return fail("lost sight of return after paying");
        if (reward.onGround() && p.distanceToSqr(reward) > 0.65) {
            var move = route.tick(p, reward.position(), 0.6);
            if (move != Navigator.Result.WALKING && move != Navigator.Result.ARRIVED)
                return fail("barter landed out of safe reach");
        }
        return Outcome.RUNNING;
    }

    private Outcome fail(String cause) { detail = cause; return Outcome.FAILED; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) { route.stop(p); claims.release(this); }
}
