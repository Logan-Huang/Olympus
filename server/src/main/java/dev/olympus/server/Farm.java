package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Harvest one authorized mature crop, immediately replant it, then collect the visible yield. */
final class Farm implements Skill {
    private enum Stage { APPROACH, REPLANT, PICKUP }
    private record Crop(Item seed, Item yield) {}
    private static final Map<Block, Crop> CROPS = Map.of(
            Blocks.WHEAT, new Crop(Items.WHEAT_SEEDS, Items.WHEAT),
            Blocks.BEETROOTS, new Crop(Items.BEETROOT_SEEDS, Items.BEETROOT),
            Blocks.CARROTS, new Crop(Items.CARROT, Items.CARROT),
            Blocks.POTATOES, new Crop(Items.POTATO, Items.POTATO));

    private final Claims claims;
    private final BlockPos target;
    private final Navigator navigator = new Navigator();
    private Stage stage = Stage.APPROACH;
    private int ticks;
    private BlockState expected;
    private Crop crop;
    private Vec3 stance;
    private final Set<UUID> witnessed = new HashSet<>();
    private int before;
    private String detail = "approaching crop";

    Farm(Claims claims, BlockPos target) {
        this.claims = claims;
        this.target = target.immutable();
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 320 || !ready(player)) return fail("unsafe, busy or timed out");
        if (!Protection.permits(player, target) || !Protection.permits(player, target.below())
                || !claims.acquire(player, target, this) || !claims.acquire(player, target.below(), this)) {
            return fail("protected or claimed");
        }
        return switch (stage) {
            case APPROACH -> approach(player);
            case REPLANT -> replant(player);
            case PICKUP -> pickup(player);
        };
    }

    private Outcome approach(EntityPlayerMPFake player) {
        var point = Vec3.atBottomCenterOf(target).add(0, 0.1, 0);
        if (!Sight.hits(Sight.ray(player, point), target)) return fail("crop not visible");
        var state = player.level().getBlockState(target);
        if (expected != null && state != expected) return fail("crop changed");
        expected = state;
        crop = CROPS.get(state.getBlock());
        if (crop == null || !((CropBlock) state.getBlock()).isMaxAge(state)) return fail("not a mature farm crop");
        int seedSlot = slot(player, crop.seed);
        if (seedSlot < 0) return fail("bring a seed before harvesting");
        if (!MenuActions.hasRoom(player, new ItemStack(crop.yield))) return fail("inventory full");

        // Pick a dry edge so a jump or fall never tramples the crop being tended.
        if (stance == null) stance = edge(player, player.position());
        if (stance == null) return fail("no visible safe edge");
        var movement = navigator.tick(player, stance, 0.15);
        if (movement == Navigator.Result.WALKING) return Outcome.RUNNING;
        if (movement != Navigator.Result.ARRIVED) return fail("edge " + movement);
        if (player.getDeltaMovement().horizontalDistance() > 0.03) return Outcome.RUNNING;

        var hit = Sight.aim(player, target, point);
        if (hit == null || !player.isWithinBlockInteractionRange(target.below(), 0)
                || !Craft.select(player, seedSlot) || !player.getMainHandItem().is(crop.seed)
                || !player.mayUseItemAt(target, Direction.UP, player.getMainHandItem())
                || !player.hasCorrectToolForDrops(state) || !(state.getDestroyProgress(player, player.level(), target) >= 1)) {
            return fail("no clear harvest and planting reach");
        }
        // These crops have zero hardness. Vanilla processes their entire break on the first press.
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                Action.START_DESTROY_BLOCK, target, hit.getDirection(), 0));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (!player.level().getBlockState(target).isAir()) {
            player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    Action.ABORT_DESTROY_BLOCK, target, hit.getDirection(), 0));
            return fail("harvest rejected");
        }
        stage = Stage.REPLANT;
        detail = "harvested, replanting";
        return Outcome.RUNNING;
    }

    private Outcome replant(EntityPlayerMPFake player) {
        var soil = target.below();
        // Only inspect the soil once harvest has actually exposed its upper face.
        var hit = Sight.aim(player, soil, Vec3.atCenterOf(soil).add(0, 0.43, 0));
        var held = player.getMainHandItem();
        if (!player.onGround() || hit == null || hit.getDirection() != Direction.UP
                || !player.level().getBlockState(soil).is(Blocks.FARMLAND)
                || !player.level().getBlockState(target).isAir() || !held.is(crop.seed)
                || !held.getComponentsPatch().isEmpty() || !player.mayUseItemAt(target, Direction.UP, held)) {
            return fail("soil or seed unavailable");
        }
        int seeds = player.getInventory().countItem(crop.seed);
        UseBlock.click(player, hit);
        var planted = player.level().getBlockState(target);
        if (planted != ((CropBlock) expected.getBlock()).getStateForAge(0)
                || player.getInventory().countItem(crop.seed) != seeds - 1) return fail("planting unconfirmed");
        before = player.getInventory().countItem(crop.yield);
        if (visibleDrop(player) == null) return fail("replanted, no visible produce");
        stage = Stage.PICKUP;
        detail = "replanted, collecting produce";
        return Outcome.RUNNING;
    }

    private Outcome pickup(EntityPlayerMPFake player) {
        if (player.getInventory().countItem(crop.yield) > before) {
            detail = "harvested, replanted and collected";
            return Outcome.SUCCESS;
        }
        var item = visibleDrop(player);
        if (item == null) return fail("produce lost");
        if (item.hasPickUpDelay() || player.getBoundingBox().inflate(1, 0.5, 1).intersects(item.getBoundingBox())) {
            navigator.stop(player);
            return Outcome.RUNNING;
        }
        // A drop can scatter to the opposite edge. Approach from a safe adjacent tile.
        var goal = edge(player, item.position());
        if (goal == null || navigator.tick(player, goal, 0.12) != Navigator.Result.WALKING) {
            return fail("produce out of reach");
        }
        return Outcome.RUNNING;
    }

    private ItemEntity visibleDrop(EntityPlayerMPFake player) {
        var drops = new ArrayList<ItemEntity>();
        player.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), new AABB(target).inflate(2),
                Entity::isAlive, drops, 16);
        ItemEntity nearest = null;
        for (var item : drops) {
            if (item.isInvisibleTo(player) || Protection.blocked(player.level(), item.blockPosition())
                    || !NavigationTerrain.loaded(player.level(), player.blockPosition(), item.blockPosition())
                    || !player.hasLineOfSight(item) || !item.getItem().is(crop.yield)) continue;
            // Several harvest drops can merge. Remember every fresh stack so the survivor
            // remains identifiable even if the nearest stack disappears in a merge.
            if (stage == Stage.REPLANT && item.getAge() >= 0 && item.getAge() <= 2 && item.hasPickUpDelay()) {
                witnessed.add(item.getUUID());
            }
            if (witnessed.contains(item.getUUID())
                    && (nearest == null || player.distanceToSqr(item) < player.distanceToSqr(nearest))) nearest = item;
        }
        return nearest;
    }

    private Vec3 edge(EntityPlayerMPFake player, Vec3 near) {
        var terrain = new NavigationTerrain(player);
        Vec3 best = null;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var pos = target.relative(direction);
            var surface = terrain.at(new Cell(pos.getX(), pos.getZ()));
            if (!surface.usable() || Math.abs(surface.y() - target.getY()) > 0.5) continue;
            var candidate = new Vec3(pos.getX() + 0.5, surface.y(), pos.getZ() + 0.5);
            if (best == null || candidate.distanceToSqr(near) < best.distanceToSqr(near)) best = candidate;
        }
        return best;
    }

    static boolean ready(EntityPlayerMPFake player) {
        return MenuActions.canUseMenu(player) && player.containerMenu == player.inventoryMenu
                && !player.isPassenger() && !player.isOnFire() && !player.isInLiquid()
                && player.getHealth() > 6 && player.getFoodData().getFoodLevel() > 0;
    }

    static int slot(EntityPlayerMPFake player, Item item) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.is(item) && stack.getComponentsPatch().isEmpty()) return i;
        }
        return -1;
    }

    private Outcome fail(String cause) {
        detail = "farm " + stage + " " + cause;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake player) {
        navigator.stop(player);
        claims.release(this);
    }
}
