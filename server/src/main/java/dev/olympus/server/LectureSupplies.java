package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;

import static dev.olympus.server.Progression.count;

/** Work backwards from the missing lecterns. Keep the last book for the actual trade. */
final class LectureSupplies extends JobSteps {
    private final Tasks tasks;
    private final int stations;
    private final boolean reserve;
    private int steps;

    LectureSupplies(Tasks tasks, int stations, boolean reserve) {
        this.tasks = tasks;
        this.stations = stations;
        this.reserve = reserve;
    }

    @Override String name() { return "preparing lecterns"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (++steps > 20) return fail("supply limit reached");
        int missing = stations - count(p, Items.LECTERN);
        if (missing <= 0) return null;
        int cases = Math.max(0, missing - count(p, Items.BOOKSHELF));
        int books = cases * 3 + (reserve ? 1 : 0) - count(p, Items.BOOK);
        if (books > 0) {
            int paper = books * 3 - count(p, Items.PAPER);
            if (count(p, Items.LEATHER) < books || paper > count(p, Items.SUGAR_CANE))
                return fail("need " + books + " more books or leather and paper");
            if (paper > 0) return tasks.craft("paper", Math.ceilDiv(paper, 3));
            return tasks.craft("book", books);
        }
        var stock = MenuActions.inventory(p);
        if (CraftPlan.prepare("lectern", missing, 3, stock).isPresent()) return tasks.craft("lectern", missing);
        if (cases > 0 && CraftPlan.prepare("bookshelf", cases, 3, stock).isPresent()) return tasks.craft("bookshelf", cases);
        if (cases == 0 && CraftPlan.prepare("slab", 1, 3, stock).isPresent()) return tasks.craft("slab", 1);
        if (p.getInventory().getNonEquipmentItems().stream()
                .anyMatch(s -> s.is(ItemTags.LOGS) && s.getComponentsPatch().isEmpty())) return tasks.craft("planks", 1);
        return tasks.nearbyWood(Math.max(1, cases * 2));
    }
}
