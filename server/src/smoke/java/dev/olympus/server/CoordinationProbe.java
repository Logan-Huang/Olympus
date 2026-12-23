package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.function.Consumer;

/** Twenty-five empty residents, flat desert and no visible trees, using ordinary join behavior. */
public final class CoordinationProbe {
    private final List<Agent> team = Roster.SLOTS.stream().map(slot -> new Agent(slot, slot)).toList();
    private AgentManager manager;
    private Tasks tasks;
    private int ticks, peak, support, together, observed;
    private Agent ordered;
    private Skill order;
    private final Agent donor = team.get(21), receiver = team.get(22);
    private boolean sent, received;

    public void spawn(Consumer<String> command) {
        check(team.size() == 25, "expected the full roster");
        for (var agent : team) command.accept("spawn " + agent.alias());
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (manager == null) {
            if (list.getPlayerCount() < team.size()) return false;
            for (var agent : team) {
                var p = list.getPlayer(agent.id());
                check(p != null && p.getInventory().isEmpty(), "missing or equipped resident " + agent);
            }
            try {
                var field = Olympus.class.getDeclaredField("manager");
                field.setAccessible(true);
                manager = (AgentManager)field.get(null);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
            tasks = StockProbe.tasks();
        }
        ticks++;
        check(list.getPlayerCount() == 25, "worker disconnected");
        int timber = manager.independentTimber(), others = manager.supportWorkers();
        peak = Math.max(peak, timber);
        support = Math.max(support, others);
        int active = 0;
        for (var agent : team) {
            Skill skill = tasks.job(agent);
            if (skill != null && skill != order && (skill instanceof Gather || skill.skillName().equals("forage")))
                active++;
        }
        observed = Math.max(observed, active);
        if (timber > 0 && others > 0) together++;
        if (ticks % 80 == 0) Olympus.LOG.info("COORDINATION tick={} timber={} observed={} support={} together={}",
                ticks, timber, active, others, together);
        int limit = AstraHouse.waitingForGrant() ? 4 : 2;
        check(timber <= limit && active <= limit, "duplicated timber work limit=" + limit
                + " reported=" + timber + " observed=" + active);
        if (ticks <= 400) return false;
        if (ordered == null) {
            check(peak > 0 && observed > 0 && support > 0 && together >= 40, "no sustained split of work");
            ordered = team.stream().filter(a -> !tasks.busy(a)).findFirst().orElse(team.getLast());
            command.accept("mode " + ordered.alias() + " manual");
            command.accept("gather " + ordered.alias() + " 1");
            order = tasks.job(ordered);
            check(order instanceof Gather, "manual order denied");
            return false;
        }
        if (ticks <= 420) check(tasks.job(ordered) == order, "overwrote explicit order");
        if (ticks < 420) return false;
        // Keep the first 400 ticks empty. Isolate a pair from other pickups for the handoff itself.
        var from = (EntityPlayerMPFake)list.getPlayer(donor.id());
        var to = (EntityPlayerMPFake)list.getPlayer(receiver.id());
        if (ticks == 420) {
            command.accept("mode " + donor.alias() + " manual");
            command.accept("mode " + receiver.alias() + " manual");
            from.snapTo(39.5, -60, 40.5, 0, 0);
            to.snapTo(44.5, -60, 40.5, 0, 0);
            return false;
        }
        if (ticks == 430) {
            from.getInventory().add(new ItemStack(Items.OAK_LOG, 5));
            check(SupplyWork.starter(from, to) == null, "donor reserve not protected");
            from.getInventory().add(new ItemStack(Items.OAK_LOG));
            var pair = SupplyWork.starter(from, to);
            check(pair != null, "no starter kit offered");
            tasks.start(receiver, to, java.util.UUID.randomUUID(), pair.take(), r -> received = r.status().equals("succeeded"));
            tasks.start(donor, from, java.util.UUID.randomUUID(), pair.give(), r -> sent = r.status().equals("succeeded"));
        }
        check(ticks < 720, "delivery timed out " + tasks.state(donor) + " / " + tasks.state(receiver));
        if (!sent || !received) return false;
        check(from.getInventory().countItem(Items.OAK_LOG) == 4 && to.getInventory().countItem(Items.OAK_LOG) == 2,
                "incorrect starter kit transfer");
        command.accept("stop");
        check(manager.independentTimber() == 0 && manager.supportWorkers() == 0, "stale assignments after stop");
        for (var a : team) check(!tasks.busy(a), "job still running after stop " + a);
        Olympus.LOG.info("COORDINATION_PASS ticks={} roster=25 peak={} observed={} support={} together={} order=true delivered=2 stopped=true",
                ticks, peak, observed, support, together);
        return true;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Coordination " + detail);
    }
}
