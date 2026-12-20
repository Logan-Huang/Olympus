package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Cook on a campfire from the pack: place it beside the player, set raw meat on it one piece at a
 * time, wait beside it, pick up what pops off and break it again for the charcoal. Every step is
 * an ordinary use or attack input and is confirmed by the block, the pack or a visible drop.
 * The player never stands on the fire.
 */
final class FieldCampfire implements Skill {
    private enum Stage { PLACE, LOAD, COOK, COLLECT, BREAK, CHARCOAL, DONE }
    private static final List<Item> RAW = List.of(Items.BEEF, Items.PORKCHOP, Items.MUTTON, Items.CHICKEN, Items.RABBIT);
    private static final List<Item> COOKED = List.of(Items.COOKED_BEEF, Items.COOKED_PORKCHOP, Items.COOKED_MUTTON,
            Items.COOKED_CHICKEN, Items.COOKED_RABBIT);

    private final Claims claims;
    private final Navigator navigator = new Navigator();
    private Stage stage = Stage.PLACE;
    private BlockPos fire;
    private int ticks, stageTicks, loaded, cookedBefore, charcoalBefore, rounds;
    private float progress;
    private Direction side;
    private String detail = "building a campfire";
    private int cooked, collected, idle;

    FieldCampfire(Claims claims) { this.claims = claims; }

    static int raw(EntityPlayerMPFake p) {
        int count = 0;
        for (var item : RAW) count += p.getInventory().countItem(item);
        return count;
    }

    static int cooked(EntityPlayerMPFake p) {
        int count = 0;
        for (var item : COOKED) count += p.getInventory().countItem(item);
        return count;
    }

    /** Items this fire cooked, whether picked up or eaten straight away. */
    int cookedCount() { return cooked; }
    BlockPos position() { return fire; }

    private void next(Stage s, String text) {
        stage = s;
        stageTicks = 0;
        detail = text;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 2600 || !p.isAlive() || p.isOnFire() || p.isInLiquid() || p.containerMenu != p.inventoryMenu)
            return fail("campfire cooking interrupted");
        stageTicks++;
        if (fire != null && stage.ordinal() <= Stage.BREAK.ordinal()
                && (!claims.acquire(p, fire, this) || !Protection.permits(p, fire))) return fail("campfire unavailable");
        return switch (stage) {
            case PLACE -> place(p);
            case LOAD -> load(p);
            case COOK -> cook(p);
            case COLLECT -> collect(p);
            case BREAK -> breakFire(p);
            case CHARCOAL -> charcoal(p);
            case DONE -> Outcome.SUCCESS;
        };
    }

    private Outcome place(EntityPlayerMPFake p) {
        if (!p.onGround() || p.isUsingItem() || p.isShiftKeyDown()) return stageTicks > 40 ? fail("unsteady footing") : Outcome.RUNNING;
        int slot = slot(p, Items.CAMPFIRE);
        if (slot < 0) return fail("no campfire in pack");
        var here = p.blockPosition();
        for (var dir : Direction.Plane.HORIZONTAL) {
            var pos = here.relative(dir);
            if (!Protection.permits(p, pos) || claims.building(pos) || claims.inYard(pos) || !p.level().getBlockState(pos).isAir()
                    || !p.level().getFluidState(pos).isEmpty() || !p.level().getBlockState(pos.above()).isAir()
                    || Place.occupied(p, pos) || p.getBoundingBox().intersects(new AABB(pos))) continue;
            var hit = Place.support(p, pos, true);
            if (hit == null || !claims.acquire(p, pos, this)) continue;
            if (!Craft.select(p, slot) || !p.getMainHandItem().is(Items.CAMPFIRE)
                    || !p.mayUseItemAt(pos, hit.getDirection(), p.getMainHandItem())) {
                claims.release(this);
                return fail("cannot hold the campfire");
            }
            int before = p.getInventory().countItem(Items.CAMPFIRE);
            var input = Survival.inputs(p);
            input.setSneaking(true);
            try {
                UseBlock.click(p, hit);
            } finally {
                input.setSneaking(false);
            }
            var state = p.level().getBlockState(pos);
            if (!state.is(Blocks.CAMPFIRE) || p.getInventory().countItem(Items.CAMPFIRE) != before - 1) {
                claims.release(this);
                return fail("campfire placement unconfirmed");
            }
            fire = pos.immutable();
            side = dir;
            cookedBefore = cooked(p);
            Olympus.LOG.info("event=campfire_placed agent={} at={} lit={}", p.getScoreboardName(), fire.toShortString(),
                    state.getValue(CampfireBlock.LIT));
            if (!state.getValue(CampfireBlock.LIT)) return startBreak("campfire did not light");
            next(Stage.LOAD, "setting meat on the campfire");
            return Outcome.RUNNING;
        }
        return stageTicks > 20 ? fail("no clear ground for a campfire") : Outcome.RUNNING;
    }

    private Outcome startBreak(String text) {
        progress = 0;
        next(Stage.BREAK, text);
        return Outcome.RUNNING;
    }

    private CampfireBlockEntity entity(EntityPlayerMPFake p) {
        return p.level().getBlockEntity(fire) instanceof CampfireBlockEntity campfire
                && p.level().getBlockState(fire).is(Blocks.CAMPFIRE) ? campfire : null;
    }

    private static int occupied(CampfireBlockEntity campfire) {
        int n = 0;
        for (var stack : campfire.getItems()) if (!stack.isEmpty()) n++;
        return n;
    }

    private Outcome load(EntityPlayerMPFake p) {
        var campfire = entity(p);
        if (campfire == null) return fail("campfire went out of place");
        if (stageTicks > 80) return occupied(campfire) > 0 ? cookStart() : startBreak("could not set meat on the campfire");
        int slot = -1;
        for (var item : RAW) {
            slot = slot(p, item);
            if (slot >= 0) break;
        }
        if (slot < 0 || occupied(campfire) >= CookPlan.CAMPFIRE_SLOTS) return occupied(campfire) > 0 ? cookStart()
                : startBreak("nothing to cook");
        if (!p.onGround() || p.isUsingItem()) return Outcome.RUNNING;
        var hit = Sight.aim(p, fire, Vec3.atBottomCenterOf(fire).add(0, 0.3, 0));
        if (hit == null) hit = Sight.aim(p, fire, Vec3.atBottomCenterOf(fire).add(0, 0.15, 0));
        if (hit == null) return Outcome.RUNNING;
        var item = p.getInventory().getItem(slot).getItem();
        if (!Craft.select(p, slot) || !p.getMainHandItem().is(item) || !p.getMainHandItem().getComponentsPatch().isEmpty())
            return Outcome.RUNNING;
        int before = p.getInventory().countItem(item);
        int on = occupied(campfire);
        Survival.inputs(p).setSneaking(false);
        UseBlock.click(p, hit);
        if (occupied(campfire) != on + 1 || p.getInventory().countItem(item) != before - 1) {
            Olympus.LOG.info("event=campfire_rejected agent={} item={}", p.getScoreboardName(), LiveSnapshot.item(new ItemStack(item)));
            return occupied(campfire) > 0 ? cookStart() : startBreak("the campfire would not take the meat");
        }
        loaded++;
        detail = "cooking " + occupied(campfire) + " on the campfire";
        return Outcome.RUNNING;
    }

    private Outcome cookStart() {
        rounds++;
        next(Stage.COOK, "waiting for the campfire to cook");
        return Outcome.RUNNING;
    }

    private Outcome cook(EntityPlayerMPFake p) {
        var campfire = entity(p);
        if (campfire == null) return fail("campfire went out of place");
        Navigator.face(p, Vec3.atBottomCenterOf(fire).add(0, 0.4, 0), 20f);
        if (occupied(campfire) > 0) {
            if (stageTicks > CookPlan.CAMPFIRE_TICKS + 200) return startBreak("the campfire stopped cooking");
            return Outcome.RUNNING;
        }
        // Every piece on the fire has cooked and popped off. Count it before anyone eats it.
        cooked += loaded;
        idle = 0;
        next(Stage.COLLECT, "picking up the cooked food");
        return Outcome.RUNNING;
    }

    private Outcome collect(EntityPlayerMPFake p) {
        int gained = cooked(p) - cookedBefore;
        if (gained >= loaded) return roundDone(p, gained);
        if (stageTicks > 160) return roundDone(p, gained);
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), new AABB(fire).inflate(3, 2, 3),
                e -> e.getItem().getComponentsPatch().isEmpty() && COOKED.contains(e.getItem().getItem())
                        && Provisions.visible(p, e), drops, 8);
        var item = drops.stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
        if (item == null || !MenuActions.hasRoom(p, item.getItem().copyWithCount(1))) {
            navigator.stop(p);
            // Nothing left to pick up: a portion may already have been eaten.
            return ++idle > 20 && stageTicks > 10 ? roundDone(p, gained) : Outcome.RUNNING;
        }
        idle = 0;
        if (p.getBoundingBox().inflate(1, .5, 1).intersects(item.getBoundingBox())) {
            navigator.stop(p);
            return Outcome.RUNNING;
        }
        // Food resting on the fire is reached from the nearest side, never from the fire itself.
        var at = item.blockPosition();
        Vec3 stand = item.position();
        if (at.getX() == fire.getX() && at.getZ() == fire.getZ()) {
            var best = side;
            double nearest = Double.MAX_VALUE;
            for (var dir : Direction.Plane.HORIZONTAL) {
                var cell = fire.relative(dir);
                double d = Vec3.atBottomCenterOf(cell).distanceToSqr(item.position().x, cell.getY(), item.position().z);
                if (d < nearest && p.level().getBlockState(cell).isAir()) {
                    nearest = d;
                    best = dir;
                }
            }
            stand = Vec3.atBottomCenterOf(fire.relative(best));
        }
        var result = navigator.tick(p, stand, 0.3);
        if (result == Navigator.Result.ARRIVED) navigator.stop(p);
        return Outcome.RUNNING;
    }

    private Outcome roundDone(EntityPlayerMPFake p, int gained) {
        navigator.stop(p);
        collected += Math.max(0, gained);
        Olympus.LOG.info("event=campfire_cooked agent={} round={} loaded={} collected={}", p.getScoreboardName(), rounds,
                loaded, gained);
        // A second round for a bigger catch, up to two in all.
        if (raw(p) > 0 && rounds < 2 && gained > 0 && entity(p) != null) {
            loaded = 0;
            cookedBefore = cooked(p);
            next(Stage.LOAD, "setting more meat on the campfire");
            return Outcome.RUNNING;
        }
        return startBreak("putting out the campfire");
    }

    private Outcome breakFire(EntityPlayerMPFake p) {
        var state = p.level().getBlockState(fire);
        if (!state.is(Blocks.CAMPFIRE)) return fail("campfire changed");
        if (entity(p) != null && occupied(entity(p)) > 0 && stageTicks < 20) return Outcome.RUNNING;
        if (stageTicks > 220 || !p.onGround() && progress == 0) return stageTicks > 220 ? fail("could not break the campfire") : Outcome.RUNNING;
        var hit = Sight.aim(p, fire, Vec3.atBottomCenterOf(fire).add(0, 0.3, 0));
        if (hit == null) hit = Sight.aim(p, fire, Vec3.atBottomCenterOf(fire).add(0, 0.15, 0));
        if (hit == null) {
            // Step back to the side cell the fire was placed from.
            var stand = Vec3.atBottomCenterOf(fire.relative(side.getOpposite()));
            if (navigator.tick(p, stand, 0.35) == Navigator.Result.WALKING) return Outcome.RUNNING;
            navigator.stop(p);
            return Outcome.RUNNING;
        }
        navigator.stop(p);
        if (progress == 0) {
            int axe = axe(p, state);
            if (axe >= 0 && axe != p.getInventory().getSelectedSlot() && !Craft.select(p, axe)) return Outcome.RUNNING;
            charcoalBefore = p.getInventory().countItem(Items.CHARCOAL);
            send(p, Action.START_DESTROY_BLOCK, hit.getDirection());
            progress = Math.max(Float.MIN_VALUE, state.getDestroyProgress(p, p.level(), fire));
            p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
            if (progress >= 1) return broken(p);
            return Outcome.RUNNING;
        }
        float speed = state.getDestroyProgress(p, p.level(), fire);
        if (!Float.isFinite(speed) || speed <= 0) return fail("campfire unbreakable");
        progress += speed;
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (progress < 1) return Outcome.RUNNING;
        send(p, Action.STOP_DESTROY_BLOCK, hit.getDirection());
        return broken(p);
    }

    private Outcome broken(EntityPlayerMPFake p) {
        if (!p.level().getBlockState(fire).isAir()) {
            progress = 0;
            return Outcome.RUNNING;
        }
        claims.release(this);
        Olympus.LOG.info("event=campfire_packed agent={} at={}", p.getScoreboardName(), fire.toShortString());
        next(Stage.CHARCOAL, "collecting the charcoal");
        return Outcome.RUNNING;
    }

    private Outcome charcoal(EntityPlayerMPFake p) {
        if (p.getInventory().countItem(Items.CHARCOAL) > charcoalBefore || p.getInventory().countItem(Items.CAMPFIRE) > 0
                && stageTicks > 5 || stageTicks > 120) {
            navigator.stop(p);
            stage = Stage.DONE;
            detail = cooked > 0 ? "cooked " + cooked + " on a campfire, picked up " + collected : "campfire cooked nothing";
            return cooked > 0 ? Outcome.SUCCESS : Outcome.FAILED;
        }
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), new AABB(fire).inflate(2, 1, 2),
                e -> (e.getItem().is(Items.CHARCOAL) || e.getItem().is(Items.CAMPFIRE)) && Provisions.visible(p, e), drops, 4);
        var item = drops.stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
        if (item == null || p.getBoundingBox().inflate(1, .5, 1).intersects(item.getBoundingBox())) {
            navigator.stop(p);
            return Outcome.RUNNING;
        }
        if (navigator.tick(p, item.position(), 0.3) != Navigator.Result.WALKING) navigator.stop(p);
        return Outcome.RUNNING;
    }

    private static int axe(EntityPlayerMPFake p, net.minecraft.world.level.block.state.BlockState state) {
        int best = -1;
        float speed = 1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(ItemTags.AXES) && stack.getDestroySpeed(state) > speed && stack.getDamageValue() < stack.getMaxDamage() - 1) {
                best = i;
                speed = stack.getDestroySpeed(state);
            }
        }
        return best;
    }

    private static int slot(EntityPlayerMPFake p, Item item) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(item) && stack.getComponentsPatch().isEmpty()) return i;
        }
        return -1;
    }

    private void send(EntityPlayerMPFake p, Action action, Direction face) {
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, fire, face, 0));
    }

    @Override public String detail() { return detail; }

    /** Cooking is a safe checkpoint: the fire keeps cooking. Placement, loading and breaking are not. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (stage != Stage.COOK && stage != Stage.COLLECT && stage != Stage.CHARCOAL) return false;
        navigator.stop(p);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (stage == Stage.BREAK && progress > 0 && fire != null) send(p, Action.ABORT_DESTROY_BLOCK, Direction.UP);
        progress = 0;
        navigator.stop(p);
        claims.release(this);
        Survival.inputs(p).setSneaking(false);
    }
}
