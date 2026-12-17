package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** A harvest is credited only after server break confirmation and a matching inventory increase. */
final class Gather implements Skill {
    private enum Stage { SCAN, SCOUT, APPROACH, BREAK, PICKUP }

    private final Claims claims;
    private final int requested;
    private final boolean targeted;
    private final Set<BlockPos> skipped = new HashSet<>();
    private Navigator navigator = new Navigator();
    private final Scout scout;
    private final Survey survey = new Survey();
    private Stage stage;
    private BlockPos target;
    private BlockPos lastBroken;
    private BlockState expected;
    private Item drop;
    private int before;
    private int collected;
    private int outstanding;
    private int missedDrops;
    private int ticks;
    private int stageTicks;
    private int attempts;
    private int interruptions;
    private Direction side;
    private ItemStack tool;
    private float progress;
    private String reason = "";

    int collected() { return collected; }

    Gather(Claims claims, int requested, BlockPos target) {
        this(claims, requested, target, 120);
    }

    Gather(Claims claims, int requested, BlockPos target, int range) {
        scout = new Scout(range, target == null ? claims : null);
        if (requested < 1 || requested > 64) throw new IllegalArgumentException("Expected 1 to 64 logs");
        this.claims = claims;
        this.requested = requested;
        this.targeted = target != null;
        this.target = target;
        this.stage = targeted ? Stage.APPROACH : Stage.SCAN;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 4500 + requested * 440 || stageTicks++ > 400) return fail("timeout");
        if (player.isPassenger() || player.isSleeping() || player.isInWater() || player.isOnFire()
                || player.isInLava() || player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0
                || player.containerMenu != player.inventoryMenu) return fail("unsafe or busy");
        return switch (stage) {
            case SCAN -> scan(player);
            case SCOUT -> {
                var progress = scout.tick(player, survey);
                if (progress == Outcome.FAILED) yield fail("no reachable unclaimed trunk in surveyed area");
                if (progress == Outcome.SUCCESS) {
                    survey.lookAgain();
                    skipped.clear();
                    attempts = 0;
                    transition(Stage.SCAN);
                }
                yield Outcome.RUNNING;
            }
            case APPROACH -> approach(player);
            case BREAK -> mine(player);
            case PICKUP -> pickup(player);
        };
    }

    private Outcome scan(EntityPlayerMPFake player) {
        if (!survey.tick(player)) return Outcome.RUNNING;
        for (var pos : survey.trees(player)) {
            if (!skipped.contains(pos) && claims.tree(player, pos, this)) {
                target = pos;
                interruptions = 0;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
        }
        transition(Stage.SCOUT);
        return Outcome.RUNNING;
    }

    private Outcome approach(EntityPlayerMPFake player) {
        if (!Sight.sees(player, target) || !Protection.permits(player, target)) {
            return retry(player, "blocked or hidden");
        }
        var state = player.level().getBlockState(target);
        boolean trunk = state.is(BlockTags.OVERWORLD_NATURAL_LOGS);
        if (!(trunk ? claims.tree(player, target, this) : claims.acquire(player, target, this))) {
            return retry(player, "target claimed");
        }
        if (expected != null && state != expected) return fail("target changed");
        expected = state;
        if (trunk) drop = state.getBlock().asItem();
        else if (targeted && state.is(Blocks.STONE)) drop = Items.COBBLESTONE;
        else return fail("only visible logs or stone may be mined");
        if (occupied(player)) {
            return retry(player, "cannot mine footing");
        }
        var point = Vec3.atCenterOf(target);
        // From a tree crown, descend before breaking a lower log whose drops could fall out of reach.
        if (player.getEyePosition().distanceTo(point) > 4.3 || (!targeted && player.getY() > target.getY() + 1.25)) {
            var goal = Vec3.atBottomCenterOf(target).with(Direction.Axis.Y, Math.min(player.getY(), target.getY()));
            var result = navigator.tick(player, goal, 1.65);
            if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
            return retry(player, "out of reach " + result);
        }
        navigator.stop(player);
        // Wait for the previous walk's momentum to settle before swinging beside a slope.
        if (!player.onGround() || !targeted && player.getDeltaMovement().horizontalDistance() > 0.035) return Outcome.RUNNING;
        var hit = Sight.aim(player, target, point);
        if (hit == null) {
            if (interruptions > 0 && stageTicks <= 25) return Outcome.RUNNING;
            return retry(player, "no clear swing");
        }
        var inventory = player.getInventory();
        if (inventory.getFreeSlot() < 0 && inventory.getSlotWithRemainingSpace(new ItemStack(drop)) < 0) {
            return fail("inventory full");
        }
        if (!equip(player, state) || !player.hasCorrectToolForDrops(state)) return fail("missing suitable tool");
        if (outstanding == 0) before = inventory.countItem(drop);
        tool = player.getMainHandItem().copy();
        side = hit.getDirection();
        progress = 0;
        transition(Stage.BREAK);
        action(player, Action.START_DESTROY_BLOCK);
        swing(player);
        return Outcome.RUNNING;
    }

    private static boolean equip(EntityPlayerMPFake player, BlockState state) {
        int selected = -1;
        float best = 0;
        var tag = state.is(Blocks.STONE) ? ItemTags.PICKAXES : ItemTags.AXES;
        var inv = player.getInventory();
        for (int i = 0; i < 36; ++i) {
            var stack = inv.getItem(i);
            if (stack.is(tag) && stack.getDestroySpeed(state) > best) {
                selected = i;
                best = stack.getDestroySpeed(state);
            }
        }
        if (selected < 0 && !state.is(Blocks.STONE)) {
            if (!player.getMainHandItem().isDamageableItem()) return true;
            for (int i = 0; i < 36; ++i) {
                if (!inv.getItem(i).isDamageableItem()) return Craft.select(player, i);
            }
        }
        return selected >= 0 && Craft.select(player, selected);
    }

    /** Safety veto only. Never use an unseen entity to choose a goal or learn its location. */
    private boolean occupied(EntityPlayerMPFake player) {
        var above = new AABB(target.above());
        return player.getBoundingBox().intersects(above)
                || !player.level().getEntities(player, above, entity ->
                entity instanceof net.minecraft.world.entity.LivingEntity && entity.isAlive() && !entity.isSpectator()).isEmpty();
    }

    private Outcome mine(EntityPlayerMPFake player) {
        if (!player.onGround()) return fail("lost footing");
        if (occupied(player)) return fail("cannot mine occupied footing");
        if (!ItemStack.isSameItemSameComponents(tool, player.getMainHandItem())) {
            // Picking up an earlier drop can fill the selected empty slot. Start a fresh break.
            if (outstanding > 0 && tool.isEmpty() && player.getMainHandItem().is(drop)) {
                action(player, Action.ABORT_DESTROY_BLOCK);
                side = null;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
            return fail("tool changed");
        }
        if (!player.hasCorrectToolForDrops(expected)) return fail("tool no longer suitable");
        if (Sight.aim(player, target, Vec3.atCenterOf(target)) == null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
            progress = 0;
            if (!Protection.permits(player, target) || !Sight.sees(player, target)
                    || player.level().getBlockState(target) != expected) return fail("lost or changed target");
            if (++interruptions > 3) return retry(player, "repeatedly obstructed swing");
            // An animal or another player can cross the ray. Reacquire the same block and start fresh.
            Olympus.LOG.info("event=harvest_interrupted agent={} attempt={}", player.getGameProfile().name(), interruptions);
            transition(Stage.APPROACH);
            return Outcome.RUNNING;
        }
        if (player.level().getBlockState(target) != expected) return fail("target changed during swing");
        float rate = expected.getDestroyProgress(player, player.level(), target);
        if (!Float.isFinite(rate) || rate <= 0) return fail("unbreakable");
        progress += rate;
        swing(player);
        if (progress < 1) return Outcome.RUNNING;
        action(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        if (!player.level().getBlockState(target).isAir()) return fail("break rejected");
        lastBroken = target;
        interruptions = 0;
        outstanding++;
        transition(Stage.PICKUP);
        navigator = new Navigator();
        return Outcome.RUNNING;
    }

    private Outcome pickup(EntityPlayerMPFake player) {
        if (player.getInventory().countItem(drop) >= before + outstanding) {
            if (!targeted && outstanding > 0) claims.timberPickup(player);
            collected += outstanding;
            outstanding = 0;
            stop(player);
            if (collected == requested) return Outcome.SUCCESS;
            expected = null;
            skipped.clear();
            attempts = 0;
            survey.lookAgain();
            navigator = new Navigator();
            transition(Stage.SCAN);
            return Outcome.RUNNING;
        }
        if (stageTicks > 120) return recover(player, "drop not recovered");
        // A suspended trunk can hide its own drops. Continue up the same witnessed column,
        // within the requested quantity. Don't credit any outstanding logs until picked up.
        if (!targeted && stageTicks == 15 && outstanding < 4 && collected + outstanding < requested) {
            var above = target.above();
            if (!skipped.contains(above) && Sight.sees(player, above) && Protection.permits(player, above)
                    && player.level().getBlockState(above) == expected && claims.tree(player, above, this)) {
                navigator.stop(player);
                target = above;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
        }
        var items = player.level().getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(3.5, 6, 3.5),
                item -> item.isAlive() && player.hasLineOfSight(item) && item.getItem().is(drop)
                        && !Protection.blocked(player.level(), item.blockPosition()));
        if (items.isEmpty()) {
            // Walk to the last observed break even when the dropped item is occluded.
            var base = Vec3.atBottomCenterOf(target).with(Direction.Axis.Y, Math.min(player.getY(), target.getY()));
            if (stageTicks > 10 && player.position().distanceTo(base) > 1.1) {
                navigator.tick(player, base, 1.02);
            } else navigator.stop(player);
            return Outcome.RUNNING;
        }
        var nearest = items.stream().min(java.util.Comparator.comparingDouble(item -> item.distanceToSqr(player)))
                .orElseThrow();
        var result = navigator.tick(player, nearest.position(), stageTicks > 24 ? 0.6 : 1.0);
        if (result != Navigator.Result.ARRIVED && result != Navigator.Result.WALKING) {
            navigator.stop(player);
            if (stageTicks > 40) return recover(player, "unreachable drop " + result);
        }
        return Outcome.RUNNING;
    }

    private Outcome recover(EntityPlayerMPFake player, String message) {
        if (targeted || ++missedDrops > 3) return fail(message);
        // Record only matching pickups. Unrecovered drops never satisfy the order.
        int recovered = Math.clamp(player.getInventory().countItem(drop) - before, 0, outstanding);
        if (recovered > 0) claims.timberPickup(player);
        collected += recovered;
        outstanding = 0;
        Olympus.LOG.info("event=harvest_retry agent={} reason={} recovered={}",
                player.getGameProfile().name(), message, recovered);
        return retry(player, message);
    }

    private void transition(Stage next) {
        stage = next;
        stageTicks = 0;
    }

    private Outcome retry(EntityPlayerMPFake player, String cause) {
        if (targeted || ++attempts > 12) return fail(cause);
        if (outstanding > 0) {
            // The new, higher target is obstructed. Only the confirmed lower breaks can earn credit.
            skipped.add(target);
            target = lastBroken;
            navigator.stop(player);
            transition(Stage.PICKUP);
            return Outcome.RUNNING;
        }
        stop(player);
        skipped.add(target);
        expected = null;
        navigator = new Navigator();
        transition(Stage.SCAN);
        return Outcome.RUNNING;
    }

    private void action(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, target, side, 0));
    }

    private static void swing(EntityPlayerMPFake player) {
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
    }

    private Outcome fail(String message) {
        reason = message;
        return Outcome.FAILED;
    }

    @Override
    public void stop(EntityPlayerMPFake player) {
        claims.release(this);
        scout.stop(player);
        navigator.stop(player);
        if (stage == Stage.BREAK && side != null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
        }
    }

    @Override
    public String detail() {
        return "gather " + collected + "/" + requested + " " + (reason.isEmpty() ? stage : reason);
    }
}
