package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;

/** Take an empty box of the crew down and along. It looks inside first and leaves a box alone that holds anything. */
final class PackBox implements Skill {
    private final Claims claims;
    private final StorageLedger ledger;
    private final BlockPos pos;
    private SchematicBreak cut;
    private StorageMark mark;
    private long revision;
    private String detail;

    PackBox(Claims claims, StorageLedger ledger, BlockPos pos) {
        this.claims = claims;
        this.ledger = ledger;
        this.pos = pos.immutable();
        detail = "taking the empty chest at " + pos.toShortString() + " along";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (cut == null) {
            if (!MenuActions.canUseMenu(p) || !ledger.owns(p, pos) || p.containerMenu != p.inventoryMenu
                    || p.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                    || !UseBlock.open(p, pos, p.level().getBlockState(pos).getBlock())) return fail("chest unavailable");
            try {
                var box = p.containerMenu instanceof ChestMenu menu ? BoxSlots.of(p, pos, menu) : null;
                if (box == null || box.own().stream().anyMatch(Slot::hasItem)) return fail("the chest is not empty");
            } finally { p.closeContainer(); }
            mark = (StorageMark) p.level().getBlockEntity(pos);
            revision = mark.olympus$revision();
            cut = new SchematicBreak(claims, pos);
            return Outcome.RUNNING;
        }
        // Somebody put something in while we were swinging. Theirs or ours, the chest stays.
        if (mark != null && mark.olympus$present() && mark.olympus$revision() != revision) return fail("the chest is in use again");
        if (mark != null && p.level().players().stream().anyMatch(other -> other != p && other.containerMenu instanceof ChestMenu menu
                && BoxSlots.of(p, pos, menu) != null)) return Outcome.RUNNING;
        var result = cut.tick(p);
        if (mark != null && !mark.olympus$present()) {
            mark = null;
            ledger.forget(StorageLedger.Location.of(p, pos));
        }
        if (result == Outcome.FAILED) return fail(cut.detail());
        if (result == Outcome.SUCCESS) Olympus.LOG.info("event=chest_packed agent={} at={}", p.getScoreboardName(), pos.toShortString());
        return result;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        claims.release(this);
    }
}
