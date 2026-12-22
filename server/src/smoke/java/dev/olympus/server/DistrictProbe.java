package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;

/** Isolated site-smoke controller and dry trench. Never linked into the shipped mod. */
public final class DistrictProbe {
    private DistrictProbe() {}

    public static boolean bankRejected() {
        var report = StockProbe.tasks().report(new Agent("Apollo","Apollo"));
        return report.startsWith("failed building the bridge") && report.contains("need two visible level banks");
    }

    public static void submit(ServerPlayer actor, BlockPos bank) {
        DistrictChecks.run();
        try {
            var reference = Olympus.class.getDeclaredField("manager");
            reference.setAccessible(true);
            var manager = (AgentManager) reference.get(null);
            var controller = AgentManager.class.getDeclaredField("controller");
            var live = AgentManager.class.getDeclaredField("live");
            var district = AgentManager.class.getDeclaredField("district");
            controller.setAccessible(true);
            live.setAccessible(true);
            district.setAccessible(true);
            var player = (EntityPlayerMPFake)actor;
            var layout = DistrictLayout.survey(TownRequest.parse("build a bridge where I am"),bank,Direction.EAST,
                    List.of(),(x,z) -> x < bank.getX()+4 ? bank.getY()-3 : bank.getY());
            var agent = new Agent("Apollo","Apollo");
            if (!agent.id().equals(actor.getUUID())) throw new AssertionError("Expected Apollo");
            var jobs = (DistrictJobs)district.get(manager);
            // The stop command must use the active task ID, not the stable dashboard ID.
            jobs.direct(agent,player,"bridge",bank.east(),"east",3);
            jobs.stop(a -> player);
            var tasks = StockProbe.tasks();
            if (tasks.busy(agent) || !tasks.report(agent).startsWith("cancelled "))
                throw new AssertionError("District stop missed the active task");
            jobs.submit(new DistrictReview((ControllerLink)controller.get(manager),
                    agent,player,Consultation.CONSOLE,layout,(LiveSnapshot)live.get(manager),List.of(player)));
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }
}
