package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Puts what a chest held before the blast back into the new chest in its place, as far as this resident carries it. */
final class PutBack implements Skill {
    private final Tasks tasks;
    private final BlockPos box;
    /** Shared with the repair. What is in the chest again leaves this list. */
    private final Map<String, Integer> owed;
    /** How much of that the crew had brought itself. The rest is somebody's own, and nobody on the crew spends it. */
    private final Map<String, Integer> ours;
    private Skill action;
    private DeliveryChest chest;
    private String item;
    private int count, ticks, walks, visits;
    private String detail;

    PutBack(Tasks tasks, BlockPos box, Map<String, Integer> owed, Map<String, Integer> ours) {
        this.ours = ours;
        this.tasks = tasks;
        this.box = box.immutable();
        this.owed = owed;
        detail = "putting things back into the chest at " + box.toShortString();
    }

    /** An owed item this resident could bring back, or null. */
    static String carried(EntityPlayerMPFake p, Map<String, Integer> owed) {
        var held = StorageLedger.totals(MenuActions.inventory(p));
        for (var e : owed.entrySet()) if (e.getValue() > 0 && held.getOrDefault(e.getKey(), 0) > 0 && TransferPlan.allowed(e.getKey())) return e.getKey();
        return null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 1600) return fail("the chest is out of reach");
        if (action != null) {
            var result = action.tick(p);
            if (result == Outcome.RUNNING) return result;
            action.stop(p);
            // Some of the walls are open and some are not. Look again from where that walk has ended.
            boolean lost = result == Outcome.FAILED;
            if (lost && (item != null || walks + visits > 4)) return fail(action.detail());
            action = null;
            if (lost) return Outcome.RUNNING;
            if (item != null) {
                owed.computeIfPresent(item, (id, left) -> left > count ? left - count : null);
                int own = Math.min(count, ours.getOrDefault(item, 0));
                ours.computeIfPresent(item, (id, left) -> left > own ? left - own : null);
                if (count > own) tasks.storage().withhold(new LinkedHashSet<>(List.of(StorageLedger.Location.of(p, chest.at()), StorageLedger.Location.of(p, chest.partner()))),
                        item, count - own);
                item = null;
            }
            return Outcome.RUNNING;
        }
        var next = carried(p, owed);
        if (next == null) return Outcome.SUCCESS;
        chest = DeliveryChest.at(p, box);
        if (chest == null || !HouseWalk.within(p, box)) return approach(p);
        if (!p.onGround()) return Outcome.RUNNING;
        item = next;
        count = Math.min(64, Math.min(owed.get(next), StorageLedger.totals(MenuActions.inventory(p)).get(next)));
        action = Transfer.delivery(item, count, chest, tasks.storage());
        return Outcome.RUNNING;
    }

    /** The plain walk ends at a wall. Close to the house the one that knows doors and rooms goes on. */
    private Outcome approach(EntityPlayerMPFake p) {
        var house = tasks.homes.at(box);
        if (house != null && house.near(p.blockPosition())) {
            if (++visits > 3) return fail("the chest is not in view");
            action = HouseWalk.to(house, tasks.homes.sight(house), tasks.claims(), box);
        } else {
            if (++walks > 3) return fail("no way to the chest");
            action = new Walk(box, house == null ? 2 : HomeStores.MARGIN);
        }
        return Outcome.RUNNING;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (action != null) action.stop(p);
        action = null;
    }

    private Outcome fail(String why) {
        detail = why;
        return Outcome.FAILED;
    }
}
