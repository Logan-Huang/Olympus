package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import dev.olympus.server.StorageLedger.Entry;
import dev.olympus.server.StorageLedger.Location;

/** Survival checks at the boundary between a remembered room and an accessible menu. */
final class StorageProof {
    private StorageProof() {}
    private static String kind(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        if (state.is(Blocks.BARREL)) return "barrel";
        return state.is(Blocks.CHEST) && (state.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                || BoxSlots.mate(p.level(), pos) != null) ? "chest" : null;
    }

    private static boolean near(EntityPlayerMPFake p, BlockPos pos) {
        return Protection.permits(p, pos) && Sight.sees(p, pos) && p.isWithinBlockInteractionRange(pos, 0);
    }

    /** Call only immediately after verifying payment and placement of an ordinary box, or for the second time to
     * name the building it belongs to. A box that carries a mark was set down by the crew, also when its record is gone. */
    static boolean placed(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, String home) {
        String kind = kind(p, pos);
        if (kind == null || !near(p, pos)) return false;
        var entity = p.level().getBlockEntity(pos);
        if (!(entity instanceof StorageMark mark)) return false;
        var old = ledger.known(Location.of(p, pos));
        if (old != null && old.crew() && old.placement() == mark.olympus$placement()) {
            if (old.home().isEmpty() && !home.isEmpty()) ledger.rename(old, home, mark);
            return true;
        }
        if (mark.olympus$placement() == 0) mark(entity, mark);
        ledger.put(new Entry(Location.of(p, pos), kind, mark.olympus$placement(), mark.olympus$revision(),
                System.currentTimeMillis(), false, Map.of(), Map.of(), Map.of(), home), mark);
        return true;
    }

    private static void mark(net.minecraft.world.level.block.entity.BlockEntity entity, StorageMark mark) {
        mark.olympus$placed(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        entity.setChanged();
    }

    /** The rule of {@link StorageLedger#adoptable} for the box in the open menu, with both halves of a double chest as the one box a player sees. */
    static boolean adoptable(EntityPlayerMPFake p, BlockPos pos, ChestMenu menu, boolean agreed) {
        var box = BoxSlots.of(p, pos, menu);
        return box != null && StorageLedger.adoptable(marked(p, pos), BoxSlots.read(box.own()), agreed)
                && (box.mate() == null || StorageLedger.adoptable(marked(p, box.mate()), BoxSlots.read(box.other()), agreed));
    }

    private static boolean marked(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockEntity(pos) instanceof StorageMark mark && mark.olympus$placement() != 0;
    }

    /** Take over a box that the crew's own building receipt names, with its menu open, once {@link StorageLedger#adoptable} allows it.
     * Whatever is in it stays without credit, so nobody on the crew spends it. */
    static boolean adopt(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu, String home) {
        if (p.containerMenu != menu || !menu.stillValid(p) || !near(p, pos) || home.isEmpty()) return false;
        var box = BoxSlots.of(p, pos, menu);
        String kind = kind(p, pos);
        var entity = p.level().getBlockEntity(pos);
        if (box == null || kind == null || !(entity instanceof StorageMark mark)) return false;
        if (mark.olympus$placement() == 0) mark(entity, mark);
        var stacks = BoxSlots.read(box.own());
        var entry = new Entry(Location.of(p, pos), kind, mark.olympus$placement(), mark.olympus$revision(),
                System.currentTimeMillis(), true, StorageLedger.totals(stacks), Map.of(), StorageLedger.reserved(stacks), home);
        ledger.put(entry, mark);
        ledger.slots(entry, stacks, limits(box.own()));
        return true;
    }

    private static List<Integer> limits(List<Slot> slots) {
        return slots.stream().map(s -> s.getMaxStackSize(s.getItem())).toList();
    }

    static boolean owns(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos) {
        var entry = ledger.remembered(p, pos);
        if (entry == null || !near(p, pos)) return false;
        var entity = p.level().getBlockEntity(pos);
        if (!entry.kind().equals(kind(p, pos)) || !(entity instanceof StorageMark mark)
                || mark.olympus$placement() != entry.placement()) {
            // The occupant has changed. Don't open it, even when it's another single chest.
            ledger.forget(entry.at());
            return false;
        }
        // Somebody else's chest beside ours makes one box of the two. Keep out while it stands there.
        if (!shared(ledger, p, BoxSlots.mate(p.level(), pos))) return false;
        ledger.witness(entry.at(), mark);
        return true;
    }

    /** Whether the other half of a double chest is the crew's as well. True without one. */
    private static boolean shared(StorageLedger ledger, EntityPlayerMPFake p, BlockPos mate) {
        if (mate == null) return true;
        var entry = ledger.remembered(p, mate);
        return entry != null && Protection.permits(p, mate) && p.level().getBlockEntity(mate) instanceof StorageMark mark
                && mark.olympus$placement() == entry.placement();
    }

    static boolean observe(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu, List<Stack> slots, String item, int delta) {
        return observe(ledger, p, pos, menu, slots, item, delta, null);
    }

    /** Verify the entire permutation and preserve only existing credits. */
    static boolean reordered(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu,
                             List<Stack> expected, Entry before) {
        return before != null && StorageLedger.totals(expected).equals(before.items())
                && StorageLedger.reserved(expected).equals(before.reserved())
                && expected.equals(read(p, pos, menu))
                && observe(ledger, p, pos, menu, expected, "", 0, before);
    }

    /** After a verified shift-click, only the previously empty tool slot may
     * have changed. Adding spare gear grants no withdrawal credit for it. */
    static boolean stowed(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu,
                          List<Stack> previous, Entry before, int slot) {
        var actual = read(p, pos, menu);
        if (before == null || actual.size() != BoxSlots.SIZE || slot < 0 || slot >= BoxSlots.SIZE || actual.get(slot).count() != 1) return false;
        var unchanged = new java.util.ArrayList<>(actual);
        unchanged.set(slot, Stack.EMPTY);
        return unchanged.equals(previous) && observe(ledger, p, pos, menu, actual, "", 0, before);
    }

    private static List<Stack> read(EntityPlayerMPFake p, BlockPos pos, ChestMenu menu) {
        var box = BoxSlots.of(p, pos, menu);
        return box == null ? List.of() : BoxSlots.read(box.own());
    }

    private static boolean observe(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu,
                                   List<Stack> slots, String item, int delta, Entry confirmed) {
        if (p.containerMenu != menu || !menu.stillValid(p) || slots.size() != BoxSlots.SIZE || !near(p, pos)) return false;
        var box = BoxSlots.of(p, pos, menu);
        String kind = kind(p, pos);
        if (box == null || kind == null || !(p.level().getBlockEntity(pos) instanceof StorageMark mark)) return false;
        var key = Location.of(p, pos);
        var old = ledger.known(key);
        boolean crew = old != null && old.crew() && old.kind().equals(kind) && old.placement() == mark.olympus$placement();
        if (confirmed != null && (!crew || old != confirmed)) return false;
        if (box.mate() != null) {
            var second = ledger.remembered(p, box.mate());
            if (!crew || !shared(ledger, p, box.mate())) return false;
            // One menu, two receipts. A change in either half counts up the revision of both. After a confirmed move
            // of ours the half that still holds the same items has not been touched by anybody.
            var rest = BoxSlots.read(box.other());
            int here = delta == 0 ? 0 : count(slots, item) - old.items().getOrDefault(item, 0);
            int there = delta == 0 ? 0 : count(rest, item) - second.items().getOrDefault(item, 0);
            boolean ours = confirmed != null || delta != 0 && here + there == delta;
            count(ledger, old, (StorageMark) p.level().getBlockEntity(pos), slots, box.own(), item, ours ? here : 0, ours, confirmed != null);
            count(ledger, second, (StorageMark) p.level().getBlockEntity(box.mate()), rest, box.other(), item, ours ? there : 0, ours, false);
            return true;
        }
        if (!crew && kind.equals("chest")) {
            ledger.observe(key.dimension(), key.x(), key.y(), key.z(), slots);
            return true;
        }
        count(ledger, crew ? old : new Entry(key, kind, 0, 0, 0, false, Map.of(), Map.of(), Map.of(), ""), mark, slots, box.own(),
                item, delta, false, confirmed != null);
        return true;
    }

    private static int count(List<Stack> slots, String item) { return StorageLedger.totals(slots).getOrDefault(item, 0); }

    /** Write down what the menu shows of one box.
     * @param untouched the crew's own move just ended, so a half with the same items keeps its credits
     * @param confirmed the whole arrangement was checked, credits stay */
    private static void count(StorageLedger ledger, Entry old, StorageMark mark, List<Stack> stacks, List<Slot> slots,
                              String item, int delta, boolean untouched, boolean confirmed) {
        var counts = StorageLedger.totals(stacks);
        var reserved = StorageLedger.reserved(stacks);
        boolean same = reserved.equals(old.reserved());
        var credit = confirmed || untouched && delta == 0 && same && counts.equals(old.items()) ? old.credited()
                : old.crew() && same ? StorageLedger.reconcile(old, mark.olympus$revision(), counts, item, delta) : Map.<String, Integer>of();
        var receipt = new Entry(old.at(), old.kind(), old.placement(), mark.olympus$revision(),
                System.currentTimeMillis(), true, counts, credit, reserved, old.home());
        ledger.put(receipt, mark);
        if (old.crew()) ledger.slots(receipt, stacks, limits(slots));
    }
}
