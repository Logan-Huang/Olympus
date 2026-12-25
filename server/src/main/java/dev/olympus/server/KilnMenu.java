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
    private final SmeltPlan.Fuel fuel;
    private FurnaceMenu menu;
    private List<Stack> expected;
    private int put, fed;
    private boolean packed;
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

    static KilnMenu empty(KilnLoads loads, Kiln kiln) { return new KilnMenu(loads, kiln, null, null, 0, null); }

    @Override public String detail() { return detail; }
    /** The furnace is fine and the load waits in it. Only this worker has no room for it. */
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
        expected = inventory(p);
        // Somebody else had a hand in it. What is in there now may be theirs, so it stays and the crew looks elsewhere.
        if (!ours || product != null && (input().hasItem() || fuel().hasItem() || result().hasItem())) {
            Olympus.LOG.info("event=kiln_lost agent={} at={} product={} pieces={}", p.getScoreboardName(), at.toShortString(),
                    kiln.product(), kiln.total());
            loads.taken(kiln, p.level().getServer().getTickCount());
            return fail("somebody else uses the furnace");
        }
        return outcome;
    }

    private Outcome fill(EntityPlayerMPFake p) {
        if (put < pieces) {
            int moved = put(p, raw, input(), pieces - put);
            put += moved;
            // From here on it is the crew's, whatever becomes of this worker.
            if (moved > 0) note(p, product, 0, put);
            return moved > 0 ? outcome : fail("the furnace took no " + raw);
        }
        if (fed < fuel.count()) {
            int moved = put(p, fuel.id(), fuel(), fuel.count() - fed);
            fed += moved;
            if (moved == 0) return fail("the furnace took no " + fuel.id());
            note(p, product, 0, put);
            if (fed < fuel.count()) return outcome;
        }
        close(p, product, 0, pieces);
        Olympus.LOG.info("event=kiln_filled agent={} at={} product={} pieces={} fuel={}x{}", p.getScoreboardName(), at.toShortString(),
                product, pieces, fuel.id(), fuel.count());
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
        boolean early = !rest.equals(Stack.EMPTY) && burning && SmeltPlan.whole(found) && !loads.early(kiln, found, done.count(), p.level().getServer().getTickCount());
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
        // The fire is out and nothing will light it again. Take the raw pieces back and start over.
        if (!rest.equals(Stack.EMPTY) && !burning && take(p, input(), rest)) rest = Stack.EMPTY;
        // A spare board would keep the next worker from filling the furnace.
        if (rest.equals(Stack.EMPTY) && fuel().hasItem()) take(p, fuel(), read(fuel().getItem()));
        close(p, found, done.count(), rest.count());
        Olympus.LOG.info("event=kiln_emptied agent={} at={} product={} pieces={} left={}", p.getScoreboardName(), at.toShortString(),
                found, taken, done.count() + rest.count());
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

    private Slot input() { return menu.getSlot(INGREDIENT_SLOT); }
    private Slot fuel() { return menu.getSlot(FUEL_SLOT); }
    private Slot result() { return menu.getResultSlot(); }

    private boolean accessible(EntityPlayerMPFake p) {
        return p.containerMenu == menu && canUseMenu(p) && Protection.permits(p, at) && !Protection.blocked(p.level(), p.blockPosition())
                && p.isWithinBlockInteractionRange(at, 0) && (Sight.sees(p, at) || UseBlock.seesFurnaceTop(p, at));
    }

    /** Write down what is in the furnace, and on the furnace itself that the last hand in it was the crew's. */
    private void note(EntityPlayerMPFake p, String what, int finished, int cooking) {
        loads.closed(kiln, what, finished, cooking, SiteKiln.cell(p.blockPosition()), p.level().getServer().getTickCount());
        FieldKilns.leave(p.level(), at, finished + cooking > 0);
    }

    private void close(EntityPlayerMPFake p, String what, int finished, int cooking) {
        note(p, what, finished, cooking);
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
        if (put > 0 && accessible(p)) {
            for (var slot : List.of(input(), fuel(), result())) if (slot.hasItem()) take(p, slot, read(slot.getItem()));
            close(p, product, result().getItem().getCount(), input().getItem().getCount());
        } else p.closeContainer();
    }
}
