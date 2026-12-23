package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.List;

/** Throw surplus rubble back down the tunnel, a stack at a time, as any miner with a full pack does. Never anything else. */
final class ShedRubble implements Skill {
    private static final List<Item> STONE = List.of(Items.COBBLED_DEEPSLATE, Items.COBBLESTONE);
    private static final List<Item> RUBBLE = List.of(Items.TUFF, Items.DIORITE, Items.GRANITE, Items.ANDESITE, Items.CALCITE,
            Items.SAND, Items.RED_SAND, Items.SANDSTONE, Items.DIRT, Items.GRAVEL);
    /** A stack of stone stays for bridges and scaffolds, a stack of gravel for its flint. */
    private static final int KEEP = 64;

    private final Direction away;
    private boolean everything;
    private int ticks, limit = 200;

    ShedRubble(Direction away) { this.away = away; }

    /** All of it but the stack of stone, for a load that cannot be carried home. */
    ShedRubble everything() {
        everything = true;
        limit = 300;
        return this;
    }

    static boolean loaded(EntityPlayerMPFake p) { return surplus(p) >= 0; }

    /** Few enough free slots that the next few blocks would not fit. */
    static boolean needed(EntityPlayerMPFake p) {
        return p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(3).count() < 3 && surplus(p) >= 0;
    }

    private static int surplus(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        for (var item : RUBBLE) if (inv.countItem(item) > (item == Items.GRAVEL ? KEEP : 0)) return slot(inv, item);
        if (Prospect.stone(p) > KEEP) for (var item : STONE) if (inv.countItem(item) > 0) return slot(inv, item);
        return -1;
    }

    private static int slot(Inventory inv, Item item) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (inv.getItem(i).is(item)) return i;
        return -1;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > limit || p.containerMenu != p.inventoryMenu || p.isUsingItem()) return Outcome.FAILED;
        Survival.inputs(p).stopMovement();
        // Over the shoulder, where the tunnel is already dug and nobody will walk for a while.
        p.setYRot(away.toYRot());
        p.setYHeadRot(p.getYRot());
        p.setXRot(-10);
        if (ticks < 3 || ticks % 3 != 0) return Outcome.RUNNING;
        int slot = surplus(p);
        // Leave a good few slots free, so this is not done again every few steps.
        if (slot < 0 || !everything && p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count() >= 10) return Outcome.SUCCESS;
        if (!Craft.select(p, slot)) return Outcome.FAILED;
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN, 0));
        return Outcome.RUNNING;
    }

    @Override public String detail() { return "throwing out rubble"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
    @Override public boolean canResumeAway() { return true; }
    @Override public void stop(EntityPlayerMPFake p) {}
}
