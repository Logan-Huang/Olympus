package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Work;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Map;

/**
 * One whole load for a building site: a stack from the field, a row of furnaces filled, or a batch at the bench. The
 * worker has no cell of the wall meanwhile, so nothing there waits for it. Every step is one of the crew's own skills
 * and is chosen anew from what is really in the pack.
 */
final class SiteErrand implements Skill {
    /** Steps that brought nothing before the errand is given up, and steps in one errand at all. */
    private static final int MISSES = 3, STEPS = 16;
    /** After so many attempts {@link Stonecutting} leaves the work to the bench. */
    private static final int BENCH = 6;

    /** What the site still needs at the moment of the question. */
    interface Needs {
        boolean needs(String item);
        /** Pieces that somebody still has to put into a furnace, and how many furnaces the whole order is worth. */
        int smelting(String product);
        int kilns();
        /** The step itself, another one with a better chance, or null when the crew has just tried that in vain. {@code count}
         * is the load it is for, or 0 for what the work needs on the side. */
        Skill approve(EntityPlayerMPFake p, Skill step, int count);
        /** What a step has found or not found is news for the whole crew, and so is a table it sets up or leaves behind. */
        void begun(EntityPlayerMPFake p, Skill step);
        void report(EntityPlayerMPFake p, Skill step, Outcome outcome);
    }

    private final Tasks tasks;
    private final Agent agent;
    private final Load load;
    private final List<SchematicMaterials.Recipe> recipes;
    private final BlockPos site, to;
    private final Needs needs;
    private Skill child;
    private int steps, misses, start = -1, begun = -1, before, gained, benches;
    private boolean worked;
    /** Called back, and back from a long way with most of it. */
    private boolean called, home;
    private String detail;

    SiteErrand(Tasks tasks, Agent agent, Load load, List<SchematicMaterials.Recipe> recipes, BlockPos site, BlockPos to,
               Needs needs) {
        this.tasks = tasks;
        this.agent = agent;
        this.load = load;
        this.recipes = recipes;
        this.site = site;
        this.to = to;
        this.needs = needs;
        detail = "setting out for " + label();
    }

    Load load() { return load; }
    /** Away from the site, where nobody can ask it for anything. */
    boolean out() { return load.work() == Work.GATHER || child instanceof MaterialTrip || child instanceof SlateTrip; }
    /** Whether any step came to its end. Without one there is no place for this work right now. */
    boolean worked() { return worked; }
    /** Ticks at which something last came into the pack. */
    int gained() { return gained; }
    /** Pieces that are still to come. Those in the pack are counted there. */
    int open(EntityPlayerMPFake p) {
        return called ? 0 : start < 0 ? load.count() : Math.max(0, load.count() - brought(p));
    }
    void reserveWayside(Map<String, Integer> held, Map<String, Integer> pack) {
        if (child instanceof MaterialTrip trip) trip.reserveWayside(held, pack);
    }
    int brought(EntityPlayerMPFake p) { return start < 0 ? 0 : Math.max(0, stock(p) - start); }
    /** On the way home, whatever is still missing. */
    boolean called() { return called; }
    /** A moss trip revisits its departure on purpose. Measure pacing anew at the turn
     * because a recalled worker may still be collecting drops. */
    Skill pacingLeg() {
        return load.work() == Work.GATHER && load.item().equals("moss_block")
                && child instanceof MaterialTrip trip && trip.homebound() && trip.item().equals(load.item()) ? trip : this;
    }
    int ticks(int now) { return begun < 0 ? 0 : now - begun; }
    /** The site needs it no more, or needs right now what is in the pack. Comes back at the next safe step with that. */
    void recall() {
        called = true;
        if (child instanceof MaterialTrip trip) trip.recall();
    }

    private String label() { return ItemNames.label(load.item(), Math.max(1, load.count())); }
    private int stock(EntityPlayerMPFake p) { return SchematicSupply.held(p).getOrDefault(load.item(), 0); }

    /** The next step, or null when the load is complete or nothing more can be done about it. */
    private Skill next(EntityPlayerMPFake p) {
        int have = stock(p), missing = load.count() - (have - start);
        if (called || steps++ >= STEPS || misses >= MISSES) return null;
        if (load.work() == Work.GATHER && missing > 0 && !home && benches < 2) {
            var tool = LoadTools.renew(tasks, p, load.item(), missing);
            if (tool != null) {
                benches++;
                return tool;
            }
        }
        return switch (load.work()) {
            case GATHER -> missing <= 0 || home && 2 * missing <= load.count() ? null
                    : needs.approve(p, SchematicSupply.next(tasks, agent, p, load.item(), have + missing, 2 * misses, recipes, site, to), missing);
            case CRAFT -> {
                if (missing <= 0 || !SchematicRecipes.payable(load.item(), SchematicSupply.held(p), recipes)) yield null;
                if (load.quote() != null) {
                    var craft = SchematicSupply.onSite(tasks, p, load.item(), missing, load.quote());
                    yield craft == null ? null : needs.approve(p, craft, 0);
                }
                var step = needs.approve(p, SchematicSupply.next(tasks, agent, p, load.item(), missing, steps - 1, recipes, site, to), 0);
                if (step != null || SchematicRecipes.crafts(load.item()).isEmpty()
                        || Stonecutting.lacks(p, load.item(), missing, SchematicSupply.held(p)) != null) yield step;
                // Nobody looks for a stonecutter that saves only a few blocks. The bench is here.
                step = SchematicSupply.next(tasks, agent, p, load.item(), missing, BENCH, recipes, site, to);
                yield step == null || EmptyTrips.goal(step, p.blockPosition()) != null ? null : needs.approve(p, step, 0);
            }
            case SMELT -> needs.approve(p, smelt(p), 0);
        };
    }

    /** One furnace after the other as long as there is something to put in and a furnace to take it. */
    private Skill smelt(EntityPlayerMPFake p) {
        var product = SmeltPlan.product(load.item());
        if (product == null) return null;
        // Asked anew for every furnace, since others fill some, too.
        var step = SiteKiln.step(tasks, agent, p, site, load.item(), load.count() == 0 ? 0 : needs.smelting(load.item()), 0, 0,
                steps - 1, id -> 0, needs::needs, needs.kilns());
        if (step == null || step == SiteKiln.Step.LATER) return null;
        if (step.skill() != null) return step.skill();
        // The errand ends with the last pieces in the pack. A furnace it makes out of some of them.
        return step.gather().equals("furnace") ? SchematicSupply.next(tasks, agent, p, "furnace", step.count(), steps - 1, recipes, site, to) : null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) {
            start = stock(p);
            begun = gained = p.level().getServer().getTickCount();
        }
        if (child == null) {
            if (!p.onGround() && !p.isInLiquid()) return Outcome.RUNNING;
            child = next(p);
            if (child == null) {
                int got = brought(p);
                detail = label() + ", " + got + " brought";
                // Nothing brought and nothing done about it either is no success at the bench or the furnace.
                return got == 0 && !called && (load.work() == Work.GATHER || !worked) ? Outcome.FAILED : Outcome.SUCCESS;
            }
            needs.begun(p, child);
            before = contents(p);
        }
        var result = child.tick(p);
        if (p.tickCount % 20 == 0 && contents(p) != before) note(p);
        if (result == Outcome.RUNNING) return result;
        detail = child.detail();
        child.stop(p);
        needs.report(p, child, result);
        boolean far = child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof Procure dig && dig.spent();
        boolean dug = child instanceof Procure;
        child = null;
        worked |= result == Outcome.SUCCESS;
        home = far && !dug && result == Outcome.SUCCESS;
        boolean more = contents(p) != before;
        if (more) note(p);
        // Nobody walks a thousand blocks for nothing twice, whatever else came along on the way.
        if (result == Outcome.FAILED && (far || !more)) misses = far ? MISSES : misses + 1;
        else if (far && dug) misses = MISSES;
        return Outcome.RUNNING;
    }

    private void note(EntityPlayerMPFake p) {
        before = contents(p);
        misses = 0;
        gained = p.level().getServer().getTickCount();
    }

    /** Changes when anything goes into the pack or out of it. */
    private static int contents(EntityPlayerMPFake p) {
        int sum = 0;
        for (var e : SchematicSupply.held(p).entrySet()) sum = sum * 31 + e.getValue() * (e.getKey().hashCode() | 1);
        return sum;
    }

    @Override public String detail() { return child == null ? detail : child.detail(); }
    @Override public String skillName() { return child == null ? "errand" : child.skillName(); }
    @Override public boolean canResumeAway() { return true; }
    @Override public boolean crossed(EntityPlayerMPFake p) { return child != null && child.crossed(p); }
    /** A trip goes on from wherever the retreat ends. Any other step starts again from what is in the pack. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child == null || child instanceof MaterialTrip || child instanceof SlateTrip) return child == null || child.yieldForRetreat(p);
        if (!child.yieldForRetreat(p)) return false;
        stop(p);
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }
}
