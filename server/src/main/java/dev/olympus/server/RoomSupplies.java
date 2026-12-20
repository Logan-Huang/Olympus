package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.Interior.Piece;

import java.util.HashSet;
import java.util.List;

/** One short errand for a missing fitting. The next shift checks actual inventory
 * and receipts again. No reservation in this class can pay for a placement. */
class RoomSupplies extends JobSteps {
    record Order(String description, Skill action) {}
    private final Order order;
    private final Interior room;
    private final Tasks tasks;
    private int stage;

    RoomSupplies(Order order, Interior room, Tasks tasks) {
        this.order = order;
        this.room = room;
        this.tasks = tasks;
    }

    static Order source(Agent agent, EntityPlayerMPFake p, Tasks tasks, String wood, List<Piece> remaining, boolean allowHunt) {
        var held = GalleryRoof.counts(MenuActions.inventory(p));
        var need = FurnitureStock.needs(remaining.stream().map(Piece::kind).toList(), held, wood);
        if (need.isEmpty()) return null;
        var box = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, need));
        if (box != null) return new Order("room supplies from storage", box);
        int timber = need.getOrDefault(StudioTimber.log(wood), 0);
        if (timber > 0) {
            int count = Math.min(6, timber);
            return new Order(StudioTimber.describe(wood, count), new Gather(tasks.claims(), count, null, 48)
                    .ofWood(wood).search(GroveMemory.bearing(agent.slot(), 1)));
        }
        int stone = need.getOrDefault("cobblestone", 0);
        if (stone > 0) {
            var trip = tasks.quarry(stone);
            if (trip.supplied(p, stone)) return new Order("stone for the furnace", trip);
        }
        if (allowHunt && need.containsKey("white_wool")) {
            var trip = Hunt.forRoom(p, tasks.claims(), tasks.settlement, true);
            if (trip != null) return new Order("white wool for the bed", trip);
        }
        if (need.containsKey("sugar_cane")) {
            var trip = BookCane.find(p, tasks);
            if (trip != null) return new Order("sugar cane for paper", trip);
        }
        if (allowHunt && need.containsKey("leather")) {
            var trip = Hunt.forRoom(p, tasks.claims(), tasks.settlement, false);
            if (trip != null) return new Order("leather for the books", trip);
        }
        return null;
    }

    @Override String name() { return "supplying " + order.description(); }
    @Override public String skillName() { return "build"; }

    @Override Skill next(EntityPlayerMPFake actor) {
        if (stage++ == 0) return order.action();
        if (stage == 2 && actor.blockPosition().distSqr(room.outside()) > 4 * 4)
            return ForestReturn.homeward(tasks, actor, room.outside(), 3);
        return null;
    }

    @Override public void stop(EntityPlayerMPFake actor) {
        if (stage == 0) order.action().stop(actor);
        super.stop(actor);
    }
}
