package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;

/** One look into a box that the crew's own building receipt names. An empty one is shared storage of that building from
 * then on. One with somebody's things in it stays private until the owner shares the house. */
record AdoptBox(HomeStores homes, StorageLedger ledger, BlockPos pos) implements Skill {
    @Override public Outcome tick(EntityPlayerMPFake p) {
        var home = homes.wanted(pos);
        boolean agreed = homes.agreed(pos);
        var state = p.level().getBlockState(pos);
        // One question, one answer. A box that is gone or was replaced by something else is not asked about again.
        homes.answered(pos);
        if (!state.is(Blocks.CHEST) && !state.is(Blocks.BARREL)) ledger.share(StorageLedger.Location.of(p, pos));
        if (home == null || !state.is(Blocks.CHEST) && !state.is(Blocks.BARREL) || !MenuActions.canUseMenu(p)
                || p.containerMenu != p.inventoryMenu || p.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                || !UseBlock.open(p, pos, state.getBlock())) return Outcome.FAILED;
        try {
            if (!(p.containerMenu instanceof ChestMenu menu)) return Outcome.FAILED;
            // Both halves of a double chest are in the same receipt and in the same menu.
            var mate = BoxSlots.mate(p.level(), pos);
            if (mate != null && homes.wanted(mate) == null) mate = null;
            if (!StorageProof.adoptable(p, pos, menu, agreed)) {
                ledger.leave(StorageLedger.Location.of(p, pos), home);
                if (mate != null) {
                    ledger.leave(StorageLedger.Location.of(p, mate), home);
                    homes.answered(mate);
                }
                Olympus.LOG.info("event=storage_left_private agent={} at={} home={}", p.getScoreboardName(), pos.toShortString(), home);
                return Outcome.SUCCESS;
            }
            if (!StorageProof.adopt(ledger, p, pos, menu, home)) return Outcome.FAILED;
            ledger.share(StorageLedger.Location.of(p, pos));
            if (mate != null && StorageProof.adopt(ledger, p, mate, menu, home)) {
                ledger.share(StorageLedger.Location.of(p, mate));
                homes.answered(mate);
            }
        } finally { p.closeContainer(); }
        Olympus.LOG.info("event=storage_adopted agent={} at={} home={}", p.getScoreboardName(), pos.toShortString(), home);
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return "looking into the storage at " + pos.toShortString(); }
    @Override public void stop(EntityPlayerMPFake p) {}
}
