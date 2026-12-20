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
        if (p.containerMenu != menu || !menu.stillValid(p) || menu.getRowCount() != 3
                || !Protection.permits(p, pos) || !p.isWithinBlockInteractionRange(pos, 0) || !Sight.sees(p, pos)
                || !(menu.getContainer() instanceof BlockEntity entity) || p.level().getBlockEntity(pos) != entity
                || !(entity instanceof StorageMark mark)) return false;
        String kind = kind(p, pos);
        if (kind == null) return false;
        var key = Location.of(p, pos);
        var old = ledger.known(key);
        boolean crew = old != null && old.crew() && old.kind().equals(kind) && old.placement() == mark.olympus$placement();
        if (!crew && kind.equals("chest")) {
            ledger.observe(key.dimension(), key.x(), key.y(), key.z(), slots);
            return true;
        }
        var counts = StorageLedger.totals(slots);
        var reserved = StorageLedger.reserved(slots);
        var credit = crew && reserved.equals(old.reserved())
                ? StorageLedger.reconcile(old, mark.olympus$revision(), counts, item, delta) : Map.<String, Integer>of();
        ledger.put(new Entry(key, kind, crew ? old.placement() : 0, mark.olympus$revision(),
                System.currentTimeMillis(), true, counts, credit, reserved), mark);
        if (crew) ledger.slots(key, slots);
        return true;
    }

}
