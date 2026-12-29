package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Work;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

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
    /** So many tries, and {@link SiteKiln#step} puts less than eight pieces into a furnace, too. */
    private static final int FEWER = 3;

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
        /** Whether that pickaxe is due at the rock now. Otherwise the trip goes on for the rest of its load. */
        default boolean rock(EntityPlayerMPFake p) { return true; }
        /** This pack pays for an axe, and so many logs pay for the time. The pickaxe comes first. */
        default boolean axe(EntityPlayerMPFake p, int logs) { return false; }
        /** A scout is on its way out: the trip for something that it has come past, or null. Tells it to turn round when others have seen all of it. */
        default MaterialTrip meets(EntityPlayerMPFake p, MaterialTrip scout) { return null; }
        /** Enough of it lies in a store of the crew that somebody who is out for so many begins there. */
        default boolean stored(String item, int missing) { return true; }
        /** A round beside the site for earth, until so much of it is in the pack. Null when the last one has just found none. */
        default Skill earth(EntityPlayerMPFake p, int held) { return null; }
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
    private Load load;
    private final List<SchematicMaterials.Recipe> recipes;
    private final BlockPos site, to;
    private final Needs needs;
    private Skill child;
    /** Where the last step began. */
    private net.minecraft.world.phys.Vec3 from;
    private int steps, misses, start = -1, begun = -1, before, gained, benches;
    /** Finished pieces of the load in the pack at the start. */
    private int solid;
    private boolean worked, made;
    /** Steps in a row that changed nothing in the pack. */
    private int idle;
    /** The furnaces of this load are made, and now they are set down. */
    private boolean sets;
    /** The axe came to nothing. The logs come down without one. */
    private boolean clumsy;
    /** Called back, and back from a long way with whatever there was. */
    private boolean called, hurried, home;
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

    /** Out for all that nobody has seen, with this trip. What it comes past is its load from then on. */
    private boolean scouts;

    SiteErrand scouting(MaterialTrip trip) {
        scouts = true;
        child = trip;
        return this;
    }

    boolean scouts() { return scouts; }

    /** Now and then on the way out. The load changes with the trip, so that the bill counts on the right thing. */
    private boolean meets(EntityPlayerMPFake p, int now) {
        if (!scouts || (now + p.getId()) % 20 != 0 || !(child instanceof MaterialTrip trip) || trip.homebound() || !trip.between(p)) return false;
        var next = needs.meets(p, trip);
        if (next == null) return false;
        trip.stop(p);
        scouts = false;
        load = new Load(Work.GATHER, next.item(), next.due());
        begins(p);
        gained = now;
        child = next;
        needs.begun(p, child);
        before = contents(p);
        return true;
    }

    Load load() { return load; }
    /** Away from the site, where nobody can ask it for anything. */
    boolean out() { return load.work() == Work.GATHER || child instanceof MaterialTrip || child instanceof SlateTrip; }
    boolean doing(Skill step) { return child == step; }
    /** On the way to a box of the crew, or at it. */
    boolean atStore() { return child instanceof StockRun; }
    /** On the way to the furnaces with a load for them, and with more than the one that it stands at takes. Not for good, since some go to the trees first. */
    boolean brings(EntityPlayerMPFake p, int now) {
        return load.work() == Work.SMELT && load.count() > 0 && ticks(now) <= KeptLoad.MOST
                && SiteKiln.raw(SchematicSupply.held(p)) - (child instanceof KilnVisit visit && !visit.empties() ? SmeltPlan.LEAST : 0) >= SupplyPlan.PIECES;
    }
    /** The furnace that it is at or on the way to, or null. */
    KilnVisit visit() { return child instanceof KilnVisit visit ? visit : null; }
    /** On the way to a furnace only for what is done in it, or taking that out. */
    boolean empties() { return child instanceof KilnVisit visit && visit.empties(); }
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
        return due(called || sets ? 0 : start < 0 ? load.count() : Math.max(0, load.count() - brought(p)),
                child instanceof KilnVisit visit ? visit.pieces(load.item()) : 0);
    }
    /** Whoever is on the way to a furnace brings what is in it, also when sent only to empty it. The furnace leaves those to
     * the visitor, see {@link KilnLoads#smelting}, and a mate burnt the same eight panes once more. */
    static int due(int asked, int inFurnace) { return Math.max(asked, inFurnace); }
    void reserveWayside(Map<String, Integer> held, Map<String, Integer> pack) {
        if (child instanceof MaterialTrip trip) trip.reserveWayside(held, pack);
    }
    int brought(EntityPlayerMPFake p) { return start < 0 ? 0 : Math.max(0, stock(p) - start); }
    /** Whether the crew still counts on it, see {@link Heads#counts}, and for stones {@link StoneTrip.Promise}. */
    boolean counts(EntityPlayerMPFake p, int now) {
        return child instanceof MaterialTrip trip ? trip.counts(p) : child instanceof StoneTrip trip ? trip.promises() : Heads.counts(brought(p), ticks(now), -1, -1);
    }
    /** Pieces that are still to come and that the bill counts on. A load that comes no nearer covers nothing. */
    int promised(EntityPlayerMPFake p, int now) {
        int idle = now - gained;
        if (child instanceof StoneTrip trip && !trip.promises()) return 0;
        return idle <= SupplyPlan.PATIENCE || child instanceof MaterialTrip trip && brought(p) == 0 && trip.promises(p, idle) ? open(p) : 0;
    }
    /** Sent for something, and nobody knows yet which place it goes to. */
    boolean leaving() { return !scouts && !called && load.work() == Work.GATHER && (child == null || child instanceof MaterialTrip trip && trip.leaving()); }
    /** It has some, or knows where there is some. */
    boolean finds(EntityPlayerMPFake p) { return brought(p) > 0 || child instanceof MaterialTrip trip && trip.finds(p); }
    /** On the way home, whatever is still missing. */
    boolean called() { return called; }
    /** Called and really on the way. Whoever is up in a tree fells it first, and that took 2,000 ticks at a large oak. */
    boolean turned() { return called && (!(child instanceof MaterialTrip trip) || trip.homebound()); }
    /** The same, or a trip that has what it went for. */
    boolean homebound() { return called || child instanceof MaterialTrip trip && trip.homebound(); }
    /** A moss trip revisits its departure on purpose. Measure pacing anew at the turn
     * because a recalled worker may still be collecting drops. */
    Skill pacingLeg() {
        return load.work() == Work.GATHER && load.item().equals("moss_block")
                && child instanceof MaterialTrip trip && trip.homebound() && trip.item().equals(load.item()) ? trip : this;
    }
    int ticks(int now) { return begun < 0 ? 0 : now - begun; }
    String ended() { return last.isEmpty() ? ended : ended + ", after " + last; }
    /** The site needs it no more, or needs right now what is in the pack. Comes back at the next safe step with that. */
    void recall() {
        called = true;
        if (child instanceof MaterialTrip trip) trip.recall();
        else if (child instanceof StoneTrip stone) stone.recall();
        if (waiting != null) waiting.recall();
    }

    /** The wall has no log and this pack has some, or nobody needs any more. The rest of the tree it is in is for later. */
    void hurry() {
        recall();
        hurried = true;
        if (child instanceof MaterialTrip trip) trip.hurry();
    }
    /** Still at the trees, whether it has been called or not. */
    boolean lingers() { return child instanceof MaterialTrip trip && !trip.homebound(); }
    /** Told to leave the tree it is in. */
    boolean hurried() { return hurried; }

    /**
     * The next step to a pickaxe or an axe out of this pack, right where the worker stands. Null when it has one or when the pack does not
     * pay for it. The bench goes back into the pack with the last step: nobody comes by here to clear it away.
     */
    private Skill tool(EntityPlayerMPFake p) {
        if (++tooling > TOOL || FieldTools.level(p, axe ? "axe" : "pickaxe") >= 1) return null;
        var held = SchematicSupply.held(p);
        // One that has been used is not among what a pack can pay with.
        if (FieldTools.best(p, "shovel") >= 0) held.put(ToolWood.SHOVEL, 1);
        boolean bench = Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        var step = axe ? ToolWood.axe(held, bench) : ToolWood.step(held, bench);
        return step == null || CraftPlan.prepare(step.recipe(), step.times(), 3, MenuActions.inventory(p)).isEmpty() ? null
                : step.recipe().equals(ToolWood.PICK) && ToolWood.shovel(held) ? Workshop.craft(tasks, p, p.getDirection(), ToolWood.PICK, ToolWood.SHOVEL)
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
    /** Of the load in the pack. A trip for sandstone brings sand as well, and four of it are one. */
    private int stock(EntityPlayerMPFake p) {
        var held = SchematicSupply.held(p);
        int loose = load.work() == Work.GATHER ? FieldMaterials.pressed(held.getOrDefault(FieldMaterials.substitute(load.item()), 0)) : 0;
        return held.getOrDefault(load.item(), 0) + loose;
    }

    /**
     * Whoever comes home with sand for sandstone makes the stones at once, out of the pack and wherever that is, since the fire takes no sand for them. At a
     * house of the 26th twelve trips brought 280 sand for seventy stones. Nobody made one, and 78 of the sand became panes.
     */
    private Skill press(EntityPlayerMPFake p) {
        if (start < 0 || load.work() != Work.GATHER || FieldMaterials.substitute(load.item()).isEmpty()) return null;
        int blocks = SchematicSupply.held(p).getOrDefault(load.item(), 0);
        int pieces = Math.min(load.count() - (blocks - solid), stock(p) - blocks);
        return pieces < 1 ? null : SchematicSupply.onSite(tasks, p, load.item(), pieces);
    }

    private void begins(EntityPlayerMPFake p) {
        start = stock(p);
        solid = SchematicSupply.held(p).getOrDefault(load.item(), 0);
    }

    /** The next step, or null when the load is complete or nothing more can be done about it. */
    private Skill next(EntityPlayerMPFake p) {
        if (press(p) instanceof Skill press) return press;
        int have = stock(p), missing = load.count() - (have - start);
        ended = scouts ? "scouted" : called ? "called" : steps >= most(load) ? "steps" : misses >= MISSES ? "misses" : load.count() > 0 && missing <= 0 ? "done"
                : home ? "home" : "no step";
        if (scouts || called || steps++ >= most(load) || misses >= MISSES) return null;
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
            case GATHER -> missing <= 0 || home ? null
                    // Block by block an errand was over after one or two. At a house of the 26th 79 of them brought 34 pieces for a path of coarse dirt.
                    : load.item().equals("dirt") ? needs.earth(p, have + missing)
                    : allowed(p, SchematicSupply.next(tasks, agent, p, load.item(), have + missing, needs.stored(load.item(), missing) ? 2 * misses : Math.max(BENCH, 2 * misses), recipes, site, to), missing);
            case CRAFT -> {
                if (sets |= missing <= 0 && load.item().equals("furnace")) yield allowed(p, down(p), 0);
                // Logs pay for a pickaxe by way of boards, sticks and a bench.
                boolean tool = load.item().equals(ToolWood.PICK) && ToolWood.logs(SchematicSupply.held(p), Workshop.visible(p, Blocks.CRAFTING_TABLE) != null) == 0;
                if (missing <= 0 || !tool && !SchematicRecipes.payable(load.item(), SchematicSupply.held(p), recipes)) {
                    if (missing > 0) ended = "nothing payable";
                    yield null;
                }
                var pick = tool ? allowed(p, tool(p), 0) : null;
                if (pick != null) yield pick;
                if (load.quote() != null) {
                    var craft = SchematicSupply.onSite(tasks, p, load.item(), missing, load.quote());
                    yield craft == null ? null : allowed(p, craft, 0);
                }
                if (load.item().equals("furnace") && allowed(p, SiteKiln.toBench(tasks, p, site, steps - 1), 0) instanceof Skill way) yield way;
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

    /** Most of a load, for stones out of the pit. */
    static boolean most(int missing, int count) { return 2 * missing <= count; }

    private Skill allowed(EntityPlayerMPFake p, Skill step, int count) {
        var ok = needs.approve(p, step, count);
        if (ok == null && step != null) ended = "not now " + (EmptyTrips.goal(step) == null ? step.skillName() : EmptyTrips.goal(step));
        return ok;
    }

    /**
     * Whoever has made furnaces for a fire that the wall waits for sets them down before anything else, and lights what is in the pack. In a
     * scene of the 25th four people had one by tick 1,266, and three of them carried it to the pit or stood beside the wall with it until 2,400.
     */
    private Skill down(EntityPlayerMPFake p) {
        String product = SiteKiln.hurried(tasks, site, SchematicSupply.held(p));
        if (product == null) return null;
        var step = SiteKiln.step(tasks, agent, p, site, product, needs.smelting(product), 0, 0, tries(worked, steps, idle), id -> 0, needs::needs, needs.kilns());
        return step == null || step == SiteKiln.Step.LATER || step.skill() instanceof Gather || step.skill() instanceof MaterialTrip ? null : step.skill();
    }

    /**
     * Tries in a row for the next step at the furnaces. Whatever goes in or comes out begins them anew. They were all the steps of the errand before, and
     * after eight of those nobody set a furnace down any more. At two lodges of the 26th three people ended their errand like that with 28 to 30 stones in
     * the pack. The next ones of these went into a fire 225 to 700 ticks later, and 14 furnaces stood there of the 22 that the house was worth.
     */
    static int tries(boolean worked, int steps, int idle) { return worked ? Math.max(FEWER, idle) : steps - 1; }

    /** Four loads of eight take sixteen steps when boards and a furnace are made for each of them, and whoever empties some on the way takes more. */
    static int most(Load load) { return load.work() == Work.SMELT && load.count() > 0 ? 2 * STEPS : STEPS; }

    /** Furnaces that this errand has been to. */
    private final java.util.Set<SchematicRoute.Cell> seen = new java.util.HashSet<>();

    /**
     * One furnace after the other as long as there is something to put in and a furnace to take it. Whoever came to empty one empties the row, bricks and
     * panes alike, and whoever came to fill one does so after that, all on one way past the row. Each furnace once, and no more than {@link #most} of them.
     */
    private Skill smelt(EntityPlayerMPFake p) {
        boolean fills = load.count() > 0 && SmeltPlan.product(load.item()) instanceof SmeltPlan.Product product && SiteKiln.raw(SchematicSupply.held(p), product) >= SupplyPlan.PIECES;
        var next = fills ? null : along(p);
        if (next == null) next = feed(p);
        if (next == null) next = along(p);
        if (next instanceof KilnVisit visit) seen.add(visit.cell());
        return next;
    }

    private Skill along(EntityPlayerMPFake p) { return SiteKiln.sweep(tasks, p, site, seen, worked ? SiteKiln.cell(p.blockPosition()) : null, needs::needs); }

    private Skill feed(EntityPlayerMPFake p) {
        var product = SmeltPlan.product(load.item());
        if (product == null) return null;
        // Asked anew for every furnace, since others fill some, too.
        var step = SiteKiln.step(tasks, agent, p, site, load.item(), load.count() == 0 ? 0 : needs.smelting(load.item()), 0, 0,
                tries(worked, steps, idle), id -> 0, needs::needs, needs.kilns());
        if (step == null || step == SiteKiln.Step.LATER) return null;
        if (step.skill() != null) return step.skill();
        // The errand ends with the last pieces in the pack. A furnace it makes out of some of them.
        if (!step.gather().equals("furnace")) return null;
        var way = SiteKiln.toBench(tasks, p, site, tries(worked, steps, idle));
        return way != null ? way : SchematicSupply.next(tasks, agent, p, "furnace", step.count(), steps - 1, recipes, site, to);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) {
            begins(p);
            begun = gained = p.level().getServer().getTickCount();
            if (child != null) {
                needs.begun(p, child);
                before = contents(p);
            }
        }
        if (meets(p, p.level().getServer().getTickCount())) return Outcome.RUNNING;
        if (child == null) {
            if (!p.onGround() && !p.isInLiquid()) return Outcome.RUNNING;
            child = next(p);
            if (child == null) {
                int got = brought(p);
                detail = label() + ", " + got + " brought";
                if (load.work() == Work.SMELT) SiteKiln.passes(tasks, p, agent.alias(), site);
                // Nothing brought and nothing done about it either is no success at the bench or the furnace.
                return got == 0 && !called && (load.work() == Work.GATHER || !worked) ? Outcome.FAILED : Outcome.SUCCESS;
            }
            needs.begun(p, child);
            before = contents(p);
            from = p.position();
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
            if (done && !axe && needs.rock(p)) recall();
            return Outcome.RUNNING;
        }
        boolean far = child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof Procure dig && dig.spent();
        // Whoever came no nearer to a furnace and has not left the place gets to none of the others either. One tried four of them for 1,110 ticks.
        boolean rooted = result == Outcome.FAILED && child instanceof KilnVisit visit && visit.stalls() && from != null && FireWay.rooted(from.distanceTo(p.position()));
        boolean dug = child instanceof Procure, stones = child instanceof StoneTrip, earth = child instanceof EarthLoad;
        clumsy |= axe && result == Outcome.FAILED;
        child = null;
        worked |= result == Outcome.SUCCESS;
        made |= load.item().equals(ToolWood.PICK) && FieldTools.level(p, "pickaxe") >= 1;
        // Most of a load goes to the fire first. At a lodge of the 26th 63 stones of 64 went back down into the pit for 700 ticks.
        // From a long way everybody comes home for good, whatever there was. At a house of the 26th one came back with nine of 105 sandstones, went out again
        // with them in the pack, came back with eleven and with one more, and none of them had been in a fire 11,000 ticks later.
        home = result == Outcome.SUCCESS && (far && !dug || earth || stones && most(load.count() - brought(p), load.count()));
        boolean more = contents(p) != before;
        idle = more ? 0 : idle + 1;
        if (more) note(p);
        // Nobody walks a thousand blocks for nothing twice, whatever else came along on the way.
        if (result == Outcome.FAILED && (far || !more)) misses = far ? MISSES : misses + 1;
        else if (far && dug) misses = MISSES;
        if (rooted) misses = MISSES;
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
