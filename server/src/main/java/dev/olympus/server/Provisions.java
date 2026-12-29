package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;

/** Pick up unowned, visible food or seeds. Pick berries from the side and leave the bush in place. */
final class Provisions implements Skill {
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private final Navigator navigator = new Navigator();
    private final Claims claims;
    private final boolean urgent;
    private boolean seeds;
    private boolean lastResort;
    private int initial = -1;
    private int age;
    private ItemEntity fruit;
    private BlockPos bush;
    private boolean harvested;
    private boolean beside;
    private boolean raised;

    Provisions(Claims claims, boolean urgent) { this.claims = claims; this.urgent = urgent; }

    static Provisions seedDrop(Claims claims, EntityPlayerMPFake p) {
        var drop = nearby(p, 12, true, false);
        if (drop == null) return null;
        var trip = new Provisions(claims, false);
        trip.seeds = true;
        trip.fruit = drop;
        return trip;
    }

    static int rawValue(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) return 0;
        return stack.is(Items.BEEF) || stack.is(Items.PORKCHOP) || stack.is(Items.RABBIT) ? 3
                : stack.is(Items.MUTTON) || stack.is(Items.SALMON) || stack.is(Items.COD) ? 2
                : stack.is(Items.POTATO) || stack.is(Items.TROPICAL_FISH) ? 1 : 0;
    }

    /** Only for critical hunger after the rescue window. Never count uncooked ingredients as ready meals. */
    static int emergencySlot(EntityPlayerMPFake p) {
        int best = -1, score = 0;
        for (int slot = 0; slot < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; slot++) {
            var stack = p.getInventory().getItem(slot);
            int value = rawValue(stack);
            if (value > score) { best = slot; score = value; }
        }
        return best;
    }

    // Raw poultry can give Hunger. It is never a shared ration or a routine snack.
    static int lastChicken(EntityPlayerMPFake p) { return lastChicken(p, false); }

    static int lastChicken(EntityPlayerMPFake p, boolean overdue) {
        if (p.getFoodData().getFoodLevel() != 0 && !overdue) return -1;
        for (int i = 0; i < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(Items.CHICKEN) && stack.getComponentsPatch().isEmpty()) return i;
        }
        return -1;
    }

    static int count(EntityPlayerMPFake p) {
        int total = 0;
        for (var s : p.getInventory().getNonEquipmentItems()) if (Reflexes.edible(s)) total += s.getCount();
        return total;
    }

    static ItemEntity nearby(EntityPlayerMPFake p, int distance) {
        return nearby(p, distance, false, false);
    }

    static Provisions rescueDrop(EntityPlayerMPFake p, Claims claims) {
        return rescueDrop(p, claims, false);
    }

    static Provisions rescueDrop(EntityPlayerMPFake p, Claims claims, boolean overdue) {
        var item = nearby(p, 24, false, true, overdue);
        if (item == null || !claims.salvage.safe(p, item)) return null;
        var run = new Provisions(claims, true);
        run.lastResort = overdue;
        run.fruit = item;
        return run;
    }

    /** Before leaving for a site, accept only a pickup in contact or a ripe bush within one step. */
    static Provisions atHand(EntityPlayerMPFake p, Claims claims) {
        var drop = nearby(p, 2, false, false);
        if (drop != null && !drop.hasPickUpDelay() && !claims.salvage.protectedDrop(drop)
                && p.getBoundingBox().inflate(1, .5, 1).intersects(drop.getBoundingBox()) && claims.salvage.safe(p, drop)) {
            var run = new Provisions(claims, false);
            run.fruit = drop;
            return run;
        }
        if (p.getInventory().getFreeSlot() < 0) return null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var pos = p.blockPosition().relative(side);
            if (claims.inYard(pos) || !claims.availableStation(p, pos) || !ripe(p, pos, claims)
                    || !claims.salvage.safePath(p, Vec3.atBottomCenterOf(pos))
                    || Sight.aim(p, pos, Vec3.atCenterOf(pos)) == null) continue;
            var run = new Provisions(claims, false);
            run.bush = pos;
            run.beside = true;
            return run;
        }
        return null;
    }

    static Provisions berries(EntityPlayerMPFake p, Claims claims) {
        for (int i = 0; i < 81; i++) {
            var pos = p.blockPosition().offset(i % 9 - 4, 0, i / 9 - 4);
            if (!ripe(p, pos, claims)) continue;
            var trip = new Provisions(claims, true);
            trip.bush = pos;
            return trip;
        }
        return null;
    }

    private static boolean ripe(EntityPlayerMPFake p, BlockPos pos, Claims claims) {
        if (!p.isWithinBlockInteractionRange(pos, 0) || !Protection.permits(p, pos)
                || !Sight.sees(p, pos) || claims.building(pos)) return false;
        var state = p.level().getBlockState(pos);
        return state.is(Blocks.SWEET_BERRY_BUSH) && state.getValue(SweetBerryBushBlock.AGE) >= 2;
    }

    // One remembered sighting after the level scan. Only use a bush whose center is already
    // inside the pickup box, with the patient entirely outside the thorns.
    private BlockPos raisedSighting(EntityPlayerMPFake p) {
        if (!urgent || seeds || bush != null || p.isPassenger() || !Protection.permits(p, p.blockPosition())) return null;
        var pos = claims.vision.locate(p, "sweet_berry_bush", claims);
        if (!raisedContact(p.blockPosition(), p.getBoundingBox(), pos)
                || claims.inYard(pos) || !claims.availableStation(p, pos) || claims.harvesting(p, pos)
                || !Protection.permits(p, pos.below()) || claims.building(pos.below())
                || !claims.availableStation(p, pos.below())
                || !claims.salvage.safePath(p, Vec3.atBottomCenterOf(pos))) return null;
        return pos;
    }

    static boolean raisedContact(BlockPos feet, AABB body, BlockPos pos) {
        return pos != null && pos.getY() == feet.getY() + 1 && feet.above().distManhattan(pos) == 1
                && !body.intersects(new AABB(pos)) && body.inflate(1, .5, 1).contains(Vec3.atCenterOf(pos));
    }

    static ItemEntity witnessedMeal(EntityPlayerMPFake p) {
        var item = nearby(p, 24, false, true);
        return item != null && (Reflexes.edible(item.getItem()) || rawValue(item.getItem()) >= 2)
                && Protection.permits(p, item.blockPosition()) ? item : null;
    }

    private static ItemEntity nearby(EntityPlayerMPFake p, int distance, boolean seeds, boolean urgent) {
        return nearby(p, distance, seeds, urgent, false);
    }

    private static ItemEntity nearby(EntityPlayerMPFake p, int distance, boolean seeds, boolean urgent, boolean overdue) {
        var items = new ArrayList<ItemEntity>();
        boolean starving = urgent && !seeds && (p.getFoodData().getFoodLevel() == 0 || overdue);
        p.level().getEntities(ITEMS, p.getBoundingBox().inflate(distance), Entity::isAlive, items, 32);
        return items.stream().filter(item -> useful(item, seeds, urgent, starving) && p.distanceToSqr(item) <= distance * distance
                        && (!urgent || Math.abs(p.getY() - item.getY()) <= 4) && visible(p, item)
                        && MenuActions.hasRoom(p, item.getItem().copyWithCount(1)))
                .min(Comparator.comparingInt((ItemEntity item) -> item.getItem().is(Items.ROTTEN_FLESH) ? 3
                                : item.getItem().is(Items.CHICKEN) ? 2
                                : rawValue(item.getItem()) > 0 ? 1 : 0)
                        .thenComparingDouble(item -> p.distanceToSqr(item))).orElse(null);
    }

    private static boolean useful(ItemEntity drop, boolean seeds, boolean urgent, boolean starving) {
        var stack = drop.getItem();
        if (seeds) return stack.is(Items.WHEAT_SEEDS) && stack.getComponentsPatch().isEmpty();
        return Reflexes.edible(stack) || urgent && rawValue(stack) > 0
                || starving && (stack.is(Items.CHICKEN) || stack.is(Items.ROTTEN_FLESH))
                && stack.getComponentsPatch().isEmpty();
    }

    private int stock(EntityPlayerMPFake p) {
        if (raised) return p.getInventory().countItem(Items.SWEET_BERRIES);
        if (seeds) return p.getInventory().countItem(Items.WHEAT_SEEDS);
        int meals = count(p);
        if (urgent) for (var item : p.getInventory().getNonEquipmentItems())
            if (rawValue(item) > 0 || item.is(Items.CHICKEN) || item.is(Items.ROTTEN_FLESH)) meals += item.getCount();
        return meals;
    }

    static boolean visible(EntityPlayerMPFake p, ItemEntity item) {
        return item.isAlive() && item.level() == p.level() && !item.isInvisibleTo(p)
                && NavigationTerrain.loaded(p.level(), p.blockPosition(), item.blockPosition())
                && !Protection.blocked(p.level(), item.blockPosition()) && p.hasLineOfSight(item)
                && Salvage.unclaimed(item);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        int total = stock(p);
        if (initial < 0) initial = total;
        if (total > initial) return Outcome.SUCCESS;
        if (++age > 260 || p.isInLiquid() || p.isOnFire() || p.isUsingItem() || !p.isAlive()
                || p.containerMenu != p.inventoryMenu) return Outcome.FAILED;
        // Wait for vanilla pickup. Never climb into a bush to chase scattered fruit.
        if (raised) return p.onGround() && age < 30 ? Outcome.RUNNING : Outcome.FAILED;
        if (fruit == null && (age == 1 && !beside || harvested))
            fruit = nearby(p, beside ? 2 : urgent ? 8 : 12, seeds, urgent);
        if (fruit != null) {
            if (!visible(p, fruit) || !useful(fruit, seeds, urgent, lastResort || p.getFoodData().getFoodLevel() == 0)
                    || claims.salvage.protectedDrop(fruit)
                    || !MenuActions.hasRoom(p, fruit.getItem().copyWithCount(1))) return Outcome.FAILED;
            if (p.getBoundingBox().inflate(1, 0.5, 1).intersects(fruit.getBoundingBox())) {
                navigator.stop(p);
                return Outcome.RUNNING;
            }
            var result = urgent ? navigator.retreat(p, fruit.position()) : navigator.tick(p, fruit.position(), 0.55);
            return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED
                    ? Outcome.RUNNING : Outcome.FAILED;
        }
        if (harvested) return age < 30 ? Outcome.RUNNING : Outcome.FAILED;
        if (p.getInventory().getFreeSlot() < 0) return Outcome.FAILED;
        if (!p.onGround()) return Outcome.RUNNING;
        for (int i = 0; i < 8; i++) {
            int index = (age - 1) * 8 + i;
            if (index > 81) return Outcome.FAILED;
            var pos = index == 81 ? raisedSighting(p)
                    : bush != null ? bush : p.blockPosition().offset(index % 9 - 4, 0, index / 9 - 4);
            if (pos == null) return Outcome.FAILED;
            if (!ripe(p, pos, claims)) {
                if (bush != null) return Outcome.FAILED;
                continue;
            }
            var hit = Sight.aim(p, pos, Vec3.atCenterOf(pos));
            if (hit == null || !claims.acquire(p, pos, this)) {
                if (bush != null) return Outcome.FAILED;
                continue;
            }
            int slot = p.getInventory().getFreeSlot();
            if (!Craft.select(p, slot) || !p.getMainHandItem().isEmpty()) return Outcome.FAILED;
            if (index == 81) {
                navigator.stop(p);
                raised = true;
                initial = stock(p);
            }
            bush = pos;
            UseBlock.click(p, hit);
            var now = p.level().getBlockState(bush);
            if (!now.is(Blocks.SWEET_BERRY_BUSH) || now.getValue(SweetBerryBushBlock.AGE) != 1)
                return Outcome.FAILED;
            harvested = true;
            break;
        }
        return Outcome.RUNNING;
    }

    @Override public String detail() {
        if (seeds) return "collecting a visible drop";
        return fruit != null || bush != null ? "collecting food" : "looking for food";
    }

    @Override public void stop(EntityPlayerMPFake p) {
        navigator.stop(p);
        claims.release(this);
    }
}
