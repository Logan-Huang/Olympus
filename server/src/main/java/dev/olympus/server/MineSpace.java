package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Put down ordinary surplus at a verified clearing, or the newly mined
 * rock from a cache recess. Remember the actual throw for recovery. */
final class MineSpace {
    private final Map<UUID, ItemStack> receipts = new LinkedHashMap<>();
    private final Map<String, Integer> cuts = new LinkedHashMap<>();
    private final Map<String, Integer> original = new LinkedHashMap<>();

    void cutting(EntityPlayerMPFake p, BlockState state) {
        if (!Excavate.stairRock(state)) return;
        var item = state.is(Blocks.STONE) ? Blocks.COBBLESTONE.asItem()
                : state.is(Blocks.DEEPSLATE) ? Blocks.COBBLED_DEEPSLATE.asItem() : state.getBlock().asItem();
        var id = MenuActions.read(new ItemStack(item)).id();
        original.putIfAbsent(id, p.getInventory().countItem(item));
        cuts.merge(id, 1, Integer::sum);
    }

    /** The slot freed by placing the table can fill with delayed pickups
     * from either recess. Wait for them, then set down at most four new
     * drops at our own feet while the chest recipe uses that slot. */
    Skill prepare(BlockPos here) {
        return new Skill() {
            int ticks;
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (!p.onGround() || !p.blockPosition().equals(here) || !Farm.ready(p)
                        || !Protection.permits(p, here)) return Outcome.FAILED;
                if (++ticks < 14) return Outcome.RUNNING;
                if (p.getInventory().getFreeSlot() >= 0) return Outcome.SUCCESS;
                var pack = MenuActions.inventory(p);
                for (int slot = 0; slot < pack.size(); slot++) {
                    var stack = pack.get(slot);
                    if (stack.count() <= 0 || stack.count() > Math.min(4, cuts.getOrDefault(stack.id(), 0))
                            || p.getInventory().countItem(p.getInventory().getItem(slot).getItem()) - stack.count()
                                    < original.get(stack.id())) continue;
                    var point = p.position().add(0, .3, 0);
                    if (!Sight.clearToss(p, point) || !toss(p, slot, point)) return Outcome.FAILED;
                    return Outcome.SUCCESS;
                }
                return Outcome.FAILED;
            }
            @Override public String detail() { return "keeping the bench slot clear"; }
            @Override public void stop(EntityPlayerMPFake p) {}
        };
    }

    /** Bank one stack before digging up the table. This also protects the
     * table slot against a late pickup when the recipe needed no toss. */
    Skill deposit(EntityPlayerMPFake p, Tasks tasks, BlockPos chest) {
        if (!tasks.storage().owns(p, chest)) return null;
        var rock = MineStore.stack(p);
        return rock == null ? null : new AtBlock(tasks.claims(), chest,
                new Transfer(rock, MineStore.load(p, rock), true, chest, tasks.storage()).shared());
    }

    boolean clear(EntityPlayerMPFake p, Tasks tasks) {
        return clear(p, tasks, false);
    }

    enum Slot { FREED, UNSAFE, NO_SURPLUS, NO_PATH, SELECTION_FAILED, DROP_UNCONFIRMED }

    /** A second table in the same stack leaves no output slot when
     * the first is placed. Put down only emergency surplus on dry ground,
     * off the planned bench/chest line, retaining the ordinary throw receipt. */
    Slot rationSlot(EntityPlayerMPFake p, Tasks tasks, BlockPos table, BlockPos chest) {
        var here = p.blockPosition();
        if (!Farm.ready(p, true) || !p.onGround() || !Protection.permits(p, here)
                || tasks.claims().inYard(here) || tasks.claims().building(here)) return Slot.UNSAFE;
        int slot = MealPolicy.surplus(MenuActions.inventory(p));
        if (slot < 0) return Slot.NO_SURPLUS;
        var point = clearPath(p, tasks, here, table, chest);
        return point == null ? Slot.NO_PATH : putDown(p, slot, point);
    }

    boolean clearForPick(EntityPlayerMPFake p, Tasks tasks) {
        return (p.getHealth() <= 12 || p.getFoodData().getFoodLevel() <= 6)
                && CaveAscent.underBank(p) && clear(p, tasks, true);
    }

    private boolean clear(EntityPlayerMPFake p, Tasks tasks, boolean onStair) {
        var bag = p.getInventory();
        var here = p.blockPosition();
        if (bag.getFreeSlot() >= 0 || !p.onGround() || !Protection.permits(p, here)
                || tasks.claims().inYard(here) || tasks.claims().building(here)
                || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu) return false;
        var stock = MenuActions.inventory(p);
        var held = StorageLedger.totals(stock);
        int stone = held.getOrDefault("cobblestone", 0) + held.getOrDefault("cobbled_deepslate", 0);
        int slot = -1;
        for (int i = 0; i < stock.size(); i++) {
            var item = stock.get(i);
            boolean ordinary = item.id().equals("cobblestone") || item.id().equals("cobbled_deepslate");
            if ((!ordinary && !TransferPlan.QUARRY.contains(item.id()))
                    || stone - (ordinary ? item.count() : 0) < 128) continue;
            if (slot < 0 || item.count() < stock.get(slot).count()) slot = i;
        }
        if (slot < 0) return false;
        var point = onStair ? lowerStep(p, tasks, here) : clearPath(p, tasks, here);
        return point != null && toss(p, slot, point);
    }

    private static Vec3 lowerStep(EntityPlayerMPFake p, Tasks tasks, BlockPos here) {
        var terrain = new NavigationTerrain(p, false, true);
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = here.relative(side);
            var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!floor.level(here.getY() - 1) && !floor.level(here.getY())) continue;
            var tread = cell.atY((int)floor.y());
            if (!Protection.permits(p, tread) || !Protection.permits(p, tread.below())
                    || tasks.claims().inYard(tread) || tasks.claims().building(tread) || Place.occupied(p, tread)) continue;
            // Keep the arc above the first lower tread. A steep toss lands
            // in the bench cell and comes straight back when it is placed.
            var point = Vec3.atBottomCenterOf(cell).add(0, .84, 0).add(side.getUnitVec3().scale(0.35));
            if (Sight.clearToss(p, point)) return point;
        }
        return null;
    }

    private boolean toss(EntityPlayerMPFake p, int slot, Vec3 point) {
        return putDown(p, slot, point) == Slot.FREED;
    }

    private Slot putDown(EntityPlayerMPFake p, int slot, Vec3 point) {
        var bag = p.getInventory();
        var here = p.blockPosition();
        var stack = bag.getItem(slot).copy();
        if (!Craft.select(p, slot) || !ItemStack.matches(p.getMainHandItem(), stack)) return Slot.SELECTION_FAILED;
        int before = bag.countItem(stack.getItem());
        Survival.inputs(p).lookAt(point);
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN, 0));
        if (bag.getFreeSlot() < 0 || bag.countItem(stack.getItem()) != before - stack.getCount()) return Slot.DROP_UNCONFIRMED;
        for (var pile : visible(p, 2)) {
            if (pile.tickCount != 0 || pile.getOwner() != p || !ItemStack.matches(pile.getItem(), stack)) continue;
            receipts.put(pile.getUUID(), stack);
            break;
        }
        Olympus.LOG.info("event=mine_storage_space agent={} put_down={} count={} at={}",
                p.getScoreboardName(), LiveSnapshot.item(stack), stack.getCount(), here.toShortString());
        return Slot.FREED;
    }

    /** Only approach a witnessed, unchanged personal stack after banking.
     * Recount the pack on arrival, including any natural pickups en route. */
    Walk retrieve(EntityPlayerMPFake p, Tasks tasks) {
        return retrieve(p, tasks, false);
    }

    Walk retrieve(EntityPlayerMPFake p, Tasks tasks, boolean recovery) {
        if (receipts.isEmpty() || p.getInventory().getFreeSlot() < 0 || !Farm.ready(p, recovery)) return null;
        for (var pile : visible(p, 6)) {
            var expected = receipts.remove(pile.getUUID());
            var cell = pile.blockPosition();
            if (expected == null || pile.getOwner() != p || !ItemStack.matches(pile.getItem(), expected)
                    || !pile.onGround() || tasks.claims().inYard(cell) || tasks.claims().building(cell)
                    || cell.getY() != p.getBlockY() || !new NavigationTerrain(p)
                    .at(new NavigationRoute.Cell(cell.getX(), cell.getZ())).level(cell.getY())) continue;
            if (recovery) return tasks.claims().salvage.safeReturn(p, pile)
                    ? Walk.toSafety(p, cell, .35) : null;
            return new Walk(cell, .35).surfaceTrip(p.blockPosition());
        }
        return null;
    }

    private static java.util.List<ItemEntity> visible(EntityPlayerMPFake p, int range) {
        var piles = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), p.getBoundingBox().inflate(range),
                item -> true, piles, 16);
        piles.removeIf(pile -> !TradeSight.visible(p, pile));
        return piles;
    }

    private static Vec3 clearPath(EntityPlayerMPFake p, Tasks tasks, BlockPos here, BlockPos... reserved) {
        var leads = new LinkedHashMap<BlockPos, Boolean>();
        tasks.claims().vision.contribute(p, leads, null);
        var toward = leads.keySet().stream().min(Comparator.comparingDouble(here::distSqr)).orElse(here);
        var view = new NavigationTerrain(p);
        return lane(here, toward, cell -> Protection.permits(p, cell) && !tasks.claims().inYard(cell)
                && !tasks.claims().building(cell) && view.at(new NavigationRoute.Cell(cell.getX(), cell.getZ())).level(here.getY())
                && !Place.occupied(p, cell), point -> Sight.clearToss(p, point), reserved);
    }

    static Vec3 lane(BlockPos here, BlockPos toward, Predicate<BlockPos> safe, Predicate<Vec3> visible, BlockPos... reserved) {
        var blocked = java.util.List.of(reserved);
        double best = -1;
        Vec3 target = null;
        outer: for (var side : Direction.Plane.HORIZONTAL) {
            for (int i = 1; i <= 3; i++) {
                var cell = here.relative(side, i);
                if (blocked.contains(cell) || !safe.test(cell)) continue outer;
            }
            var point = Vec3.atCenterOf(here.relative(side, 3)).add(0, .8, 0);
            double score = toward.distSqr(here.relative(side, 3));
            if (score > best && visible.test(point)) {
                best = score;
                target = point;
            }
        }
        if (target != null || blocked.isEmpty()) return target;
        // The bench and chest can occupy the only straight lanes. Check the
        // entire intervening square, including both shoulders of a diagonal.
        corner: for (var side : Direction.Plane.HORIZONTAL) {
            var across = side.getClockWise();
            for (int i = 0; i <= 2; i++) for (int j = 0; j <= 2; j++) {
                if (i == 0 && j == 0) continue;
                var cell = here.relative(side, i).relative(across, j);
                if (blocked.contains(cell) || !safe.test(cell)) continue corner;
            }
            var point = Vec3.atCenterOf(here.relative(side, 2).relative(across, 2)).add(0, .8, 0);
            if (visible.test(point)) return point;
        }
        return null;
    }
}
