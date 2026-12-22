package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.EnumMap;
import java.util.Map;

/**
 * Obtain a carried stock of one item with ordinary survival skills, re-planning from the real inventory after every
 * child finishes. Chopping, crafting (2×2 grid or a portable bench), quarrying exposed stone, smelting and mining are
 * the existing skills; this only chooses which one runs next. A failed child is retried a bounded number of times
 * with a wider search, a different heading or a staircase instead of a ledge, then the order stops with the reason.
 */
final class Procure implements Skill {
    /** Starts a registered job by name, for example a dedicated {@code diamonds} job. Null when none is registered. */
    interface Jobs { Skill make(String id, Agent agent, EntityPlayerMPFake p); }

    private static final Map<Procurement.Kind, Integer> RETRIES = Map.of(
            Procurement.Kind.CHOP, 4, Procurement.Kind.CRAFT, 2, Procurement.Kind.QUARRY, 3,
            Procurement.Kind.SMELT, 2, Procurement.Kind.MINE, 8);

    private final Tasks tasks;
    private final Agent agent;
    private final String item;
    private final int goal;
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

    Procure(Tasks tasks, Agent agent, String item, int goal, MineTrail trail, Jobs jobs) {
        if (goal < 1 || goal > 2304) throw new IllegalArgumentException("Expected 1 to 2304 items");
        this.tasks = tasks;
        this.agent = agent;
        this.item = item;
        this.goal = goal;
        this.trail = trail;
        this.jobs = jobs;
        detail = "planning " + ItemNames.label(item, goal);
    }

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
            if (result == Outcome.FAILED) {
                var kind = running == null ? Procurement.Kind.FAIL : running.kind();
                int missed = misses.merge(kind, 1, Integer::sum);
                Olympus.LOG.info("event=procure_retry agent={} item={} step={} misses={} detail={}",
                        agent.alias(), item, kind, missed, child.detail());
                if (missed > RETRIES.getOrDefault(kind, 1))
                    return fail(verb(running) + " failed: " + child.detail());
            } else if (running != null && (running.kind() == Procurement.Kind.MINE || running.kind() == Procurement.Kind.QUARRY)) {
                // Travel to a different vantage or a completed mining stage opens new headings.
                // The expedition limit still applies even if none of those steps yield the item.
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
        int have = stock(p, item);
        if (have >= goal) {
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
            detail = "holding " + have + " " + ItemNames.label(item, have);
            return outcome = Outcome.SUCCESS;
        }
        if (!p.onGround() || p.isInLiquid() || !Farm.ready(p)) {
            // Waiting out a fall, a swim or an open menu, but not forever.
            return ++waiting > 600 ? fail("stuck off the ground with " + have + "/" + goal) : Outcome.RUNNING;
        }
        waiting = 0;
        if (++steps > 400) return fail("ran out of steps with " + have + "/" + goal);
        if (!trail.active() && (item.equals("iron_ingot") || item.equals("raw_iron"))) {
            var shared = tasks.ironStock.supplement(agent, p, tasks, goal, item.equals("raw_iron"));
            if (shared != null) return start(p, null, shared, "collecting shared iron");
        }
        var inventory = MenuActions.inventory(p);
        var site = new Procurement.Site(Workshop.visible(p, Blocks.CRAFTING_TABLE) != null,
                Workshop.visible(p, Blocks.FURNACE) != null, FieldTools.level(p, "pickaxe"));
        var plan = Procurement.plan(item, goal, inventory, site);
        if (plan.isEmpty()) return Outcome.RUNNING;
        var next = Procurement.next(plan, inventory);
        if (next.kind() == Procurement.Kind.FAIL) return fail(next.reason());
        // A step that keeps "succeeding" without changing the plan or the stock is not progress.
        String fingerprint = plan.size() + ":" + next;
        boolean mining = next.kind() == Procurement.Kind.MINE || next.kind() == Procurement.Kind.QUARRY;
        stalls = !mining && fingerprint.equals(lastPlan) && have == lastStock ? stalls + 1 : 0;
        lastPlan = fingerprint;
        lastStock = have;
        if (stalls > 3) return fail(next.kind() == Procurement.Kind.CHOP && !next.item().equals(ItemNames.LOGS)
                ? "found no " + next.item().replace("_log", "").replace('_', ' ') + " trees nearby; ask for any wood or planks instead"
                : verb(next) + " made no progress");
        var dir = Civilization.heading(agent, misses.getOrDefault(Procurement.Kind.MINE, 0)
                + misses.getOrDefault(Procurement.Kind.QUARRY, 0));
        if (trail.active() && next.kind() == Procurement.Kind.CRAFT && next.item().equals("stone_pickaxe")
                && !next.item().equals(item) && !site.table()) {
            var replacement = Workshop.escapePick(tasks, p, dir);
            if (replacement != null) return start(p, next, replacement, describe(next, have));
        }
        Skill skill = switch (next.kind()) {
            case CHOP -> tasks.forage(agent, p, Math.min(32, next.count()), misses.getOrDefault(Procurement.Kind.CHOP, 0));
            // The requested tool itself is a gift: the crafter's own pickaxe or axe must not block it.
            case CRAFT -> next.item().equals(item) && FieldTools.tier(item) > 0 ? Workshop.gift(tasks, p, dir, item, trail)
                    : Craft.needsTable(next.item())
                    ? Workshop.craft(tasks, p, dir, next.item(), Math.min(64, next.count()), trail)
                    : tasks.craft(next.item(), Math.min(64, next.count()));
            case QUARRY -> misses.getOrDefault(Procurement.Kind.QUARRY, 0) == 0
                    ? tasks.quarry(Math.min(64, next.count()))
                    // No exposed ledge in reach: cut a walkable staircase into the rock instead.
                    : prospect(p, dir, Procurement.Kind.QUARRY, Prospect.Goal.STONE, null);
            case SMELT -> smelt(p, next, dir);
            case MINE -> mine(p, next, dir);
            case FAIL -> null;
        };
        if (skill == null) return outcome == Outcome.FAILED ? outcome : fail(verb(next) + " has no safe start here");
        return start(p, next, skill, describe(next, have));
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
        fail("need a furnace in reach");
        return null;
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
            if (jobs != null && registered < 3) {
                var job = jobs.make("diamonds", agent, p);
                if (job != null) {
                    registered++;
                    return job;
                }
            }
            var decision = Civilization.toolMaterials(agent, p, tasks, trail, true);
            if (decision.action() == null) fail("no route to diamond level from here");
            return decision.action();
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
            fail("searched " + (expeditions - 1) + " times without enough " + ItemNames.label(item, 2));
            return null;
        }
        int failed = misses.getOrDefault(kind, 0);
        if (failed >= 3 && trail.active() && p.getBlockY() > 48 && tasks.claims().nearSettlement(p.blockPosition())) {
            var back = trail.retrace(tasks, p, false, true);
            if (back != null && back.action() != null) return back.action();
        }
        // Counted orders use the same witnessed entrances as the independent miners. Rotating in
        // place in the settlement buffer only exhausts four headings without ever leaving town.
        int stage = switch (goal) { case STONE -> 3; case IRON -> 5; case DIAMOND -> 8; };
        var site = tasks.landmarks.prospect(p, tasks, trail, stage, failed);
        if (site != null) return site.action();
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
        return verb(step) + (count.isEmpty() ? "" : " " + count) + " · " + have + "/" + goal + " " + ItemNames.label(item, goal);
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (current != null) current.stop(p);
        current = null;
    }
}
