package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

/** Prove the output circuit switches in both directions before attaching the furnace.
 * The first hopper doubles as the load. Only the builder's own new, empty barrel qualifies. */
final class SignalCheck implements Skill {
    private final BlockPos barrel;
    private final BlockPos lamp;
    private final BlockEntity installed;
    private int age;
    private int changed;
    private int slot = -1;
    private boolean lit;
    private boolean retrieved;
    private List<CraftPlan.Stack> before;
    private List<CraftPlan.Stack> loaded;
    private String issue;

    SignalCheck(BlockPos barrel, BlockPos lamp, BlockEntity installed) {
        this.barrel = barrel;
        this.lamp = lamp;
        this.installed = installed;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++age > 75 || !Engineering.safe(p) || !p.onGround() || !Protection.permits(p, barrel)
                || !Sight.sees(p, barrel) || !p.isWithinBlockInteractionRange(barrel, 0)
                || installed == null || installed.isRemoved() || p.level().getBlockEntity(barrel) != installed)
            return fail("test interrupted or barrel changed");
        if (slot < 0 && age < 7) return Outcome.RUNNING;
        boolean visible = Protection.permits(p, lamp) && Sight.sees(p, lamp)
                && p.level().getBlockState(lamp).is(Blocks.REDSTONE_LAMP);
        boolean on = visible && p.level().getBlockState(lamp).getValue(BlockStateProperties.LIT);
        if (slot < 0) {
            if (!visible || on) return fail("need a visible, unpowered output lamp");
            before = MenuActions.inventory(p);
            for (int i = 0; i < before.size(); i++) {
                if (before.get(i).id().equals("hopper")) { slot = i; break; }
            }
            if (slot < 0 || !move(p, true)) return fail("need an empty output barrel and a hopper");
            loaded = MenuActions.inventory(p);
            changed = age;
            return Outcome.RUNNING;
        }
        if (!retrieved) {
            if (visible && !on && age - changed < 20) return Outcome.RUNNING;
            lit = on;
            if (!loaded.equals(MenuActions.inventory(p)) || !move(p, false) || !before.equals(MenuActions.inventory(p)))
                return fail("check the test hopper at " + barrel.toShortString());
            retrieved = true;
            changed = age;
            if (!lit) return fail("no visible output pulse");
            return Outcome.RUNNING;
        }
        if (age - changed < 10 || on && age - changed < 24) return Outcome.RUNNING;
        if (!visible || on) return fail("output lamp did not reset");
        Olympus.LOG.info("event=signal_checked agent={} barrel={} pulse=true reset=true returned=true",
                p.getGameProfile().name(), barrel.toShortString());
        return Outcome.SUCCESS;
    }

    private boolean move(EntityPlayerMPFake p, boolean deposit) {
        if (!UseBlock.open(p, barrel, Blocks.BARREL)) return false;
        try {
            if (!(p.containerMenu instanceof ChestMenu menu) || menu.getRowCount() != 3
                    || menu.getContainer() != installed) return false;
            for (int i = 1; i < 27; i++) if (menu.getSlot(i).hasItem()) return false;
            var source = menu.findSlot(p.getInventory(), slot);
            if (source.isEmpty()) return false;
            Slot pack = menu.getSlot(source.getAsInt()), cell = menu.getSlot(0);
            if (deposit) return !cell.hasItem() && MenuActions.moveOne(p, pack, cell);
            var stack = MenuActions.read(cell.getItem());
            return stack.id().equals("hopper") && stack.count() == 1 && MenuActions.moveOne(p, cell, pack);
        } finally {
            if (p.containerMenu != p.inventoryMenu) p.closeContainer();
        }
    }

    private Outcome fail(String reason) {
        issue = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() {
        if (issue != null) return issue;
        return retrieved ? "checking lamp reset" : slot < 0 ? "checking idle signal" : "testing output pulse";
    }

    @Override public void stop(EntityPlayerMPFake player) {
        // A stop never causes another click. Leave the ordinary item in the visible barrel.
        if (loaded != null && !retrieved) Olympus.LOG.info("event=check_barrel pos={}", barrel.toShortString());
    }
}
