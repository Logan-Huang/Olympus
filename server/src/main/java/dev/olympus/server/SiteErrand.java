package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Work;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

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
        SiteKiln.Row kilns();
        /** The step itself, another one with a better chance, or null when the crew has just tried that in vain. {@code count}
         * is the load it is for, or 0 for what the work needs on the side. */
        Skill approve(EntityPlayerMPFake p, Skill step, int count);
        /** What a step has found or not found is news for the whole crew, and so is a table it sets up or leaves behind. */
        void begun(EntityPlayerMPFake p, Skill step);
        void report(EntityPlayerMPFake p, Skill step, Outcome outcome);
        /** Nobody of the crew gets a stone out yet, and this pack pays for the pickaxe. */
        default boolean pick(EntityPlayerMPFake p) { return false; }
        /** This pack pays for an axe, and so many logs pay for the time. The pickaxe comes first. */
        default boolean axe(EntityPlayerMPFake p, int logs) { return false; }
    }

    /** Steps for a pickaxe on the way: boards, sticks, a bench and the head, with one try more for each of the last two. */
    private static final int TOOL = 6;
    /** Ticks before another try after one that came to nothing. */
    private static final int LATER = 400;
    /** The trip that waits meanwhile, the steps so far, and the tick before which nobody tries again. */
    private MaterialTrip waiting;
    private int tooling, nextTool;
    /** What is made on the way is an axe and not a pickaxe. */
    private boolean axe;

    private final Tasks tasks;
    private final Agent agent;
    private final Load load;
    private final List<SchematicMaterials.Recipe> recipes;
    private final BlockPos site, to;
    private final Needs needs;
    private Skill child;
    private int steps, misses, start = -1, begun = -1, before, gained, benches;
    private boolean worked, made;
    /** The axe came to nothing. The logs come down without one. */
    private boolean clumsy;
    /** Called back, and back from a long way with most of it. */
    private boolean called, home;
    private String detail;
    /** Why there was no next step, and how the last one ended. For the log only. */
    private String ended = "stopped", last = "";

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
    boolean doing(Skill step) { return child == step; }
    /** At the bench for a pickaxe, by order or on the way with the first logs. */
    boolean makesPick() { return waiting != null && !axe || load.item().equals(ToolWood.PICK); }
    /** It has made one, by order or on the way. */
    boolean madePick() { return made; }
    /** Whether any step came to its end. Without one there is no place for this work right now. */
    boolean worked() { return worked; }
    /** Ticks at which something last came into the pack. */
    int gained() { return gained; }
    /** Pieces that are still to come. Those in the pack are counted there. */
    int open(EntityPlayerMPFake p) {
        return due(called ? 0 : start < 0 ? load.count() : Math.max(0, load.count() - brought(p)),
                child instanceof KilnVisit visit ? visit.pieces(load.item()) : 0);
    }
    /** Whoever is on the way to a furnace brings what is in it, also when sent only to empty it. The furnace leaves those to
     * the visitor, see {@link KilnLoads#smelting}, and a mate burnt the same eight panes once more. */
    static int due(int asked, int inFurnace) { return Math.max(asked, inFurnace); }
    int brought(EntityPlayerMPFake p) { return start < 0 ? 0 : Math.max(0, stock(p) - start); }
    /** Whether the crew still counts on it, see {@link Heads#counts}. The way to the rock is never longer than to the last pit. */
    boolean counts(EntityPlayerMPFake p, int now) {
        return child instanceof MaterialTrip trip ? trip.counts(p) : Heads.counts(brought(p), ticks(now), -1, child instanceof StoneTrip ? 2 * StonePit.FAR : -1);
    }
    /** It has some, or knows where there is some. */
    boolean finds(EntityPlayerMPFake p) { return brought(p) > 0 || child instanceof MaterialTrip trip && trip.finds(p); }
    /** On the way home, whatever is still missing. */
    boolean called() { return called; }
    /** The same, or a trip that has what it went for. */
    boolean homebound() { return called || child instanceof MaterialTrip trip && trip.homebound(); }
    int ticks(int now) { return begun < 0 ? 0 : now - begun; }
    String ended() { return last.isEmpty() ? ended : ended + ", after " + last; }
    /** The site needs it no more, or needs right now what is in the pack. Comes back at the next safe step with that. */
    void recall() {
        called = true;
        if (child instanceof MaterialTrip trip) trip.recall();
        else if (child instanceof StoneTrip stone) stone.recall();
        if (waiting != null) waiting.recall();
    }

    /**
     * The next step to a pickaxe or an axe out of this pack, right where the worker stands. Null when it has one or when the pack does not
     * pay for it. The bench goes back into the pack with the last step: nobody comes by here to clear it away.
     */
    private Skill tool(EntityPlayerMPFake p) {
        if (++tooling > TOOL || FieldTools.level(p, axe ? "axe" : "pickaxe") >= 1) return null;
        var held = SchematicSupply.held(p);
        boolean bench = Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        var step = axe ? ToolWood.axe(held, bench) : ToolWood.step(held, bench);
        return step == null || CraftPlan.prepare(step.recipe(), step.times(), 3, MenuActions.inventory(p)).isEmpty() ? null
                : Workshop.craft(tasks, p, p.getDirection(), step.recipe(), step.times());
    }

    /**
     * Three logs are a pickaxe, wherever they were felled. The trip waits between two trees, and whoever has made the
     * pickaxe goes home with the rest, since the others wait for the stone. With an axe the same trip goes on: the rest of a long
     * one takes half the time.
     */
    private boolean toolFirst(EntityPlayerMPFake p, int now) {
        if (waiting != null || now < nextTool) return false;
        // On a walk there is time to ask now and then. Between two trees there is one tick, and asking every twentieth missed nearly all.
        boolean down = child instanceof Gather near ? near.canReceiveWood() : child instanceof MaterialTrip far && far.treeDown();
        if (!down && (now + p.getId()) % 20 != 0) return false;
        if (child instanceof Gather trees && felling() && trees.canReceiveWood() && p.onGround() && needs.axe(p, open(p))) {
            // The next step is the axe, and the one after it the next tree.
            nextTool = now + LATER;
            trees.stop(p);
            child = null;
            return true;
        }
        if (!(child instanceof MaterialTrip trip) || !trip.between(p)) return false;
        boolean pick = needs.pick(p);
        if (!pick && (!felling() || trip.homebound() || !needs.axe(p, open(p)))) return false;
        axe = !pick;
        tooling = 0;
        nextTool = now + LATER;
        var step = tool(p);
        if (step == null) return false;
        trip.stop(p);
        waiting = trip;
        child = step;
        needs.begun(p, child);
        return true;
    }

    private boolean felling() { return load.work() == Work.GATHER && "axe".equals(LoadTools.kind(load.item())); }

    private String label() { return ItemNames.label(load.item(), Math.max(1, load.count())); }
    private int stock(EntityPlayerMPFake p) { return SchematicSupply.held(p).getOrDefault(load.item(), 0); }

    /** The next step, or null when the load is complete or nothing more can be done about it. */
    private Skill next(EntityPlayerMPFake p) {
        int have = stock(p), missing = load.count() - (have - start);
        ended = called ? "called" : steps >= STEPS ? "steps" : misses >= MISSES ? "misses" : load.count() > 0 && missing <= 0 ? "done"
                : home && enough(missing) ? "home" : "no step";
        if (called || steps++ >= STEPS || misses >= MISSES) return null;
        if (load.work() == Work.GATHER && missing > 0 && !home && benches < 2) {
            var tool = LoadTools.renew(tasks, p, load.item(), missing);
            if (tool != null) {
                benches++;
                return tool;
            }
        }
        if (felling() && missing > 0 && !home && !clumsy && needs.axe(p, missing)) {
            axe = true;
            var made = allowed(p, tool(p), 0);
            if (made != null) return made;
        }
        axe = false;
        if (load.work() == Work.GATHER && missing > 0 && ToolWood.rock(load.item()) && FieldTools.level(p, "pickaxe") < 1) {
            // Out of the pack, or out of a box of the crew. Nobody looks for a tree under the name of stone.
            var pick = tool(p);
            if (pick == null) pick = SchematicSupply.next(tasks, agent, p, ToolWood.PICK, 1, 2 * misses, recipes, site, to);
            if (pick instanceof Gather || pick instanceof MaterialTrip) pick = null;
            var ok = allowed(p, pick, 0);
            if (ok == null) ended = "no pickaxe and no wood for one";
            return ok;
        }
        return switch (load.work()) {
            case GATHER -> missing <= 0 || home && enough(missing) ? null
                    : allowed(p, SchematicSupply.next(tasks, agent, p, load.item(), have + missing, 2 * misses, recipes, site, to), missing);
            case CRAFT -> {
                // Logs pay for a pickaxe by way of boards, sticks and a bench.
                boolean tool = load.item().equals(ToolWood.PICK) && ToolWood.logs(SchematicSupply.held(p), Workshop.visible(p, Blocks.CRAFTING_TABLE) != null) == 0;
                if (missing <= 0 || !tool && !SchematicRecipes.payable(load.item(), SchematicSupply.held(p), recipes)) {
                    if (missing > 0) ended = "nothing payable";
                    yield null;
                }
                var pick = tool ? allowed(p, tool(p), 0) : null;
                if (pick != null) yield pick;
                var step = allowed(p, SchematicSupply.next(tasks, agent, p, load.item(), missing, steps - 1, recipes, site, to), 0);
                if (step != null || SchematicRecipes.crafts(load.item()).isEmpty()
                        || Stonecutting.lacks(p, load.item(), missing, SchematicSupply.held(p)) != null) yield step;
                // Nobody looks for a stonecutter that saves only a few blocks. The bench is here.
                step = SchematicSupply.next(tasks, agent, p, load.item(), missing, BENCH, recipes, site, to);
                yield step == null || EmptyTrips.goal(step, p.blockPosition()) != null ? null : allowed(p, step, 0);
            }
            case SMELT -> allowed(p, smelt(p), 0);
        };
    }

    /** Back from a long way with half of it. Of wood a few logs do: more of it did not stand there, and the wall can use them. */
    private boolean enough(int missing) { return felling() || 2 * missing <= load.count(); }

    private Skill allowed(EntityPlayerMPFake p, Skill step, int count) {
        var ok = needs.approve(p, step, count);
        if (ok == null && step != null) ended = "not now " + (EmptyTrips.goal(step) == null ? step.skillName() : EmptyTrips.goal(step));
        return ok;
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
        if (toolFirst(p, p.level().getServer().getTickCount())) return Outcome.RUNNING;
        var result = child.tick(p);
        if (p.tickCount % 20 == 0 && contents(p) != before) note(p);
        if (result == Outcome.RUNNING) return result;
        detail = last = child.detail();
        child.stop(p);
        needs.report(p, child, result);
        if (waiting != null) {
            child = result == Outcome.FAILED ? null : tool(p);
            if (child != null) {
                needs.begun(p, child);
                return Outcome.RUNNING;
            }
            boolean done = FieldTools.level(p, axe ? "axe" : "pickaxe") >= 1;
            made |= done && !axe;
            Olympus.LOG.info("event=tool_on_the_way agent={} tool={} made={} at={} steps={} detail=\"{}\"", agent.alias(), axe ? "axe" : "pickaxe", done,
                    p.blockPosition().toShortString(), tooling, detail);
            child = waiting;
            waiting = null;
            note(p);
            if (done && !axe) recall();
            return Outcome.RUNNING;
        }
        boolean far = child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof Procure dig && dig.spent();
        boolean dug = child instanceof Procure;
        clumsy |= axe && result == Outcome.FAILED;
        child = null;
        worked |= result == Outcome.SUCCESS;
        made |= load.item().equals(ToolWood.PICK) && FieldTools.level(p, "pickaxe") >= 1;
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
        if (waiting != null) {
            child.stop(p);
            child = waiting;
            waiting = null;
            return true;
        }
        stop(p);
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = waiting = null;
    }
}
