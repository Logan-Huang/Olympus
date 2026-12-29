package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.KilnLoads.Kiln;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

import static dev.olympus.server.MenuActions.*;
import static net.minecraft.world.inventory.AbstractFurnaceMenu.FUEL_SLOT;
import static net.minecraft.world.inventory.AbstractFurnaceMenu.INGREDIENT_SLOT;

/**
 * One visit to a furnace of the crew: put a load in and go, or take out what is done. Nobody stands here while it burns.
 * Every piece is a real click from the pack into the open menu and back, and each click is checked on both sides.
 */
final class KilnMenu implements Skill {
    /** Pieces moved in one tick, each with one click. */
    private static final int CLICKS = 8;

    private final KilnLoads loads;
    private final Kiln kiln;
    private final BlockPos at;
    /** What goes in. Null when the worker only comes for the finished pieces. */
    private final String product, raw;
    private final int pieces;
    private SmeltPlan.Fuel fuel;
    /** For the log: pieces that the crew believed to be done when the menu opened, and those that were. */
    private int known, there;
    private FurnaceMenu menu;
    private List<Stack> expected;
    private int put, fed, lit;
    private boolean packed;
    /** Something of this load lies in the furnace already and stays. */
    private boolean adds;
    private boolean all, counted;
    private Outcome outcome = Outcome.RUNNING;
    private String detail;

    private KilnMenu(KilnLoads loads, Kiln kiln, String product, String raw, int pieces, SmeltPlan.Fuel fuel) {
        this.loads = loads;
        this.kiln = kiln;
        at = SiteKiln.pos(kiln.at);
        this.product = product;
        this.raw = raw;
        this.pieces = pieces;
        this.fuel = fuel;
        detail = product == null ? "emptying the furnace" : "filling the furnace with " + raw;
    }

    static KilnMenu fill(KilnLoads loads, Kiln kiln, String product, String raw, int pieces, SmeltPlan.Fuel fuel) {
        if (pieces < 1 || pieces > 64 || fuel.count() < 1) throw new IllegalArgumentException("Bad furnace load");
        return new KilnMenu(loads, kiln, product, raw, pieces, fuel);
    }

    /** Raw pieces into an empty furnace or onto others, and what the pack has of wood for them. Without any, whoever has some lights them. */
    static KilnMenu lay(KilnLoads loads, Kiln kiln, String product, String raw, int pieces, SmeltPlan.Fuel fuel) {
        if (pieces < 1 || pieces > 64) throw new IllegalArgumentException("Bad furnace load");
        var menu = new KilnMenu(loads, kiln, product, raw, pieces, fuel);
        menu.adds = kiln.total() > 0;
        return menu;
    }

    /** Wood under raw pieces that somebody has left without. */
    static KilnMenu light(KilnLoads loads, Kiln kiln, SmeltPlan.Fuel fuel) {
        if (kiln.cold() < 1 || fuel.count() < 1) throw new IllegalArgumentException("Nothing to light");
        var menu = new KilnMenu(loads, kiln, kiln.product(), null, 0, fuel);
        menu.adds = true;
        menu.detail = "lighting a furnace with " + fuel.id();
        return menu;
    }

    static KilnMenu empty(KilnLoads loads, Kiln kiln) { return new KilnMenu(loads, kiln, null, null, 0, null); }

    /** What is done, however little. Somebody at the row has counted the bricks already, see {@link KilnLoads#along}. */
    static KilnMenu row(KilnLoads loads, Kiln kiln) {
        var menu = empty(loads, kiln);
        menu.counted = true;
        return menu;
    }

    /** Everything, also what waits for wood or still burns. The house is done, or the furnace goes. */
    static KilnMenu clear(KilnLoads loads, Kiln kiln) {
        var menu = empty(loads, kiln);
        menu.all = true;
        return menu;
    }

    /** Only what is done comes out, and nothing goes in. */
    boolean empties() { return product == null && !all; }

    @Override public String detail() { return detail; }
    /** The furnace is fine and the load waits in it. Only this worker has no room for it, or came second. */
    boolean packed() { return packed; }
    /** Nobody has opened the furnace yet, so the same visit can start over from another side. */
    boolean untouched() { return menu == null && outcome == Outcome.RUNNING; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (menu == null) return open(p);
        if (!accessible(p)) return fail("lost access to the furnace");
        // Something picked up in passing is fine. Anything missing is not.
        var observed = inventory(p);
        if (!CraftPlan.unchangedOrAdded(expected, observed)) return fail("the pack changed at the furnace");
        expected = observed;
        return product == null ? empty(p) : fill(p);
    }

    private Outcome open(EntityPlayerMPFake p) {
        if (p.containerMenu != p.inventoryMenu || !canUseMenu(p)
                || p.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)) return fail("inventory menu in use");
        if (!FieldKilns.crews(p.level(), at)) {
            loads.forget(kiln);
            return fail("the furnace is gone");
        }
        boolean ours = !kiln.loaded() || FieldKilns.left(p.level(), at);
        if (!UseBlock.open(p, at, Blocks.FURNACE) || !(p.containerMenu instanceof FurnaceMenu opened)) return fail("cannot open the furnace");
        menu = opened;
        known = kiln.ready(p.level().getServer().getTickCount());
        there = result().getItem().getCount();
        expected = inventory(p);
        // What still burns of an earlier load. The rest of what was in it is done.
        lit = adds ? burns() : 0;
        if (product != null && ours && mate(product, adds, kiln.product(), kiln.total())) {
            Olympus.LOG.info("event=kiln_mate agent={} at={} product={} pieces={} brings={}", p.getScoreboardName(), at.toShortString(),
                    kiln.product(), kiln.total(), product);
            packed = true;
            return fail("a mate was at the furnace first");
        }
        // Somebody else had a hand in it. What is in there now may be theirs, so it stays and the crew looks elsewhere.
        if (!ours && !(kiln.unseen() && blank()) || product != null && (adds ? input().hasItem() && !product.equals(SmeltPlan.smelted(read(input().getItem()).id()))
                : input().hasItem() || fuel().hasItem() || result().hasItem())) {
            Olympus.LOG.info("event=kiln_lost agent={} at={} product={} pieces={}", p.getScoreboardName(), at.toShortString(),
                    kiln.product(), kiln.total());
            loads.taken(kiln, p.level().getServer().getTickCount());
            return fail("somebody else uses the furnace");
        }
        if (raw == null && product != null && !input().hasItem()) {
            close(p, product, result().getItem().getCount(), 0, 0);
            detail = "nothing left to light";
            return outcome = Outcome.SUCCESS;
        }
        if (adds && fuel != null && fuel().hasItem() && !fuel.id().equals(read(fuel().getItem()).id())) {
            if (raw == null) return fail("another kind of wood burns in it");
            fuel = null;
        }
        return outcome;
    }

    /**
     * Whether another one of the crew has filled the furnace since this visit began. Two builders set out for the same empty one, the first laid sand in it,
     * and the second took that for a stranger's. The crew wrote off sixteen panes, and the furnace still stood there when the house was done.
     * @param adds the furnace held some already when this visit began, @param inside what the crew knows to be in it now, @param pieces how many of them
     */
    static boolean mate(String product, boolean adds, String inside, int pieces) {
        return pieces > 0 && (!adds || !product.equals(inside));
    }

    private Outcome fill(EntityPlayerMPFake p) {
        if (put < pieces) {
            int moved = put(p, raw, input(), pieces - put);
            put += moved;
            // From here on it is the crew's, whatever becomes of this worker.
            if (moved > 0) note(p, product, result().getItem().getCount(), input().getItem().getCount(), lit);
            return moved > 0 ? outcome : fail("the furnace took no " + raw);
        }
        if (fuel == null) {
            int inside = input().getItem().getCount();
            close(p, product, result().getItem().getCount(), inside, lit);
            Olympus.LOG.info("event=kiln_laid agent={} at={} product={} pieces={} inside={} tick={}", p.getScoreboardName(), at.toShortString(), product, pieces, inside, p.level().getServer().getTickCount());
            detail = "left " + pieces + " " + product + " for somebody with wood";
            return outcome = Outcome.SUCCESS;
        }
        if (fed < fuel.count()) {
            int moved = put(p, fuel.id(), fuel(), fuel.count() - fed);
            fed += moved;
            if (moved == 0) return fail("the furnace took no " + fuel.id());
            // The first board burns from this tick on, and the piece over it with it.
            note(p, product, result().getItem().getCount(), input().getItem().getCount(), burns());
            if (fed < fuel.count()) return outcome;
        }
        int inside = input().getItem().getCount(), lit = Math.min(inside, burns());
        close(p, product, result().getItem().getCount(), inside, lit);
        if (raw == null) {
            Olympus.LOG.info("event=kiln_lit agent={} at={} product={} pieces={} fuel={}x{} inside={} tick={}", p.getScoreboardName(), at.toShortString(),
                    product, lit, fuel.id(), fuel.count(), inside, p.level().getServer().getTickCount());
            detail = "lit " + lit + " " + product;
            return outcome = Outcome.SUCCESS;
        }
        Olympus.LOG.info("event=kiln_filled agent={} at={} product={} pieces={} fuel={}x{} inside={} tick={}", p.getScoreboardName(), at.toShortString(),
                product, pieces, fuel.id(), fuel.count(), inside, p.level().getServer().getTickCount());
        detail = "left " + pieces + " " + product + " to burn";
        return outcome = Outcome.SUCCESS;
    }

    private Outcome empty(EntityPlayerMPFake p) {
        var done = read(result().getItem());
        var rest = read(input().getItem());
        String found = done.equals(Stack.EMPTY) ? SmeltPlan.smelted(rest.id()) : SmeltPlan.loads(done.id()) ? done.id() : null;
        boolean blank = done.equals(Stack.EMPTY) && rest.equals(Stack.EMPTY);
        if (found == null && !blank) {
            loads.taken(kiln, p.level().getServer().getTickCount());
            return fail("not a load of the crew");
        }
        // Bricks take four stones. An odd one would be left over in the pack, so a load of stone comes out as a whole.
        boolean burning = menu.isLit() || fuel().hasItem();
        // The last flame of a board gets no further stone through. Two people once opened such a furnace sixty times and took nothing out of it.
        boolean through = burns() == 0;
        boolean early = !all && !counted && !through && !rest.equals(Stack.EMPTY) && burning && SmeltPlan.whole(found) && !loads.early(kiln, found, done.count(), SchematicSupply.held(p).getOrDefault(found, 0), p.level().getServer().getTickCount());
        int taken = 0;
        if (!done.equals(Stack.EMPTY) && !early) {
            if (!hasRoom(p, result().getItem())) {
                packed = true;
                return fail("no room for " + done.count() + " " + done.id());
            }
            if (!take(p, result(), done)) return fail("output not confirmed");
            taken = done.count();
            done = Stack.EMPTY;
        }
        // What waits for wood stays for whoever has some.
        boolean waits = !all && through && kiln.cold() > 0;
        // The fire is out and nothing will light it again. Take the raw pieces back and start over.
        if (!rest.equals(Stack.EMPTY) && (all || !burning) && !waits && take(p, input(), rest)) rest = Stack.EMPTY;
        // A spare board would keep the next worker from filling the furnace.
        if (rest.equals(Stack.EMPTY) && fuel().hasItem()) take(p, fuel(), read(fuel().getItem()));
        close(p, found, done.count(), rest.count(), burns());
        Olympus.LOG.info("event=kiln_emptied agent={} at={} product={} pieces={} left={} tick={} known={} there={}", p.getScoreboardName(), at.toShortString(),
                found, taken, done.count() + rest.count(), p.level().getServer().getTickCount(), known, there);
        detail = "took " + taken + " " + found;
        return outcome = Outcome.SUCCESS;
    }

    /** One stack of the pack at a time, one click for each piece and the rest back into its slot. Returns the pieces moved. */
    private int put(EntityPlayerMPFake p, String id, Slot target, int wanted) {
        int from = -1;
        for (int i = 0; i < expected.size(); i++) if (expected.get(i).id().equals(id)
                && (from < 0 || expected.get(i).count() < expected.get(from).count())) from = i;
        if (from < 0) return 0;
        var index = menu.findSlot(p.getInventory(), from);
        if (index.isEmpty()) return 0;
        var source = menu.getSlot(index.getAsInt());
        var stack = expected.get(from);
        int before = target.getItem().getCount(), n = Math.min(CLICKS, Math.min(wanted, stack.count()));
        if (!stack.equals(read(source.getItem())) || !source.mayPickup(p) || !target.mayPlace(source.getItem())
                || before > 0 && !id.equals(read(target.getItem()).id())) return 0;
        click(p, source.index, 0, ContainerInput.PICKUP);
        for (int i = 0; i < n && p.containerMenu == menu; i++) click(p, target.index, 1, ContainerInput.PICKUP);
        if (p.containerMenu == menu && !menu.getCarried().isEmpty()) click(p, source.index, 0, ContainerInput.PICKUP);
        if (p.containerMenu != menu || !menu.getCarried().isEmpty()) return 0;
        int moved = target.getItem().getCount() - before;
        expected.set(from, stack.count() == moved ? Stack.EMPTY : new Stack(id, stack.count() - moved));
        return expected.equals(inventory(p)) ? moved : 0;
    }

    /** Pieces that the fire in here still gets through, by the flame and the slot. */
    private int burns() {
        return SmeltPlan.burns(wood(), fuel().getItem().getCount(), flame(), menu.getBurnProgress());
    }
    private String wood() { return fuel().hasItem() ? read(fuel().getItem()).id() : kiln.wood(); }
    private float flame() { return menu.isLit() ? menu.getLitProgress() : 0; }
    /** Ticks that the piece on top is in the fire already. Without a flame the arrow runs back, and what it shows now is no longer true in a moment. */
    private int arrow() { return menu.isLit() ? (int) (menu.getBurnProgress() * SmeltPlan.COOK_TICKS) : 0; }

    /** One from before a restart may as well be empty. */
    private boolean blank() { return !input().hasItem() && !fuel().hasItem() && !result().hasItem(); }

    private Slot input() { return menu.getSlot(INGREDIENT_SLOT); }
    private Slot fuel() { return menu.getSlot(FUEL_SLOT); }
    private Slot result() { return menu.getResultSlot(); }

    private boolean accessible(EntityPlayerMPFake p) {
        return p.containerMenu == menu && canUseMenu(p) && Protection.permits(p, at) && !Protection.blocked(p.level(), p.blockPosition())
                && p.isWithinBlockInteractionRange(at, 0) && (Sight.sees(p, at) || UseBlock.seesFurnaceTop(p, at));
    }

    /** Write down what is in the furnace, and on the furnace itself that the last hand in it was the crew's. */
    private void note(EntityPlayerMPFake p, String what, int finished, int cooking, int lit) {
        int now = p.level().getServer().getTickCount();
        loads.closed(kiln, what, finished, cooking, lit, arrow(), SiteKiln.cell(p.blockPosition()), now);
        kiln.burns(wood(), now + SmeltPlan.slot(wood(), fuel().getItem().getCount(), flame()));
        FieldKilns.leave(p.level(), at, finished + cooking > 0);
    }

    private void close(EntityPlayerMPFake p, String what, int finished, int cooking, int lit) {
        note(p, what, finished, cooking, lit);
        if (p.containerMenu == menu) p.closeContainer();
    }

    private Outcome fail(String reason) {
        detail = reason;
        return outcome = Outcome.FAILED;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (outcome == Outcome.RUNNING) fail("interrupted at the furnace");
        if (menu == null || p.containerMenu != menu || p.isRemoved()) return;
        // Half a load without its fuel. Take it back. What cannot be taken back is written down as the crew's already.
        // Stones that lie there without wood are fine as they are.
        if (put > 0 && !adds && fuel != null && accessible(p)) {
            for (var slot : List.of(input(), fuel(), result())) if (slot.hasItem()) take(p, slot, read(slot.getItem()));
            close(p, product, result().getItem().getCount(), input().getItem().getCount(), input().getItem().getCount());
        } else p.closeContainer();
    }
}
