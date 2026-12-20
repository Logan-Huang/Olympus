package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;

/** Fulfil one order from ordinary ore, fuel and bench recipes. An existing pick never counts. */
final class IronPickOrder extends JobSteps {
    private final Tasks tasks;
    private final Agent agent;
    private final MineTrail trail = new MineTrail();
    private int initial = -1, steps, phase;

    IronPickOrder(Tasks tasks, Agent agent) {
        this.tasks = tasks;
        this.agent = agent;
    }

    @Override public int step() { return phase; }
    @Override String name() { return "making an iron pickaxe"; }

    @Override Skill next(EntityPlayerMPFake player) {
        var pack = player.getInventory();
        int count = pack.countItem(Items.IRON_PICKAXE);
        if (initial < 0) initial = count;
        if (count > initial) return null;
        if (++steps > 88 || !player.onGround() || player.isInLiquid()
                || player.level() != player.level().getServer().overworld()) return fail("need safe ground and supplies");
        if (pack.countItem(Items.IRON_INGOT) >= 3) {
            phase = 1;
            var returnTrip = trail.retrace(tasks, player, false, true);
            if (returnTrip != null) return returnTrip.action();
            if (pack.countItem(Items.STICK) >= 2) phase = 2;
        }
        var decision = Civilization.plan(agent, player, tasks, 0, 0, trail, true);
        return decision.action() == null ? fail("need additional iron or handles") : decision.action();
    }
}
