package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

final class VillageSupplies extends JobSteps {
    private final Tasks tasks;
    private final BlockPos pos;
    private final StructureLoot chest;
    private boolean approached;
    private int step, bales;

    VillageSupplies(Tasks tasks, BlockPos pos, StructureLoot chest) {
        this.tasks = tasks;
        this.pos = pos.immutable();
        this.chest = chest;
    }

    @Override String name() { return chest != null ? "collecting " + chest.label + " chest loot" : "making food from village hay"; }
    @Override public String skillName() { return "village"; }

    @Override Skill next(EntityPlayerMPFake p) {
        var pack = p.getInventory();
        if (step == 0) {
            if (!Farm.ready(p) || !VillageFinds.allowed(p, tasks.claims(), pos)
                    || !tasks.claims().acquire(p, pos, this)) return fail("supplies unavailable");
            if (UseBlock.aim(p, pos, false) == null) {
                if (approached || chest == StructureLoot.DESERT_PYRAMID) return fail("cannot reach supplies");
                approached = true;
                var walk = new Walk(pos, 2);
                if (pos.distSqr(p.blockPosition()) > VillageFinds.LOCAL * VillageFinds.LOCAL) {
                    walk.surfaceTrip(p.blockPosition());
                    walk.conserveFood();
                }
                return walk;
            }
            var state = p.level().getBlockState(pos);
            if (chest != null) return open(p, state);
            if (!state.is(Blocks.HAY_BLOCK) || !MenuActions.hasRoom(p, Items.HAY_BLOCK.getDefaultInstance()))
                return fail("bale changed or pack full");
            bales = pack.countItem(Items.HAY_BLOCK);
            step++;
            return BlockCut.bale(pos);
        }
        if (step == 1) {
            step++;
            return new VillagePickup(tasks.claims(), Vec3.atCenterOf(pos), Items.HAY_BLOCK, bales);
        }
        if (step == 2) {
            step++;
            return tasks.craft("unpack_hay", 1);
        }
        if (step == 3 && pack.countItem(Items.WHEAT) >= 9 && (pack.countItem(Items.CRAFTING_TABLE) > 0
                || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null)) {
            step++;
            return Workshop.craft(tasks, p, p.getDirection(), "bread", 3);
        }
        return null;
    }

    static boolean roomForLoot(EntityPlayerMPFake p) {
        int slots = 0;
        for (var item : p.getInventory().getNonEquipmentItems())
            if (item.isEmpty() && ++slots == 2) return true;
        return false;
    }

    private Skill open(EntityPlayerMPFake p, BlockState state) {
        boolean reserve = tasks.onSupplyStop(p);
        if (StructureChest.observed(p, pos, state) != chest || p.getInventory().getFreeSlot() < 0
                || reserve && !roomForLoot(p))
            return fail("no matching unopened loot or pack full");
        var box = p.level().getBlockEntity(pos);
        if (!UseBlock.open(p, pos, Blocks.CHEST) || !(p.containerMenu instanceof ChestMenu menu)
                || menu.getContainer() != box || menu.getRowCount() != 3) {
            if (p.containerMenu != p.inventoryMenu) p.closeContainer();
            return fail("could not open " + chest.label + " chest");
        }
        var offers = new ArrayList<EndLoot.Offer>();
        for (int i = 0; i < 27; i++) {
            var stack = menu.getSlot(i).getItem();
            if (!stack.isEmpty()) offers.add(new EndLoot.Offer(i, MenuActions.read(stack).id(),
                    stack.getCount(), stack.isEnchanted()));
        }
        var queue = EndLoot.order(offers).iterator();
        step = 4;
        return new Skill() {
            int taken;
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                if (actor.containerMenu != menu || !MenuActions.canUseMenu(actor)
                        || !VillageFinds.allowed(actor, tasks.claims(), pos) || !Sight.sees(actor, pos)
                        || !actor.isWithinBlockInteractionRange(pos, 0) || actor.level().getBlockEntity(pos) != box
                        || !tasks.claims().acquire(actor, pos, VillageSupplies.this)) return Outcome.FAILED;
                for (int i = 0; i < 6 && queue.hasNext(); i++) {
                    if (reserve && !roomForLoot(actor)) break;
                    var offer = queue.next();
                    var expected = new CraftPlan.Stack(offer.item(), offer.count());
                    if (MenuActions.take(actor, menu.getSlot(offer.slot()), expected)) taken++;
                }
                if (queue.hasNext() && (!reserve || roomForLoot(actor))) return Outcome.RUNNING;
                Olympus.LOG.info("event={} agent={} stacks={} source={}",
                        chest == StructureLoot.VILLAGE ? "village_loot" : "structure_loot",
                        actor.getScoreboardName(), taken, chest);
                return taken > 0 ? Outcome.SUCCESS : Outcome.FAILED;
            }
            @Override public String detail() { return "collecting " + chest.label + " loot"; }
            @Override public void stop(EntityPlayerMPFake actor) {
                if (actor.containerMenu == menu) actor.closeContainer();
            }
        };
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        tasks.claims().release(this);
    }
}
