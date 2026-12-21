package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Obtain a carried stock of the wanted items with ordinary survival skills, re-planning from the real inventory after
 * every child finishes. Chopping, crafting (2×2 grid or a portable bench), quarrying exposed stone, smelting and mining
 * are the existing skills; this only chooses which one runs next. A failed child is retried a bounded number of times
 * with a wider search, a different heading or a staircase instead of a ledge, then the order stops with the reason.
 * A list that cannot be finished drops what needs the failed step and still makes the rest.
 */
final class Procure implements Skill {
    /** Starts a registered job by name, for example a dedicated {@code diamonds} job. Null when none is registered. */
    interface Jobs { Skill make(String id, Agent agent, EntityPlayerMPFake p, int count); }

    private static final Map<Procurement.Kind, Integer> RETRIES = Map.of(
            Procurement.Kind.CHOP, 4, Procurement.Kind.CRAFT, 2, Procurement.Kind.QUARRY, 3,
            Procurement.Kind.SMELT, 2, Procurement.Kind.MINE, 8);

    private final Tasks tasks;
    private final Agent agent;
    private List<Procurement.Want> wants;
    private final MineTrail trail;
    private final Jobs jobs;
    private final Map<Procurement.Kind, Integer> misses = new EnumMap<>(Procurement.Kind.class);
    private Skill current;
    private Procurement.Step running;
    private String detail;
    private String lastPlan = "";
    private int steps, stalls, expeditions, registered, settle, waiting, lastStock = -1;
    private Outcome outcome = Outcome.RUNNING;
    private String refusal, shortfall;

    Procure(Tasks tasks, Agent agent, String item, int goal, MineTrail trail, Jobs jobs) {
        this(tasks, agent, List.of(new Procurement.Want(item, goal)), trail, jobs);
    }

    Procure(Tasks tasks, Agent agent, List<Procurement.Want> wants, MineTrail trail, Jobs jobs) {
        if (wants.isEmpty() || wants.stream().anyMatch(want -> want.count() < 1 || want.count() > 2304))
            throw new IllegalArgumentException("Expected 1 to 2304 items");
        this.tasks = tasks;
        this.agent = agent;
        this.wants = List.copyOf(wants);
        this.trail = trail;
        this.jobs = jobs;
        detail = "planning " + label();
    }

    /** What will be carried on success. Shorter than the order once part of it had to be given up. */
    List<Procurement.Want> wants() { return wants; }
    /** Why part of the list was given up, or null. */
    String shortfall() { return shortfall; }

    private int goal() { return wants.stream().mapToInt(Procurement.Want::count).sum(); }

    private String label() {
        return wants.size() == 1 ? ItemNames.label(wants.getFirst().item(), wants.getFirst().count()) : "items";
    }

    private boolean wanted(String item) { return wants.stream().anyMatch(want -> want.item().equals(item)); }

    static int stock(EntityPlayerMPFake p, String id) {
        return Procurement.count(MenuActions.inventory(p), id);
    }

    @Override public String skillName() { return "procure"; }
    @Override public String detail() { return detail; }
    @Override public int step() { return running == null ? 0 : running.kind().ordinal(); }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        return p.containerMenu == p.inventoryMenu && !p.isUsingItem() && (current == null || current.yieldForRetreat(p));
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (current != null) {
            var result = current.tick(p);
            if (result == Outcome.RUNNING) return result;
            var child = current;
            current = null;
            child.stop(p);
            if (result == Outcome.FAILED) {
                var kind = running == null ? Procurement.Kind.FAIL : running.kind();
                int missed = misses.merge(kind, 1, Integer::sum);
                Olympus.LOG.info("event=procure_retry agent={} item={} step={} misses={} detail={}",
                        agent.alias(), wants.getFirst().item(), kind, missed, child.detail());
                if (missed > RETRIES.getOrDefault(kind, 1))
                    return giveUp(p, running, verb(running) + " failed: " + child.detail());
            }
            // Let drops land and the pickup counter settle before reading the pack.
            settle = 10;
            return Outcome.RUNNING;
        }
        if (settle > 0) {
            settle--;
            return Outcome.RUNNING;
        }
        var inventory = MenuActions.inventory(p);
        int have = Procurement.held(wants, inventory);
        if (Procurement.met(wants, inventory)) {
            // Climb out of any mine first, so the hand-over starts on the surface.
            var back = trail.active() ? trail.retrace(tasks, p, false, true) : null;
            if (back != null && back.action() != null) return start(p, null, back.action(), "returning to the surface");
            detail = "holding " + have + " " + label();
            return outcome = Outcome.SUCCESS;
        }
        if (!p.onGround() || p.isInLiquid() || !Farm.ready(p)) {
            // Waiting out a fall, a swim or an open menu, but not forever.
            return ++waiting > 600 ? fail("stuck off the ground with " + have + "/" + goal()) : Outcome.RUNNING;
        }
        waiting = 0;
        if (++steps > 400) return fail("ran out of steps with " + have + "/" + goal());
        var plan = Procurement.plan(wants, inventory, site(p));
        if (plan.isEmpty()) return Outcome.RUNNING;
        var next = Procurement.next(plan, inventory);
        if (next.kind() == Procurement.Kind.FAIL) return fail(next.reason());
        // A step that keeps "succeeding" without changing the plan or the stock is not progress.
        String fingerprint = plan.size() + ":" + next;
        boolean mining = next.kind() == Procurement.Kind.MINE;
        stalls = !mining && fingerprint.equals(lastPlan) && have == lastStock ? stalls + 1 : 0;
        lastPlan = fingerprint;
        lastStock = have;
        if (stalls > 3) return giveUp(p, next, next.kind() == Procurement.Kind.CHOP && !next.item().equals(ItemNames.LOGS)
                ? "found no " + next.item().replace("_log", "").replace('_', ' ') + " trees nearby; ask for any wood or planks instead"
                : verb(next) + " made no progress");
        var dir = Civilization.heading(agent, misses.getOrDefault(Procurement.Kind.MINE, 0)
                + misses.getOrDefault(Procurement.Kind.QUARRY, 0));
        Skill skill = switch (next.kind()) {
            case CHOP -> tasks.forage(agent, p, Math.min(32, next.count()), misses.getOrDefault(Procurement.Kind.CHOP, 0));
            // The requested tool itself is a gift: the crafter's own pickaxe or axe must not block it.
            case CRAFT -> wanted(next.item()) && FieldTools.tier(next.item()) > 0
                    ? Workshop.gift(tasks, p, dir, next.item(), trail)
                    : Craft.needsTable(next.item())
                    ? Workshop.craft(tasks, p, dir, next.item(), Math.min(64, next.count()), trail)
                    : tasks.craft(next.item(), Math.min(64, next.count()));
            case QUARRY -> misses.getOrDefault(Procurement.Kind.QUARRY, 0) == 0
                    ? tasks.quarry(Math.min(64, next.count()))
                    // No exposed ledge in reach: cut a walkable staircase into the rock instead.
                    : new Prospect(tasks, dir, misses.get(Procurement.Kind.QUARRY) >= 2, trail, Prospect.Goal.STONE);
            case SMELT -> smelt(p, next, dir);
            case MINE -> mine(p, next, dir);
            case FAIL -> null;
        };
        if (skill == null) return giveUp(p, next, refusal == null ? verb(next) + " has no safe start here" : refusal);
        return start(p, next, skill, describe(next, have));
    }

    private static Procurement.Site site(EntityPlayerMPFake p) {
        return new Procurement.Site(Workshop.visible(p, Blocks.CRAFTING_TABLE) != null,
                Workshop.visible(p, Blocks.FURNACE) != null, FieldTools.level(p, "pickaxe"));
    }

    /** Keep the part of a list that does not need the failed step. One item, or nothing left, ends the order. */
    private Outcome giveUp(EntityPlayerMPFake p, Procurement.Step step, String reason) {
        refusal = null;
        var kept = step == null ? wants : Procurement.without(wants, MenuActions.inventory(p), site(p), step);
        if (kept.isEmpty() || kept.size() == wants.size()) return fail(reason);
        Olympus.LOG.info("event=procure_shortfall agent={} kept={} dropped={} reason={}", agent.alias(), kept.size(),
                wants.size() - kept.size(), reason);
        wants = kept;
        shortfall = reason;
        misses.clear();
        stalls = 0;
        lastPlan = "";
        detail = "finishing " + goal() + " of the items";
        return Outcome.RUNNING;
    }

    private Skill refuse(String reason) {
        refusal = reason;
        return null;
    }

    private Outcome start(EntityPlayerMPFake p, Procurement.Step step, Skill skill, String what) {
        running = step;
        current = skill;
        detail = what;
        return Outcome.RUNNING;
    }

    private Skill smelt(EntityPlayerMPFake p, Procurement.Step step, Direction dir) {
        var furnace = Workshop.visible(p, Blocks.FURNACE);
        if (furnace != null) return tasks.smelt(step.item(), Math.min(64, step.count()), furnace);
        if (p.getInventory().countItem(net.minecraft.world.item.Items.FURNACE) > 0) return Workshop.furnace(tasks, p, dir, trail);
        return refuse("need a furnace in reach");
    }

    private Skill mine(EntityPlayerMPFake p, Procurement.Step step, Direction dir) {
        if (Prospect.packHeavy(p) && trail.active()) {
            var back = trail.retrace(tasks, p, false, true);
            if (back != null && back.action() != null) return back.action();
        }
        if (++expeditions > 60)
            return refuse("searched " + (expeditions - 1) + " times without enough " + ItemNames.label(step.item(), 2));
        if (step.item().equals("diamond")) {
            // A dedicated, registered diamond job takes precedence when one exists (see ADR 0022).
            // It is told how many are missing: its own default of three would end a set of armor early.
            if (jobs != null && registered < 3) {
                var job = jobs.make("diamonds", agent, p, Math.min(DiamondOrder.MAX, step.count()));
                if (job != null) {
                    registered++;
                    return job;
                }
            }
            var decision = Civilization.toolMaterials(agent, p, tasks, trail, true);
            return decision.action() == null ? refuse("no route to diamond level from here") : decision.action();
        }
        var goal = step.item().equals("raw_iron") || step.item().equals("coal") ? Prospect.Goal.IRON : Prospect.Goal.DIAMOND;
        return new Prospect(tasks, dir, misses.getOrDefault(Procurement.Kind.MINE, 0) >= 2, trail, goal);
    }

    private Outcome fail(String reason) {
        detail = reason;
        outcome = Outcome.FAILED;
        return outcome;
    }

    static String verb(Procurement.Step step) {
        if (step == null) return "returning";
        return switch (step.kind()) {
            case CHOP -> "chopping wood";
            case CRAFT -> "crafting " + step.item().replace('_', ' ');
            case QUARRY -> "quarrying stone";
            case SMELT -> "smelting " + step.item().replace('_', ' ');
            case MINE -> "mining for " + ItemNames.label(step.item(), 2);
            case FAIL -> "planning";
        };
    }

    private String describe(Procurement.Step step, int have) {
        String count = switch (step.kind()) {
            case CHOP -> step.count() + " " + ItemNames.label(ItemNames.LOGS, step.count());
            case CRAFT, SMELT -> step.count() + "×";
            case QUARRY -> step.count() + " cobblestone";
            case MINE -> "";
            case FAIL -> "";
        };
        return verb(step) + (count.isEmpty() ? "" : " " + count) + " · " + have + "/" + goal() + " " + label();
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (current != null) current.stop(p);
        current = null;
    }
}
