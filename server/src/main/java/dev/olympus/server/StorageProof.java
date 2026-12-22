package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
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
        return state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE ? "chest" : null;
    }

    /** Call only immediately after verifying payment and placement of an ordinary single box. */
    static boolean placed(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos) {
        if (!Protection.permits(p, pos) || !Sight.sees(p, pos) || !p.isWithinBlockInteractionRange(pos, 0)) return false;
        String kind = kind(p, pos);
        var entity = p.level().getBlockEntity(pos);
        if (kind == null || !(entity instanceof StorageMark mark) || mark.olympus$placement() != 0) return false;
        long id = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        mark.olympus$placed(id);
        entity.setChanged();
        ledger.put(new Entry(Location.of(p, pos), kind, id, mark.olympus$revision(), System.currentTimeMillis(),
                false, Map.of(), Map.of(), Map.of()), mark);
        return true;
    }

    static boolean owns(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos) {
        var entry = ledger.remembered(p, pos);
        if (entry == null || !Protection.permits(p, pos) || !p.isWithinBlockInteractionRange(pos, 0)
                || !Sight.sees(p, pos)) return false;
        var entity = p.level().getBlockEntity(pos);
        if (!entry.kind().equals(kind(p, pos)) || !(entity instanceof StorageMark mark)
                || mark.olympus$placement() != entry.placement()) {
            // The occupant has changed. Don't open it, even when it's another single chest.
            ledger.forget(entry.at());
            return false;
        }
        ledger.witness(entry.at(), mark);
        return true;
    }

    static boolean observe(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu, List<Stack> slots, String item, int delta) {
        return observe(ledger, p, pos, menu, slots, item, delta, null);
    }

    /** Verify the entire permutation and preserve only existing credits. */
    static boolean reordered(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu,
                             List<Stack> expected, Entry before) {
        return before != null && StorageLedger.totals(expected).equals(before.items())
                && StorageLedger.reserved(expected).equals(before.reserved())
                && expected.equals(menu.slots.stream().filter(s -> s.container == menu.getContainer())
                .map(s -> MenuActions.read(s.getItem())).toList())
                && observe(ledger, p, pos, menu, expected, "", 0, before);
    }

    /** After a verified shift-click, only the previously empty tool slot may
     * have changed. Adding spare gear grants no withdrawal credit for it. */
    static boolean stowed(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu,
                          List<Stack> previous, Entry before, int slot) {
        var actual = menu.slots.stream().filter(s -> s.container == menu.getContainer())
                .map(s -> MenuActions.read(s.getItem())).toList();
        if (before == null || actual.size() != 27 || slot < 0 || slot >= 27 || actual.get(slot).count() != 1) return false;
        var unchanged = new java.util.ArrayList<>(actual);
        unchanged.set(slot, Stack.EMPTY);
        return unchanged.equals(previous) && observe(ledger, p, pos, menu, actual, "", 0, before);
    }

    private static boolean observe(StorageLedger ledger, EntityPlayerMPFake p, BlockPos pos, ChestMenu menu,
                                   List<Stack> slots, String item, int delta, Entry confirmed) {
        if (p.containerMenu != menu || !menu.stillValid(p) || menu.getRowCount() != 3
                || !Protection.permits(p, pos) || !p.isWithinBlockInteractionRange(pos, 0) || !Sight.sees(p, pos)
                || !(menu.getContainer() instanceof BlockEntity entity) || p.level().getBlockEntity(pos) != entity
                || !(entity instanceof StorageMark mark)) return false;
        String kind = kind(p, pos);
        if (kind == null) return false;
        var key = Location.of(p, pos);
        var old = ledger.known(key);
        boolean crew = old != null && old.crew() && old.kind().equals(kind) && old.placement() == mark.olympus$placement();
        if (confirmed != null && (!crew || old != confirmed)) return false;
        if (!crew && kind.equals("chest")) {
            ledger.observe(key.dimension(), key.x(), key.y(), key.z(), slots);
            return true;
        }
        var counts = StorageLedger.totals(slots);
        var reserved = StorageLedger.reserved(slots);
        var credit = confirmed != null ? confirmed.credited() : crew && reserved.equals(old.reserved())
                ? StorageLedger.reconcile(old, mark.olympus$revision(), counts, item, delta) : Map.<String, Integer>of();
        var receipt = new Entry(key, kind, crew ? old.placement() : 0, mark.olympus$revision(),
                System.currentTimeMillis(), true, counts, credit, reserved);
        ledger.put(receipt, mark);
        if (crew) ledger.slots(receipt, slots, menu.slots.stream().filter(s -> s.container == menu.getContainer())
                .map(s -> s.getMaxStackSize(s.getItem())).toList());
        return true;
    }

}
