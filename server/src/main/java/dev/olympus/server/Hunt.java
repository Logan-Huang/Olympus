package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.animal.rabbit.Rabbit;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A short, single-target food run, with the same attack checks used by melee defense. */
final class Hunt implements Skill {
    static final class Supplies {
        private final Map<Agent, Integer> huntAfter = new HashMap<>();
        private final Map<Agent, Integer> cookAfter = new HashMap<>();
        private final Map<Agent, Integer> pantryAfter = new HashMap<>();

        Civilization.Decision choose(Agent a, EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean defense) {
            int tick = p.level().getServer().getTickCount();
            int meals = Provisions.count(p);
            var pack = p.getInventory();
            int meat = raw(p);
            boolean miner = Civilization.miner(a);
            int reserve = MealPolicy.reserve(miner, miner && FieldKit.advancedPick(p));
            if (meat > 0 && meals < Math.max(4, reserve) && tick >= cookAfter.getOrDefault(a, 0)) {
                int batch = miner ? reserve : town.completed().isEmpty() ? 3 : 6;
                var cooking = MealRequests.cooking(tasks, p, batch);
                cookAfter.put(a, tick + 120);
                if (cooking != null) {
                    return new Civilization.Decision(new Civilization.Goal("Cook provisions", List.of("Use an available furnace"),
                            0, meat + " raw portions", ""), cooking);
                }
            }
            if (tick >= pantryAfter.getOrDefault(a, 0) && p.onGround() && Farm.ready(p)) {
                pantryAfter.put(a, tick + 100);
                int rations = meals == 0 ? 0 : Pantry.count(p);
                Skill visit = miner && rations < reserve ? Pantry.collect(a, p, tasks, reserve - rations, false) : null;
                boolean taking = visit != null;
                if (!taking) visit = Pantry.share(a, p, tasks, rations - reserve,
                        VillageWork.grower(a) ? 0 : RiversideGarden.seeds(p));
                if (visit != null) {
                    pantryAfter.put(a, tick + 600);
                    return new Civilization.Decision(new Civilization.Goal(taking
                            ? "Pack food for the mine" : "Stock the shared pantry", List.of("Visit the crew chest"),
                            0, meals + " meals in pack", ""), visit);
                }
                if (meat >= 2 && meals == 0 && (miner ? reserve > 2 : !town.completed().isEmpty())) {
                    var field = FoodTrip.prepare(a, p, tasks, town);
                    if (field != null) {
                        pantryAfter.put(a, tick + 1800);
                        return new Civilization.Decision(new Civilization.Goal("Cook provisions",
                                List.of("Cook the haul", "Pack the field furnace"), 0, meat + " raw portions", ""), field);
                    }
                }
            }
            if (!defense || p.getHealth() <= 10 || p.getFoodData().getFoodLevel() <= 6
                    || tick < huntAfter.getOrDefault(a, 0) || pack.getFreeSlot() < 0
                    || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 12000L) return null;
            huntAfter.put(a, tick + 120);
            boolean wool = !miner && !town.completed().isEmpty() && wool(p) < 3 && (a.slot().equals("Athena")
                    || a.slot().equals("Hermes") || a.slot().equals("Atlas") || a.slot().equals("Artemis"));
            boolean hungry = meals + meat < 3;
            if (!hungry && !wool || !miner && !axe(p)) return null;
            var job = miner ? forMine(p, tasks.claims(), town) : find(p, tasks.claims(), town, wool, hungry, false);
            if (job == null && miner && meals + meat == 0) {
                var back = HerdWalk.start(p, tasks.claims(), town);
                if (back == null) return null;
                huntAfter.put(a, tick + 2400);
                return new Civilization.Decision(new Civilization.Goal("Gather food for the mine",
                        List.of("Walk back to a herd", "Take one animal", "Collect the drops"), 0, "no meals in the pack", ""), back);
            }
            if (job == null) return null;
            huntAfter.put(a, tick + 700);
            return new Civilization.Decision(new Civilization.Goal(job.target instanceof Sheep ? "Gather wool and mutton" : "Gather food",
                    List.of("Approach one wild adult", "Time an axe strike", "Collect the drops"), 0,
                    meals + " meals and " + wool(p) + " wool", ""), job);
        }
    }

    /** A miner looks as far as somebody hungry does. It gets to look only a few times before it goes down. */
    private static final int PACK_RANGE = 48;

    private final Animal target;
    private final Meat meat;
    private final Claims claims;
    private final Settlement town;
    private final boolean recovery;
    private final Navigator navigator = new Navigator();
    private int ticks, initial, swings, collecting;
    private boolean jumped;
    private Vec3 drop;
    private Vec3 lastSeen;
    private int obscured;
    private ItemEntity portion;
    /** How far this trip was allowed to look. */
    private int reach = 28;
    /** A miner need not wait for an axe. Some get one only after 4,000 ticks, long after they walked past the last herd. */
    private boolean unarmed;
    /** The navigator refuses anything beyond 32 blocks. Up to there it is an ordinary walk to where the animal stood. */
    private static final double FAR = 28, NEAR = 14;
    private Walk approach;

    private Hunt(Animal target, Claims claims, Settlement town, boolean recovery) {
        this.target = target;
        this.meat = meat(target);
        this.claims = claims;
        this.town = town;
        this.recovery = recovery;
    }

    /** A missing bed or bookshelf is one order for a visible wild adult. Keep
     * the full food hunt's animal, enclosure, reserve, daylight and combat checks. */
    static Hunt forRoom(EntityPlayerMPFake p, Claims claims, Settlement town, boolean wool) {
        if (!axe(p) || !p.onGround() || p.getInventory().getFreeSlot() < 0
                || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 12000L) return null;
        var herd = new ArrayList<Animal>();
        p.level().getEntities(EntityTypeTest.forClass(Animal.class), p.getBoundingBox().inflate(28),
                a -> wool ? a instanceof Sheep sheep && sheep.getColor() == net.minecraft.world.item.DyeColor.WHITE
                        && !sheep.isSheared() : a instanceof Cow, herd, 12);
        herd.removeIf(a -> !allowed(p, a, claims, town));
        herd.sort(Comparator.comparingDouble(p::distanceToSqr));
        for (var animal : herd) {
            var job = new Hunt(animal, claims, town, false);
            if (claims.reserveAnimal(animal.getUUID(), job)) return job;
        }
        return null;
    }

    /**
     * What a miner takes along before the first stair. Nothing grazes down there, and at 17 food a wound stays open.
     * From a herd only, with two of the kind left standing in sight, and over ground checked for the walk.
     */
    static Hunt forMine(EntityPlayerMPFake p, Claims claims, Settlement town) {
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.getInventory().getFreeSlot() < 0 || range(p, false) == 0)
            return null;
        var herd = new ArrayList<Animal>();
        p.level().getEntities(EntityTypeTest.forClass(Animal.class), p.getBoundingBox().inflate(PACK_RANGE, 8, PACK_RANGE),
                animal -> animal.isAlive() && !animal.isBaby() && meat(animal) != null, herd, 32);
        herd.removeIf(animal -> !allowed(p, animal, claims, town, PACK_RANGE));
        var seen = new java.util.EnumMap<Meat, Integer>(Meat.class);
        for (var animal : herd) seen.merge(meat(animal), 1, Integer::sum);
        herd.removeIf(animal -> HuntEthics.spare(seen.get(meat(animal))) || !meat(animal).fits(p));
        herd.sort(Comparator.comparingDouble(animal -> p.distanceTo(animal) - 8 * HuntEthics.value(species(animal))));
        for (var animal : herd.subList(0, Math.min(3, herd.size()))) {
            if (!claims.salvage.safePath(p, animal.position())) continue;
            var job = new Hunt(animal, claims, town, false);
            job.reach = PACK_RANGE;
            job.unarmed = !axe(p);
            if (claims.reserveAnimal(animal.getUUID(), job)) return job;
        }
        return null;
    }

    static Hunt forMeal(EntityPlayerMPFake p, Claims claims, Settlement town) {
        return find(p, claims, town, false, true, true);
    }

    /** A long food trip chose this animal from its own fresh view. Keep every emergency hunt check. */
    static Hunt chase(EntityPlayerMPFake p, Claims claims, Settlement town, Animal animal) {
        if (range(p, true) == 0 || !p.onGround() || p.isInLiquid() || !allowed(p, animal, claims, town, range(p, true))
                || !meat(animal).fits(p) || MeleeDefense.defenseWeapon(p, animal) < 0
                || !claims.salvage.safePath(p, animal.position())) return null;
        var job = new Hunt(animal, claims, town, true);
        job.lastSeen = animal.position();
        return claims.reserveAnimal(animal.getUUID(), job) ? job : null;
    }

    /** The ordinary food species only, by name. Null for anything a hunter never takes. */
    static String species(Animal a) {
        var kind = meat(a);
        return kind == null ? null : switch (kind) {
            case BEEF -> "cow";
            case PORK -> "pig";
            case MUTTON -> "sheep";
            case CHICKEN -> "chicken";
            case RABBIT -> "rabbit";
        };
    }

    /** Every protection, pen, yard, claim, house and sight check used by the hunt itself. */
    static boolean eligible(EntityPlayerMPFake p, Animal a, Claims claims, Settlement town, int range) {
        return allowed(p, a, claims, town, range);
    }

    /** Someone's animal: named, leashed, kept, protected, in a yard, by a house or behind a visible fence.
     * Kept animals are never breeding stock for the wild-herd count, and never targets. */
    static boolean kept(EntityPlayerMPFake p, Animal a, Claims c, Settlement town) {
        var pos = a.blockPosition();
        if (a.hasCustomName() || a.isLeashed() || a.isPersistenceRequired() || a.isVehicle() || p.isAlliedTo(a)
                || !Protection.permits(p, pos) || c.inYard(pos) || c.building(pos)) return true;
        for (var home : town.completed()) {
            if (pos.distSqr(new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2)) < 16*16)
                return true;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(pos.relative(side, 4)).add(0, 0.6, 0), Sight.VIEW);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) continue;
            var state = p.level().getBlockState(hit.getBlockPos());
            if (state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.WALLS)) return true;
        }
        return false;
    }

    /** Raw meat from the five ordinary food animals. */
    static int rawMeat(EntityPlayerMPFake p) { return raw(p); }

    /** A location and identity may be shared. The recipient needs independent
     * sight, equipment, an unclaimed animal and the ordinary hunt limits. */
    static Animal witness(EntityPlayerMPFake p, Claims claims, Settlement town, java.util.UUID expected) {
        int range = expected == null ? 40 : 28;
        var herd = new ArrayList<Animal>();
        p.level().getEntities(EntityTypeTest.forClass(Animal.class), p.getBoundingBox().inflate(range),
                animal -> animal.isAlive() && !animal.isBaby(), herd, 16);
        return herd.stream().filter(a -> !(a instanceof Chicken) && (expected == null || expected.equals(a.getUUID()))
                && Math.abs(p.getY() - a.getY()) <= 6 && allowed(p, a, claims, town, range))
                .min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
    }

    static Hunt reported(EntityPlayerMPFake p, Claims claims, Settlement town, java.util.UUID id) {
        if (!axe(p) || !p.onGround() || p.getInventory().getFreeSlot() < 0
                || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 12000L) return null;
        var seen = witness(p, claims, town, id);
        if (seen == null) return null;
        var job = new Hunt(seen, claims, town, false);
        return claims.reserveAnimal(id, job) ? job : null;
    }

    private static Hunt find(EntityPlayerMPFake p, Claims claims, Settlement town,
                             boolean wool, boolean hungry, boolean recovery) {
        int range = range(p, recovery);
        if (range == 0 || !p.onGround() || p.isInLiquid() || p.isOnFire() || !p.isAlive()
                || !recovery && (!axe(p) || p.getInventory().getFreeSlot() < 0)) return null;
        var herd = new ArrayList<Animal>();
        p.level().getEntities(EntityTypeTest.forClass(Animal.class), p.getBoundingBox().inflate(range, 6, range),
                animal -> animal.isAlive() && !animal.isBaby() && meat(animal) != null, herd, 24);
        herd.removeIf(animal -> !hungry && !(animal instanceof Sheep)
                || animal instanceof Chicken && p.getInventory().countItem(Items.CHICKEN) > 0
                || recovery && Math.abs(animal.getY() - p.getY()) > 4 || !allowed(p, animal, claims, town, range));
        herd.sort(Comparator.comparingDouble(animal -> p.distanceToSqr(animal)
                - (wool && animal instanceof Sheep ? 200 : 0)
                + (animal instanceof Chicken ? 256 : animal instanceof Rabbit ? 144 : 0)));
        for (var animal : herd) {
            if (!meat(animal).fits(p) || recovery && (MeleeDefense.defenseWeapon(p, animal) < 0
                    || !claims.salvage.safePath(p, animal.position()))) continue;
            var job = new Hunt(animal, claims, town, recovery);
            if (claims.reserveAnimal(animal.getUUID(), job)) return job;
        }
        return null;
    }

    private static int range(EntityPlayerMPFake p, boolean recovery) {
        boolean day = Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        if (day) return recovery ? 48 : 28;
        return recovery && p.getFoodData().getFoodLevel() <= 6 ? 14 : 0;
    }

    private enum Meat {
        MUTTON(Items.MUTTON, Items.COOKED_MUTTON), BEEF(Items.BEEF, Items.COOKED_BEEF),
        PORK(Items.PORKCHOP, Items.COOKED_PORKCHOP), CHICKEN(Items.CHICKEN, Items.COOKED_CHICKEN),
        RABBIT(Items.RABBIT, Items.COOKED_RABBIT);

        final Item raw, cooked;
        Meat(Item raw, Item cooked) { this.raw = raw; this.cooked = cooked; }
        int count(EntityPlayerMPFake p) {
            return p.getInventory().countItem(raw) + p.getInventory().countItem(cooked);
        }
        boolean fits(EntityPlayerMPFake p) { return MenuActions.hasRoom(p, new ItemStack(raw)); }
        boolean matches(ItemStack stack) {
            return stack.getComponentsPatch().isEmpty() && (stack.is(raw) || stack.is(cooked));
        }
    }

    private static Meat meat(Animal a) {
        if (a.getClass() == Cow.class && a.getType() == EntityTypes.COW) return Meat.BEEF;
        if (a.getClass() == Sheep.class && a.getType() == EntityTypes.SHEEP) return Meat.MUTTON;
        if (a.getClass() == Pig.class && a.getType() == EntityTypes.PIG
                && a.getItemBySlot(EquipmentSlot.SADDLE).isEmpty()) return Meat.PORK;
        if (a instanceof Chicken bird && a.getClass() == Chicken.class && a.getType() == EntityTypes.CHICKEN
                && !bird.isChickenJockey()) return Meat.CHICKEN;
        if (a instanceof Rabbit rabbit && a.getClass() == Rabbit.class && a.getType() == EntityTypes.RABBIT
                && rabbit.getVariant() != Rabbit.Variant.EVIL) return Meat.RABBIT;
        return null;
    }

    private static int raw(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        return inv.countItem(Items.MUTTON) + inv.countItem(Items.PORKCHOP) + inv.countItem(Items.BEEF)
                + inv.countItem(Items.CHICKEN) + inv.countItem(Items.RABBIT);
    }

    private static int wool(EntityPlayerMPFake p) {
        return p.getInventory().getNonEquipmentItems().stream().filter(s -> s.is(ItemTags.WOOL))
                .mapToInt(s -> s.getCount()).sum();
    }

    static boolean axe(EntityPlayerMPFake p) {
        int slot = MeleeDefense.weapon(p, false);
        return slot >= 0 && p.getInventory().getItem(slot).is(ItemTags.AXES);
    }

    private static boolean allowed(EntityPlayerMPFake p, Animal a, Claims c, Settlement town) {
        return allowed(p, a, c, town, 28);
    }

    private static boolean allowed(EntityPlayerMPFake p, Animal a, Claims c, Settlement town, int range) {
        if (meat(a) == null || a.getAge() != 0) return false;
        var pos = a.blockPosition();
        if (a.level() != p.level() || !a.isAlive() || a.isInvisibleTo(p) || a.isBaby() || a.isInLove()
                || a.hasCustomName() || a.isVehicle() || a.isPassenger() || a.isLeashed() || a.isInLiquid()
                || a.isPersistenceRequired() || p.isAlliedTo(a) || !p.canAttack(a) || !a.isPickable()
                || p.distanceToSqr(a) > range * range || !NavigationTerrain.loaded(p.level(), p.blockPosition(), pos)
                || !p.hasLineOfSight(a) || !Protection.permits(p, pos) || !Protection.permits(p, p.blockPosition())
                || !p.level().getWorldBorder().isWithinBounds(a.getBoundingBox()) || c.inYard(pos) || c.building(pos)) return false;
        for (var home : town.completed()) {
            if (pos.distSqr(new BlockPos(home.x() + home.width() / 2, home.y(), home.z() + home.depth() / 2)) < 16*16)
                return false;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(pos.relative(side, 4)).add(0, 0.6, 0), Sight.VIEW);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) continue;
            var state = p.level().getBlockState(hit.getBlockPos());
            if (state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.WALLS)) return false;
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > (recovery || reach > 28 ? 720 : 360) || p.isInLiquid() || p.isOnFire() || p.isUsingItem() || !p.isAlive()
                || !recovery && (p.getHealth() <= 10 || p.getFoodData().getFoodLevel() <= 6)
                || p.containerMenu != p.inventoryMenu) return Outcome.FAILED;
        if (drop != null) return collect(p);
        if (approach != null || p.distanceToSqr(target) > FAR * FAR && p.hasLineOfSight(target)) return approach(p);
        int reach = recovery ? range(p, true) : range(p, false) == 0 ? 0 : this.reach;
        // A tree can briefly hide an animal on a long food trip. Walk only
        // toward the last witnessed point, never its unseen current position.
        // A fresh sighting must pass all the ordinary checks before any swing.
        if (lastSeen != null && !p.hasLineOfSight(target)) {
            var spot = BlockPos.containing(lastSeen);
            if (++obscured > 50 || reach == 0 || !target.isAlive() || target.isInvisibleTo(p)
                    || !Protection.permits(p, p.blockPosition()) || !Protection.permits(p, spot)
                    || claims.inYard(spot) || claims.building(spot)
                    || p.position().distanceToSqr(lastSeen) > 16 * 16 || !claims.salvage.safePath(p, lastSeen))
                return Outcome.FAILED;
            return walk(p, lastSeen, 1.75);
        }
        if (reach == 0 || !allowed(p, target, claims, town, reach) || !meat.fits(p)
                || swings >= (recovery || unarmed ? 16 : 3) || !recovery && !unarmed && !axe(p)
                || recovery && (Math.abs(target.getY() - p.getY()) > 4
                || ticks % 10 == 1 && !claims.salvage.safePath(p, target.position()))) return Outcome.FAILED;
        if (lastSeen != null) lastSeen = target.position();
        int slot = recovery ? MeleeDefense.defenseWeapon(p, target) : MeleeDefense.weapon(p, false);
        if (slot < 0) return Outcome.FAILED;
        if (slot != p.getInventory().getSelectedSlot() && !Craft.select(p, slot)) return Outcome.FAILED;
        if (!jumped && p.distanceToSqr(target) > 2.15 * 2.15) return walk(p, target.position(), 1.75);
        navigator.stop(p);
        if (!Navigator.face(p, target.getBoundingBox().getCenter(), 36f)) return Outcome.RUNNING;
        if (p.onGround() && jumped) jumped = false;
        var held = p.getMainHandItem();
        if (!(held.is(ItemTags.AXES) || (recovery || unarmed) && held.isEmpty() || recovery && held.is(ItemTags.SWORDS))
                || p.cannotAttackWithItem(held, 0) || p.getAttackStrengthScale(0) < 1
                || target.hurtTime > 0 || !p.isWithinAttackRange(held, target.getBoundingBox(), 0)) return Outcome.RUNNING;
        if (!p.onGround() && (p.fallDistance <= 0 || p.getDeltaMovement().y >= 0)) return Outcome.RUNNING;
        if (EntityReach.aim(p, target) == null) return Outcome.RUNNING;
        if (p.onGround() && p.getDeltaMovement().horizontalDistance() > 0.05) return Outcome.RUNNING;
        if (!recovery && !held.isEmpty() && p.onGround() && MeleeDefense.canJump(p, target)) {
            jumped = true;
            Survival.inputs(p).stopMovement().start(ActionType.JUMP, Action.once());
            return Outcome.RUNNING;
        }
        float health = target.getHealth();
        initial = meat.count(p);
        var last = target.position();
        boolean descent = !p.onGround() && p.fallDistance > 0 && !p.isSprinting();
        p.connection.handleAttack(new ServerboundAttackPacket(target.getId()));
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        var hit = target.getLastDamageSource(0);
        if (hit == null || hit.getDirectEntity() != p || target.getHealth() >= health) return Outcome.FAILED;
        swings++;
        jumped = false;
        if (!target.isAlive()) drop = last;
        Olympus.LOG.info("event=hunt agent={} descending={} damage={} defeated={}", p.getScoreboardName(),
                descent, health - target.getHealth(), drop != null);
        return Outcome.RUNNING;
    }

    private Outcome approach(EntityPlayerMPFake p) {
        if (approach == null) {
            var at = target.blockPosition();
            approach = recovery ? Walk.toSafety(p, at, NEAR) : new Walk(at, NEAR).surfaceTrip(p.blockPosition());
        }
        var result = approach.tick(p);
        if (result == Outcome.RUNNING) return result;
        approach.stop(p);
        approach = null;
        // Everything is checked again from here, starting with a clear view.
        if (lastSeen != null && p.hasLineOfSight(target)) lastSeen = target.position();
        return result == Outcome.SUCCESS ? Outcome.RUNNING : Outcome.FAILED;
    }

    // Wool, feathers and leather are extra drops. They never prove the meal was retrieved.
    private Outcome collect(EntityPlayerMPFake p) {
        if (meat.count(p) > initial) return Outcome.SUCCESS;
        if (++collecting > 110) return Outcome.FAILED;
        if (portion == null || !portion.isAlive()) {
            var drops = new ArrayList<ItemEntity>();
            p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), AABB.ofSize(drop, 8, 6, 8),
                    e -> meat.matches(e.getItem()) && Provisions.visible(p, e) && !claims.salvage.protectedDrop(e),
                    drops, 8);
            portion = drops.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(drop))).orElse(null);
        }
        if (portion != null) {
            if (!meat.matches(portion.getItem()) || !Provisions.visible(p, portion)
                    || claims.salvage.protectedDrop(portion) || !claims.salvage.safe(p, portion)
                    || !MenuActions.hasRoom(p, portion.getItem().copyWithCount(1))) return Outcome.FAILED;
            if (p.getBoundingBox().inflate(1, .5, 1).intersects(portion.getBoundingBox())) {
                navigator.stop(p);
                return Outcome.RUNNING;
            }
        }
        return walk(p, portion == null ? drop : portion.position(), .45);
    }

    private Outcome walk(EntityPlayerMPFake p, Vec3 target, double range) {
        var result = recovery ? navigator.recover(p, target, range) : navigator.tick(p, target, range);
        return result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED ? Outcome.RUNNING : Outcome.FAILED;
    }

    boolean awaitingPickup() { return drop != null; }

    @Override public String detail() { return drop == null ? "hunting for provisions" : "collecting meat and wool"; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (approach != null) approach.stop(p);
        navigator.stop(p);
        claims.release(this);
    }
}
