package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/** One reserved workbench. Craft checks every payment and actual vanilla result. */
final class MachineAssembly extends JobSteps {
    private final List<MachineParts.Batch> batches;
    private final BlockPos table;
    private CraftingMenu menu;
    private int next;

    MachineAssembly(BlockPos table, List<MachineParts.Batch> batches) {
        this.table = table;
        this.batches = batches;
    }

    @Override String name() { return "Making components " + next + "/" + batches.size(); }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!p.onGround() || p.isOnFire() || p.isInLiquid() || p.getHealth() <= 6 || !Protection.permits(p, table)
                || !Sight.sees(p, table) || !p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE))
            return fail("lost safe workbench access");
        if (menu == null) {
            if (!UseBlock.open(p, table, Blocks.CRAFTING_TABLE) || !(p.containerMenu instanceof CraftingMenu opened))
                return fail("cannot open table");
            menu = opened;
        }
        if (p.containerMenu != menu) return fail("workbench changed");
        return next == batches.size() ? null : new Craft(batches.get(next++));
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        if (menu != null && p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
    }
}
