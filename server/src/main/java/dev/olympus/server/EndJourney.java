package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

/**
 * Reach the End from whatever this worker carries. Enter a portal room in view when there is one, else fetch what is
 * missing one job at a time in the order {@link EndgamePlan} gives. The pack is the progress: after a failure or a
 * restart the same order continues from the rods, pearls and eyes already carried.
 */
final class EndJourney extends JobSteps {
    private static final int TRIES = 3;
    private final Tasks tasks;
    private final Agent agent;
    private EndgamePlan.Step step;
    private boolean direct = true;
    private int misses, stage;
    private String activity = "checking for an End portal";

    EndJourney(Tasks tasks, Agent agent) {
        this.tasks = tasks;
        this.agent = agent;
    }

    static EndgamePlan.Pack pack(EntityPlayerMPFake p, Tasks tasks) {
        var overworld = p.level().dimension() == Level.OVERWORLD;
        var room = StrongholdView.recall(p).frames;
        // Eyes already set, by this worker or anyone else, need not be fetched again.
        int need = room.size() < EndgamePlan.EYES ? EndgamePlan.EYES : (int) room.values().stream().filter(eye -> !eye).count();
        return new EndgamePlan.Pack(Progression.count(p, Items.ENDER_EYE), Progression.count(p, Items.ENDER_PEARL),
                Progression.count(p, Items.BLAZE_ROD), Progression.count(p, Items.BLAZE_POWDER),
                overworld && Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, 400, spot -> true) != null,
                !room.isEmpty(), need);
    }

    /** The existing job for one step of the late game. */
    static Skill make(EndgamePlan.Step step, Tasks tasks, Agent agent, EntityPlayerMPFake p) {
        var pack = pack(p, tasks);
        return switch (step) {
            case PORTAL -> new NetherJourney(tasks, agent, false);
            case RODS -> new BlazeRods(tasks, EndgamePlan.rods(pack), agent);
            case PEARLS -> new EnderHunt(tasks.claims(), EndgamePlan.pearls(pack));
            case EYES -> new EnderEyes(tasks, Math.max(1, EndgamePlan.craft(pack)));
            case STRONGHOLD -> new StrongholdSearch(tasks.claims());
            case ENTER -> new PortalLight(tasks.claims(), StrongholdView.recall(p), true);
        };
    }

    @Override String name() { return activity; }
    @Override public String skillName() { return "enter_end"; }
    @Override public int step() { return stage; }
    @Override public boolean canResumeAway() { return step != EndgamePlan.Step.EYES; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (p.level().dimension() == Level.END) return null;
        if (direct) return new PortalLight(tasks.claims(), StrongholdView.recall(p), true);
        if (p.level().dimension() == Level.NETHER) return new NetherReturn(tasks);
        if (p.level().dimension() != Level.OVERWORLD) return fail("start from the Overworld");
        step = EndgamePlan.next(pack(p, tasks));
        stage = step == EndgamePlan.Step.ENTER ? 3 : step == EndgamePlan.Step.STRONGHOLD ? 2 : step == EndgamePlan.Step.EYES ? 1 : 0;
        activity = EndgamePlan.title(step);
        activity = Character.toLowerCase(activity.charAt(0)) + activity.substring(1) + ":";
        return make(step, tasks, agent, p);
    }

    @Override void completed(EntityPlayerMPFake p, Skill done) { misses = 0; }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (direct) {
            direct = false;
            // Frames in view but too few eyes: the plan below fetches the rest. Anything else also starts there.
            return p.level().dimension() != Level.END;
        }
        // Out of night or fortress: a trip that came home with a few rods or pearls still moved the plan along.
        // So does another look at the frames, from wherever the last try ended.
        return (step == EndgamePlan.Step.RODS || step == EndgamePlan.Step.PEARLS || step == EndgamePlan.Step.ENTER) && ++misses < TRIES;
    }
}
