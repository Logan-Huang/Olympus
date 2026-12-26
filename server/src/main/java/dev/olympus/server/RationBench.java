package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.Skill.Outcome;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** One stationary placement beside a hungry player. Never cut a borrowed table or walk after a drop. */
final class RationBench {
    final BlockPos table;
    private final EntityPlayerMPFake patient;
    private final Vec3 feet;
    private final Kit kit;
    private boolean placed, mined;
    private BlockCut cut;
    private Packing packing;
    private int ticks, breaks, pickups;

    /** A number-key swap must not move an ingredient or the destination of the quoted recipes. */
    record Kit(int slot, int hand, int count) {
        static Kit quote(List<CraftPlan.Stack> stock) {
            if (stock.size() != 36 || stock.contains(CraftPlan.Stack.EMPTY)) return null;
            int slot = -1;
            for (int i = 0; i < stock.size(); i++) {
                if (!stock.get(i).id().equals("crafting_table")) continue;
                if (slot >= 0 || stock.get(i).count() < 2) return null;
                slot = i;
            }
            if (slot < 0) return null;
            int hand = slot < 9 ? slot : 0;
            var recipe = List.of("arrow", "feather", "stick", "flint");
            while (hand < 9 && recipe.contains(stock.get(hand).id())) hand++;
            if (hand == 9) return null;
            return new Kit(slot, hand, stock.get(slot).count());
        }

        boolean reserved(Map<String, Integer> due) { return due.getOrDefault("crafting_table", 0) >= count; }

        List<ItemStack> placed(List<ItemStack> before) {
            var after = new ArrayList<>(before);
            after.set(slot, before.get(hand));
            after.set(hand, before.get(slot).copyWithCount(count - 1));
            return after;
        }

        Packing equip(List<ItemStack> paid, int axe) {
            var cutting = new ArrayList<>(paid);
            if (axe >= 9) Collections.swap(cutting, axe, hand);
            int tool = axe >= 9 ? hand : axe;
            int stack = axe >= 9 ? axe : hand;
            var waiting = new ArrayList<>(cutting);
            var worn = cutting.get(tool).copy();
            worn.setDamageValue(worn.getDamageValue() + 1);
            waiting.set(tool, worn);
            var restored = new ArrayList<>(waiting);
            restored.set(stack, waiting.get(stack).copyWithCount(count));
            return new Packing(cutting, waiting, restored);
        }
    }

    /** Match the exact hotbar swap, one point of wear and a pickup into the original remainder. */
    record Packing(List<ItemStack> cutting, List<ItemStack> waiting, List<ItemStack> restored) {
        Outcome pickup(int gained, List<ItemStack> current) {
            if (gained == 1 && RecoveryPack.unchanged(restored, current)) return Outcome.SUCCESS;
            return gained == 0 && RecoveryPack.unchanged(waiting, current) ? Outcome.RUNNING : Outcome.FAILED;
        }
    }

    private RationBench(EntityPlayerMPFake p, BlockPos table, Kit kit) {
        this.table = table;
        this.kit = kit;
        patient = p;
        feet = p.position();
    }

    static RationBench find(EntityPlayerMPFake p, Claims claims, List<CraftPlan.Stack> stock) {
        var kit = Kit.quote(stock);
        if (kit == null || axe(p) < 0 || claims.inYard(p.blockPosition()) || claims.building(p.blockPosition())) return null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var pos = p.blockPosition().relative(side);
            if (landing(p, claims, pos)) return new RationBench(p, pos, kit);
        }
        return null;
    }

    private static boolean landing(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        if (!claims.availableStation(p, pos) || claims.inYard(pos) || claims.building(pos)
                || !claims.availableStation(p, pos.below()) || claims.building(pos.below())
                || !Protection.permits(p, pos) || !Protection.permits(p, pos.below())
                || p.getBoundingBox().intersects(new AABB(pos)) || Place.occupied(p, pos)
                || !p.getBoundingBox().inflate(1, .5, 1).contains(Vec3.atCenterOf(pos))) return false;
        var hit = Place.support(p, pos, true);
        return hit != null && hit.getBlockPos().equals(pos.below()) && p.level().getBlockState(pos).isAir()
                && HoleSight.sound(p.level().getBlockState(pos.below()));
    }

    // BlockCut.bare selects precisely HoleSight.best, which leaves two uses in reserve.
    private static int axe(EntityPlayerMPFake p) {
        int slot = HoleSight.best(p, Blocks.CRAFTING_TABLE.defaultBlockState());
        if (slot < 0) return -1;
        var tool = p.getInventory().getItem(slot);
        return tool.is(ItemTags.AXES) && tool.getComponentsPatch().forget(key -> key == DataComponents.DAMAGE).isEmpty()
                ? slot : -1;
    }

    boolean reserved(Map<String, Integer> due) { return kit.reserved(due); }
    boolean placed() { return placed; }

    boolean stillHere(EntityPlayerMPFake p, Claims claims, Skill owner) {
        return patient == p && feet.distanceToSqr(p.position()) < 1e-6 && Protection.permits(p, table.below())
                && claims.availableStation(p, table.below()) && !claims.building(table.below())
                && !claims.inYard(p.blockPosition()) && !claims.building(p.blockPosition())
                && (!placed || !claims.availableStation(p, table) && claims.acquire(p, table, owner));
    }

    List<ItemStack> place(EntityPlayerMPFake p, Claims claims, Skill owner, List<ItemStack> before) {
        if (!Farm.ready(p, true) || !landing(p, claims, table) || !Craft.select(p, kit.hand())) return null;
        var action = new Place(claims, "crafting_table", table);
        try {
            placed = action.tick(p) == Outcome.SUCCESS;
        } finally {
            action.stop(p);
        }
        var expected = kit.placed(before);
        return placed && claims.acquire(p, table, owner) && RecoveryPack.unchanged(expected, RecoveryPack.inventory(p))
                ? expected : null;
    }

    Outcome recover(EntityPlayerMPFake p, List<ItemStack> paid) {
        if (++ticks > 100 || !Farm.ready(p, true)) return Outcome.FAILED;
        var current = RecoveryPack.inventory(p);
        if (mined) return packing.pickup(p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE) - pickups, current);
        if (!Sight.sees(p, table) || !p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE)
                || Place.occupied(p, table) || Place.occupied(p, table.above())) return Outcome.FAILED;
        if (cut == null) {
            int axe = axe(p);
            if (axe < 0 || !RecoveryPack.unchanged(paid, current)
                    || p.getInventory().getSelectedSlot() != kit.hand()) return Outcome.FAILED;
            packing = kit.equip(paid, axe);
            breaks = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE);
            pickups = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE);
            cut = BlockCut.bare(table, Vec3.atCenterOf(table),
                    (at, state) -> placed && at.equals(table) && state.is(Blocks.CRAFTING_TABLE));
        } else if (!RecoveryPack.unchanged(packing.cutting(), current)) return Outcome.FAILED;
        var result = cut.tick(p);
        if (result != Outcome.SUCCESS) return result;
        mined = true;
        return p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == breaks + 1
                && RecoveryPack.unchanged(packing.waiting(), RecoveryPack.inventory(p)) ? Outcome.RUNNING : Outcome.FAILED;
    }

    void stop(EntityPlayerMPFake p, Claims claims, Skill owner) {
        if (cut != null) cut.stop(patient);
        if (placed && !mined && p == patient && !p.isRemoved() && !claims.availableStation(p, table)
                && claims.acquire(p, table, owner) && Protection.permits(p, table) && Sight.sees(p, table)
                && p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE)) Workshop.left(p.level(), table);
    }
}
