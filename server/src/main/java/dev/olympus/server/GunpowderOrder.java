package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A finite local supply request. Count only real inventory, including previously held powder. Keeps its agent up after dark. */
final class GunpowderOrder implements Skill, NightWork {
    private static final EntityTypeTest<Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private static final EntityTypeTest<Entity, LivingEntity> LIVING = EntityTypeTest.forClass(LivingEntity.class);
    private final Claims claims;
    private final int goal;
    private final boolean allowBow;
    private final Navigator navigator = new Navigator();
    private final Set<UUID> missed = new HashSet<>();
    private ItemEntity pickup;
    private Creeper target;
    private int shots, flight, lastSeen;
    private boolean drawing;
    private int ticks, travel, held;
    private String status = "looking for unclaimed drops";

    GunpowderOrder(Claims claims, int count, boolean allowBow) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("Request 1 to 64 gunpowder");
        this.claims = claims;
        this.goal = count;
        this.allowBow = allowBow;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        int previous = held;
        held = p.getInventory().countItem(Items.GUNPOWDER);
        if (held >= goal) {
            status = "in my inventory";
            return Outcome.SUCCESS;
        }
        if (++ticks > 1200 || missed.size() >= 6) return fail("local search exhausted");
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire() || p.getHealth() < 16 || p.hurtTime > 0
                || p.getFoodData().getFoodLevel() < 12 || p.containerMenu != p.inventoryMenu
                || !Protection.permits(p, p.blockPosition())) return fail("unsafe to continue");
        var pack = p.getInventory();
        if (pack.getFreeSlot() < 0 && pack.getNonEquipmentItems().stream().noneMatch(s ->
                s.is(Items.GUNPOWDER) && s.getCount() < s.getMaxStackSize() && s.getComponentsPatch().isEmpty()))
            return fail("inventory full");
        if (p.isUsingItem() && !drawing) return fail("hands busy");
        var nearby = new ArrayList<LivingEntity>();
        p.level().getEntities(LIVING, p.getBoundingBox().inflate(31), Entity::isAlive, nearby, 24);
        if (nearby.size() == 24) return fail("too crowded to check the area");
        var enemies = new ArrayList<LivingEntity>();
        for (var e : nearby) if (e instanceof Enemy && visible(p, e)) {
            if (p.distanceToSqr(e) < 16 * 16) return fail("hostile nearby, keeping my distance");
            enemies.add(e);
        }
        if (target != null) {
            if (visible(p, target)) return shoot(p, nearby);
            if (drawing) return fail("lost sight, bow lowered");
            claims.release(this);
            target = null;
            lastSeen = ticks;
        }
        var items = new ArrayList<ItemEntity>();
        p.level().getEntities(ITEMS, p.getBoundingBox().inflate(Sight.RANGE), Entity::isAlive, items, 32);
        if (items.size() == 32) return fail("too many drops to check ownership");
        var owned = items.stream().filter(e -> visible(p, e) && !Salvage.unclaimed(e)).toList();
        if (pickup != null) {
            if (valid(p, pickup) && ++travel <= 180 && safeRoute(p, pickup, enemies, owned)) return collect(p);
            // Several small stacks can satisfy one order. Successful trips never spend the failure budget.
            releaseDrop(p, held <= previous);
        }
        items.sort(Comparator.comparingDouble((ItemEntity item) -> p.distanceToSqr(item)));
        for (var drop : items) {
            if (!valid(p, drop) || !safeRoute(p, drop, enemies, owned)
                    || !claims.reserveAnimal(drop.getUUID(), this)) continue;
            pickup = drop;
            travel = 0;
            return collect(p);
        }
        // Give a fresh drop time to become collectible. No wandering or closing on a hostile.
        if (ticks - lastSeen < 15) return Outcome.RUNNING;
        if (!allowBow) return fail("no safe drops, defense disabled");
        if (bow(p) < 0) return fail("no safe drops, need a bow and plain arrows");
        if (shots >= 6) return fail("six shots used, stopping");
        for (var e : nearby) {
            if (e instanceof Creeper c && visible(p, c) && safeTarget(p, c)
                    && claims.reserveAnimal(c.getUUID(), this)) {
                target = c;
                return shoot(p, nearby);
            }
        }
        return fail("no safe drops or distant creepers in sight");
    }

    private static boolean safeRoute(EntityPlayerMPFake p, ItemEntity drop, List<LivingEntity> enemies, List<ItemEntity> owned) {
        for (var e : enemies) if (e.distanceToSqr(drop) < 17 * 17) return false;
        for (var item : owned) {
            var box = item.getBoundingBox().inflate(2, 1, 2);
            if (box.contains(p.position()) || box.clip(p.position(), drop.position()).isPresent()) return false;
        }
        return true;
    }

    private boolean valid(EntityPlayerMPFake p, ItemEntity item) {
        if (missed.contains(item.getUUID()) || !visible(p, item) || !Salvage.unclaimed(item)
                || item.hasPickUpDelay() || !item.getItem().is(Items.GUNPOWDER)
                || !item.getItem().getComponentsPatch().isEmpty()) return false;
        var pos = item.blockPosition();
        return Protection.permits(p, pos) && !claims.inYard(pos) && !claims.building(pos);
    }

    private static boolean visible(EntityPlayerMPFake p, Entity e) {
        return e.level() == p.level() && e.isAlive() && !e.isInvisibleTo(p)
                && p.distanceToSqr(e) <= Sight.RANGE * Sight.RANGE
                && NavigationTerrain.loaded(p.level(), p.blockPosition(), e.blockPosition()) && p.hasLineOfSight(e);
    }

    private Outcome collect(EntityPlayerMPFake p) {
        status = "collecting a visible drop";
        if (p.getBoundingBox().inflate(1, .5, 1).intersects(pickup.getBoundingBox())) {
            navigator.stop(p);
            return Outcome.RUNNING;
        }
        var result = navigator.tick(p, pickup.position(), .5);
        if (result != Navigator.Result.WALKING && result != Navigator.Result.ARRIVED) releaseDrop(p, true);
        return Outcome.RUNNING;
    }

    private void releaseDrop(EntityPlayerMPFake p, boolean failed) {
        if (failed) missed.add(pickup.getUUID());
        pickup = null;
        navigator.stop(p);
        claims.release(this);
    }

    private int bow(EntityPlayerMPFake p) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (!stack.is(Items.BOW) || !FieldTools.usable(stack)) continue;
            var arrow = p.getProjectile(stack);
            if (arrow.is(Items.ARROW) && arrow.getComponentsPatch().isEmpty()) return i;
        }
        return -1;
    }

    private boolean safeTarget(EntityPlayerMPFake p, Creeper c) {
        double distance = c.position().subtract(p.position()).horizontalDistance();
        return c.getClass() == Creeper.class && c.getType() == EntityTypes.CREEPER
                && distance >= 16 && distance <= 20 && Math.abs(c.getY() - p.getY()) <= .5
                && !c.hasCustomName() && !c.isPersistenceRequired() && !c.isLeashed() && !c.isPassenger()
                && !c.isVehicle() && !c.isInLiquid() && !c.isPowered() && !c.isIgnited() && c.getSwelling(1) <= 0
                && !p.isAlliedTo(c) && p.canAttack(c) && c.isPickable() && Protection.permits(p, c.blockPosition())
                && !claims.building(c.blockPosition()) && !claims.inYard(c.blockPosition());
    }

    // Require visible open air to the target and an observed earthen backstop behind it.
    private String obstruction(EntityPlayerMPFake p, Vec3 aim, List<LivingEntity> nearby) {
        var ray = Sight.ray(p, aim);
        if (ray == null || ray.getType() != HitResult.Type.MISS) return "obstructed aim";
        var direction = target.position().subtract(p.position()).multiply(1, 0, 1).normalize();
        var end = target.position().add(direction.scale(10)).add(0, -.05, 0);
        var back = Sight.ray(p, end);
        if (back == null || back.getType() != HitResult.Type.BLOCK || back.getDirection() != Direction.UP
                || back.getLocation().distanceToSqr(end) > 4 || !Protection.permits(p, back.getBlockPos()))
            return "no visible backstop";
        var ground = p.level().getBlockState(back.getBlockPos());
        if (!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT) && !ground.is(Blocks.SAND)
                && !ground.is(Blocks.STONE) && !ground.is(Blocks.COARSE_DIRT)) return "unsafe backstop";
        for (int n = 0; n <= 30; n++) {
            var pos = BlockPos.containing(p.position().add(direction.scale(n)));
            if (claims.building(pos) || claims.inYard(pos) || Protection.blocked(p.level(), pos)
                    || Protection.blocked(p.level(), pos.above()) || Protection.blocked(p.level(), pos.above(2)))
                return "protected land";
        }
        for (var other : nearby) {
            if (other == p || other == target) continue;
            var box = other.getBoundingBox().inflate(3);
            if (box.contains(p.getEyePosition()) || box.clip(p.getEyePosition(), end).isPresent()
                    || target.distanceToSqr(other) < 64) return "bystander in range";
        }
        return null;
    }

    private Outcome shoot(EntityPlayerMPFake p, List<LivingEntity> nearby) {
        if (!safeTarget(p, target)) return fail("unsafe shot, keeping my distance");
        navigator.stop(p);
        if (ticks < flight) return Outcome.RUNNING;
        if (shots >= 6) return fail("six shots used, stopping");
        int slot = bow(p);
        if (slot == -1 || !p.onGround() || p.getDeltaMovement().horizontalDistance() > .05)
            return fail("need a bow, arrows and stable footing");
        if (slot != p.getInventory().getSelectedSlot() && (drawing || !Craft.select(p, slot)))
            return fail("could not equip bow");
        if (!p.getMainHandItem().is(Items.BOW)) return fail("bow unavailable");
        var aim = target.getBoundingBox().getCenter().add(0, .1 + p.distanceToSqr(target) / 360, 0);
        status = "aiming from a safe distance";
        if (!Navigator.face(p, aim, 35)) return Outcome.RUNNING;
        if (!drawing) {
            var blocked = obstruction(p, aim, nearby);
            if (blocked != null) return fail("no clear shot, " + blocked);
            p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
            drawing = p.isUsingItem() && p.getUseItem().is(Items.BOW);
            return drawing ? Outcome.RUNNING : fail("could not draw bow");
        }
        if (!p.isUsingItem() || !p.getUseItem().is(Items.BOW)) return fail("draw interrupted");
        if (p.getTicksUsingItem() < 20) return Outcome.RUNNING;
        var blocked = obstruction(p, aim, nearby);
        if (blocked != null) return fail("bow lowered, " + blocked);
        int arrows = p.getInventory().countItem(Items.ARROW);
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        drawing = p.isUsingItem();
        if (drawing || arrows - p.getInventory().countItem(Items.ARROW) != 1) return fail("shot unconfirmed");
        flight = ticks + 12;
        status = "watching for a drop after shot " + (++shots);
        return Outcome.RUNNING;
    }

    private Outcome fail(String reason) { status = reason; return Outcome.FAILED; }
    @Override public String detail() { return held + "/" + goal + " gunpowder · " + status; }
    @Override public String skillName() { return "gunpowder"; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (drawing && p.isUsingItem() && p.getUseItem().is(Items.BOW)) p.cancelUsingItem();
        drawing = false;
        navigator.stop(p);
        claims.release(this);
    }
}
