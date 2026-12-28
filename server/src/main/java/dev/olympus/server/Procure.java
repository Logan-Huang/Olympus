package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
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
    private BlockPos departure, bank;
    private int climbs;
    private int steps, stalls, expeditions, registered, settle, waiting, lastStock = -1;
    private Outcome outcome = Outcome.RUNNING;
    private String refusal, shortfall;
    /** Ticks that the order may go on without a single piece, or 0 for as long as it takes. */
    private int patience;
    private int most = -1, vain, deepest = Integer.MAX_VALUE;
    /** A way down that still gets deeper has this long for the next block, whatever the clock says. The rock ends it. */
    private static final int NEXT_BLOCK = 200;
    private boolean spent;
    private final RockLooks looks = new RockLooks();
    /** The pit has been tried. */
    private boolean pitted;

    /** The clock for a search after one more look: a find sets it back, and a new depth leaves time to dig on. */
    static int vain(int vain, int patience, boolean found, boolean deeper) {
        return found ? 0 : deeper ? Math.min(vain, Math.max(0, patience - NEXT_BLOCK)) : vain;
    }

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

    /**
     * For a building site, where others can look elsewhere. Without a single piece in this time the worker comes up again.
     * The way down to the ore counts extra.
     */
    Procure within(int ticks, int y) {
        boolean ore = wants.stream().anyMatch(want -> FieldMaterials.ORES.contains(want.item()));
        patience = ticks + (ore ? DEEPER * Math.clamp(y - ORE, 0, 100) : 0);
        return this;
    }
    /** A stair takes about so long for one block down. Iron begins at this height. */
    private static final int DEEPER = 20, ORE = 16;
    /** It came home because it found nothing. */
    boolean spent() { return spent; }

    /** Pieces of the order in the pack, raw ones as well. */
    private int pieces(EntityPlayerMPFake p) {
        int sum = 0;
        for (var want : wants) {
            sum += stock(p, want.item());
            if (want.item().endsWith("_ingot")) sum += stock(p, "raw_" + want.item().substring(0, want.item().length() - "_ingot".length()));
        }
        return sum;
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
        if (departure == null && p.onGround() && !trail.active()) departure = p.blockPosition().immutable();
        if (departure != null && running != null && running.kind() == Procurement.Kind.MINE && climbs == 0
                && p.onGround() && !p.isInLiquid() && p.getBlockY() >= departure.getY() - 2
                && p.getBlockY() <= departure.getY() + 3 && !p.blockPosition().equals(bank)
                && !CaveAscent.underBank(p) && !CaveAscent.rockAbove(p))
            bank = p.blockPosition().immutable();
        if (patience > 0 && !spent && ++vain % 20 == 0) {
            int have = pieces(p);
            boolean down = trail.active() && p.getBlockY() < deepest;
            deepest = Math.min(deepest, p.getBlockY());
            vain = vain(vain, patience, have > most, down);
            if (have > most) most = have;
            else if (!down && vain > patience && !(current instanceof PitLoad) && p.onGround() && (current == null || current.yieldForRetreat(p))) {
                Olympus.LOG.info("event=procure_spent agent={} item={} at={} ticks={}", agent.alias(), wants.getFirst().item(), p.blockPosition().toShortString(), vain);
                spent = true;
                if (current != null) current.stop(p);
                current = null;
                running = null;
            }
        }
        if (current != null) {
            // A mined order ends on the bank. The next job (delivery, armor
            // or construction) chooses the actual destination. Walking all
            // the way back to a stale departure can cross the ravine again.
            boolean surfaced = running == null && climbs > 0 && departure != null && !trail.active()
                    && p.onGround() && !p.isInLiquid() && p.getBlockY() + 3 >= departure.getY()
                    && !CaveAscent.underBank(p) && !CaveAscent.rockAbove(p);
            var result = surfaced ? Outcome.SUCCESS : current.tick(p);
            if (result == Outcome.RUNNING) return result;
            var child = current;
            current = null;
            child.stop(p);
            boolean stone = running != null && running.kind() == Procurement.Kind.QUARRY, above = !trail.active();
            if (stone && above) {
                if (result == Outcome.SUCCESS && (child instanceof Quarry || child instanceof PitLoad)) looks.found();
                else if (child instanceof Quarry) looks.none(p.blockPosition());
                else looks.walked();
            }
            if (result == Outcome.FAILED) {
                var kind = running == null ? Procurement.Kind.FAIL : running.kind();
                int missed = misses.merge(kind, 1, Integer::sum);
                Olympus.LOG.info("event=procure_retry agent={} item={} step={} misses={} detail={}",
                        agent.alias(), wants.getFirst().item(), kind, missed, child.detail());
                if (missed > RETRIES.getOrDefault(kind, 1))
                    return giveUp(p, running, verb(running) + " failed: " + child.detail());
            } else if (running != null && (running.kind() == Procurement.Kind.MINE || running.kind() == Procurement.Kind.QUARRY)) {
                // Travel to a different vantage or a completed mining stage opens new headings.
                // The expedition limit still applies even if none of those steps yield the item.
                // On open ground the looks for stone keep their own count, which no walk sets back.
                misses.remove(running.kind());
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
        if (spent || Procurement.met(wants, inventory)) {
            // Climb out of any mine first, so the hand-over starts on the surface.
            var back = trail.active() ? trail.retrace(tasks, p, false, true) : null;
            if (back != null && back.action() != null) return start(p, null, back.action(), "returning to the surface");
            // The last shared stair can start halfway down a long ravine. Follow the
            // bank up to departure height before handing off the mined stock.
            if (expeditions > 0 && departure != null && departure.getY() >= 48
                    && p.getBlockY() + 3 < departure.getY() && departure.distSqr(p.blockPosition()) <= 96 * 96) {
                // The route to town can cross the ravine a second time. From
                // the lip, try the dry step we actually used on the way in.
                if (++climbs > 2) return fail("holding the order, but still below the ravine rim");
                var target = climbs == 1 && bank != null && bank.distSqr(p.blockPosition()) <= 32 * 32
                        ? bank : departure;
                Skill ascent = LoadedReturn.stairs(tasks, target, 0.7).fromTunnel(trail.tunnelSide()).ravineBank();
                return start(p, null, ascent, "climbing out of the ravine");
            }
            if (spent && have == 0) return fail("no " + label() + " in " + vain + " ticks");
            detail = "holding " + have + " " + label();
            return outcome = Outcome.SUCCESS;
        }
        if (!p.onGround() || p.isInLiquid() || !Farm.ready(p)) {
            // Waiting out a fall, a swim or an open menu, but not forever.
            return ++waiting > 600 ? fail("stuck off the ground with " + have + "/" + goal()) : Outcome.RUNNING;
        }
        waiting = 0;
        if (++steps > 400) return fail("ran out of steps with " + have + "/" + goal());
        var only = wants.size() == 1 ? wants.getFirst() : null;
        if (only != null && !trail.active() && (only.item().equals("iron_ingot") || only.item().equals("raw_iron"))) {
            var shared = tasks.ironStock.supplement(agent, p, tasks, only.count(), only.item().equals("raw_iron"));
            if (shared != null) return start(p, null, shared, "collecting shared iron");
        }
        var plan = Procurement.plan(wants, inventory, site(p));
        if (plan.isEmpty()) return Outcome.RUNNING;
        var next = Procurement.next(plan, inventory);
        if (next.kind() == Procurement.Kind.FAIL) return fail(next.reason());
        // Once a bench found no place, the wooden pickaxe has to do.
        if (!misses.containsKey(Procurement.Kind.CRAFT)) next = Procurement.better(next, inventory, site(p));
        // A step that keeps "succeeding" without changing the plan or the stock is not progress.
        String fingerprint = plan.size() + ":" + next;
        boolean mining = next.kind() == Procurement.Kind.MINE || next.kind() == Procurement.Kind.QUARRY;
        stalls = !mining && fingerprint.equals(lastPlan) && have == lastStock ? stalls + 1 : 0;
        lastPlan = fingerprint;
        lastStock = have;
        if (stalls > 3) return giveUp(p, next, next.kind() == Procurement.Kind.CHOP && !next.item().equals(ItemNames.LOGS)
                ? "found no " + next.item().replace("_log", "").replace('_', ' ') + " trees nearby; ask for any wood or planks instead"
                : verb(next) + " made no progress");
        var dir = Civilization.heading(agent, misses.getOrDefault(Procurement.Kind.MINE, 0)
                + misses.getOrDefault(Procurement.Kind.QUARRY, 0));
        if (trail.active() && next.kind() == Procurement.Kind.CRAFT && next.item().equals("stone_pickaxe")
                && !wanted(next.item()) && !site(p).table()) {
            var replacement = Workshop.escapePick(tasks, p, dir);
            if (replacement != null) return start(p, next, replacement, describe(next, have));
        }
        Skill skill = switch (next.kind()) {
            case CHOP -> tasks.forage(agent, p, Math.min(32, next.count()), misses.getOrDefault(Procurement.Kind.CHOP, 0));
            // The requested tool itself is a gift: the crafter's own pickaxe or axe must not block it.
            case CRAFT -> wanted(next.item()) && FieldTools.tier(next.item()) > 0
                    ? Workshop.gift(tasks, p, dir, next.item(), trail)
                    : Craft.needsTable(next.item())
                    ? Workshop.craft(tasks, p, dir, next.item(), Math.min(64, next.count()), trail)
                    : tasks.craft(next.item(), Math.min(64, next.count()));
            case QUARRY -> stone(p, next, dir);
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

    /** Open rock in sight, and else a way down to some. */
    private Skill stone(EntityPlayerMPFake p, Procurement.Step step, Direction dir) {
        int count = Math.min(64, step.count());
        if (trail.active() ? misses.getOrDefault(Procurement.Kind.QUARRY, 0) == 0 : looks.worth(p.blockPosition()) && (pitted || !looks.over()))
            return tasks.quarry(count).part();
        if (!trail.active() && looks.over() && !pitted) {
            // A crew sends somebody here when its pits led to nothing. The errand is over, and others are not kept waiting for it.
            if (patience > 0 && wanted("cobblestone")) return refuse("no open rock in sight at two places");
            pitted = true;
            return new PitLoad(tasks.claims(), p.blockPosition(), Math.max(count, 16), () -> false, new PitPick(tasks)).back();
        }
        // No exposed ledge in reach: cut a walkable staircase into the rock instead.
        return prospect(p, dir, Procurement.Kind.QUARRY, Prospect.Goal.STONE, null);
    }

    private Skill mine(EntityPlayerMPFake p, Procurement.Step step, Direction dir) {
        if (Prospect.packHeavy(p) && trail.active()) {
            var back = trail.retrace(tasks, p, false, true);
            if (back != null && back.action() != null) return back.action();
        }
        if (step.item().equals("diamond")) {
            if (++expeditions > 60) {
                fail("searched 60 times without enough diamonds");
                return null;
            }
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
        Item requested = switch (step.item()) {
            case "coal" -> Items.COAL;
            case "raw_iron" -> Items.RAW_IRON;
            case "raw_gold" -> Items.RAW_GOLD;
            case "raw_copper" -> Items.RAW_COPPER;
            case "lapis_lazuli" -> Items.LAPIS_LAZULI;
            case "redstone" -> Items.REDSTONE;
            default -> null;
        };
        var goal = requested == Items.RAW_GOLD || requested == Items.REDSTONE
                ? Prospect.Goal.DIAMOND : Prospect.Goal.IRON;
        return prospect(p, dir, Procurement.Kind.MINE, goal, requested);
    }

    private Skill prospect(EntityPlayerMPFake p, Direction dir, Procurement.Kind kind, Prospect.Goal goal, Item requested) {
        // A short, lit descent is a successful leg too. From the high plateaus a miner can
        // complete sixty such legs before making even one branch at iron level.
        int limit = goal == Prospect.Goal.IRON && trail.length() > 1 ? 140 : 60;
        if (++expeditions > limit) {
            fail("searched " + (expeditions - 1) + " times without enough " + label());
            return null;
        }
        int failed = misses.getOrDefault(kind, 0);
        if (failed >= 3 && trail.active() && p.getBlockY() > 48 && tasks.claims().nearSettlement(p.blockPosition())) {
            var back = trail.retrace(tasks, p, false, true);
            if (back != null && back.action() != null) return back.action();
        }
        // Counted orders use the same witnessed entrances as the independent miners. Rotating in
        // place in the settlement buffer only exhausts four headings without ever leaving town.
        int stage = switch (goal) { case STONE -> 3; case IRON -> 5; case DIAMOND, LAVA -> 8; };
        var site = tasks.landmarks.prospect(p, tasks, trail, stage, failed);
        if (site != null) return site.action();
        // Out of the village first. Beside a house all four headings are refused.
        if (!trail.active() && Craters.homeGround(p.level(), p.blockPosition())) return new Relocate(tasks.claims(), tasks.claims().prospect(p));
        var branch = trail.branch(p.blockPosition(), dir);
        if (branch != null) return new Prospect(tasks, branch, failed >= 2 && trail.length() > 1, trail, goal, requested);
        var back = trail.backtrack(tasks, p);
        return back != null ? back : new Relocate(tasks.claims(), tasks.claims().prospect(p));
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
