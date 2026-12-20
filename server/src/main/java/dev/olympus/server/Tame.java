package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.feline.Cat;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Track one visible wild animal. An offer can fail by chance. Ownership and consumption must both change. */
final class Tame implements Skill {
    private record Bait(String species, String label, List<Item> items) {
        int slot(EntityPlayerMPFake p) {
            for (var item : items) {
                int slot = Farm.slot(p, item);
                if (slot >= 0) return slot;
            }
            return -1;
        }
    }

    private static final Bait WOLF = new Bait("wolf", "bones", List.of(Items.BONE));
    private static final Bait CAT = new Bait("cat", "raw cod or salmon", List.of(Items.COD, Items.SALMON));
    private static final Bait PARROT = new Bait("parrot", "seeds",
            List.of(Items.WHEAT_SEEDS, Items.MELON_SEEDS, Items.PUMPKIN_SEEDS, Items.BEETROOT_SEEDS));
    private static final List<Bait> TYPES = List.of(WOLF, CAT, PARROT);
    private final String species;
    private final Claims claims;
    private final Navigator nav = new Navigator();
    private UUID target;
    private Vec3 origin;
    private int ticks;
    private int offers;
    private int next;
    private String detail;

    Tame(Claims claims, String species) {
        this.claims = claims;
        this.species = species;
        detail = "looking for a wild " + (species.equals("any") ? "companion" : species);
    }

    static int score(EntityPlayerMPFake player, String species) {
        if (find(player, species, null) != null) return 120;
        return TYPES.stream().anyMatch(b -> (species.equals("any") || species.equals(b.species))
                && b.slot(player) >= 0) ? 30 : 0;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 480 || !Farm.ready(p)) return fail("unsafe or out of time");
        if (origin == null) origin = p.position();
        if (p.position().distanceToSqr(origin) > 14 * 14) return fail("animal moved too far from our starting point");
        if (ticks < next) return Outcome.RUNNING;
        var pet = find(p, species, target);
        if (pet == null) {
            if (target != null) return fail("lost animal or ran out of treats after " + offers + " offers");
            for (var bait : TYPES) if (species.equals(bait.species) && bait.slot(p) < 0)
                return fail("bring " + bait.label);
            return fail("need a visible wild adult and suitable treats within 14 blocks");
        }
        var bait = bait(pet);
        if (bait == null) return fail("animal changed");
        target = pet.getUUID();
        claims.release(this);
        if (!claims.acquire(p, pet.blockPosition(), this)) return fail("animal already claimed");
        int slot = bait.slot(p);
        if (slot < 0 || p.getInventory().getSelectedSlot() != slot && !Craft.select(p, slot))
            return fail("cannot select " + bait.label);
        var held = p.getMainHandItem();
        if (!bait.items.contains(held.getItem()) || !held.getComponentsPatch().isEmpty())
            return fail("treat changed");
        boolean close = p.distanceToSqr(pet) <= 2.55 * 2.55 && p.isWithinEntityInteractionRange(pet, 0);
        if (bait == CAT && p.distanceToSqr(pet) <= 9 * 9) {
            // Sudden changes of view can frighten a cat even when the player is standing still.
            nav.stop(p);
            detail = "waiting with fish for a cat to approach";
            if (!turnGently(p, pet) || !close) return Outcome.RUNNING;
        } else if (!close) {
            detail = "approaching wild " + bait.species;
            var result = nav.tick(p, pet.position(), 1.9);
            return result == Navigator.Result.WALKING ? Outcome.RUNNING : fail("approach " + result);
        }
        nav.stop(p);
        if (!p.onGround()) return Outcome.RUNNING;
        var point = EntityReach.aim(p, pet);
        if (point == null || p.isShiftKeyDown()) return fail("interaction obstructed");
        var item = held.getItem();
        int before = p.getInventory().countItem(item);
        p.connection.handleInteract(new ServerboundInteractPacket(pet.getId(), InteractionHand.MAIN_HAND,
                point.subtract(pet.position()), false));
        if (p.getInventory().countItem(item) != before - 1) return fail("offer unconfirmed");
        offers++;
        if (pet.isTame() && pet.isOwnedBy(p)) {
            detail = "tamed a " + bait.species + " after " + offers + (offers == 1 ? " offer" : " offers");
            return Outcome.SUCCESS;
        }
        int limit = bait == PARROT ? 32 : 12;
        if (pet.isTame() || offers >= limit) return fail("no bond after " + offers + " offers");
        detail = "offered " + bait.label + " to a " + bait.species + " (" + offers + "/" + limit + ")";
        next = ticks + 12;
        return Outcome.RUNNING;
    }

    private static boolean turnGently(EntityPlayerMPFake p, TamableAnimal cat) {
        var delta = cat.getBoundingBox().getCenter().subtract(p.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        float pitch = (float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance()));
        float dx = Mth.wrapDegrees(yaw - p.getYRot());
        float dy = pitch - p.getXRot();
        Survival.inputs(p).look(p.getYRot() + Math.clamp(dx, -1.5f, 1.5f),
                p.getXRot() + Math.clamp(dy, -1.5f, 1.5f));
        p.setYHeadRot(p.getYRot());
        return Math.abs(dx) <= 1.5 && Math.abs(dy) <= 1.5;
    }

    private static TamableAnimal find(EntityPlayerMPFake p, String species, UUID id) {
        var animals = new ArrayList<TamableAnimal>();
        p.level().getEntities(EntityTypeTest.forClass(TamableAnimal.class), p.getBoundingBox().inflate(14),
                animal -> id == null || animal.getUUID().equals(id), animals, 12);
        TamableAnimal best = null;
        double nearest = 14 * 14;
        for (var pet : animals) {
            double distance = p.distanceToSqr(pet);
            if (distance > nearest || !pet.isAlive() || pet.isInvisibleTo(p)
                    || !NavigationTerrain.loaded(p.level(), p.blockPosition(), pet.blockPosition())
                    || !p.hasLineOfSight(pet) || !Protection.permits(p, pet.blockPosition())
                    || pet.isTame() || pet.getOwnerReference() != null || pet.isBaby() || pet.hasCustomName()
                    || pet.isPassenger() || pet.isVehicle() || pet.isLeashed()) continue;
            var bait = bait(pet);
            if (bait == null || !species.equals("any") && !species.equals(bait.species) || bait.slot(p) < 0)
                continue;
            nearest = distance;
            best = pet;
        }
        return best;
    }

    private static Bait bait(TamableAnimal animal) {
        if (animal.getClass() == Wolf.class && animal.getType() == EntityTypes.WOLF
                && !((Wolf) animal).isAngry()) return WOLF;
        if (animal.getClass() == Cat.class && animal.getType() == EntityTypes.CAT) return CAT;
        if (animal.getClass() == Parrot.class && animal.getType() == EntityTypes.PARROT) return PARROT;
        return null;
    }

    private Outcome fail(String reason) {
        detail = "tame " + species + " " + reason;
        return Outcome.FAILED;
    }

    @Override public int step() { return offers > 0 ? 2 : target == null ? 0 : 1; }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        nav.stop(p);
        claims.release(this);
    }
}
