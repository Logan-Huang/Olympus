package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.item.Items;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Mine a requested number of diamonds from whatever kit the worker carries, on ordinary terrain.
 * The plan is recomputed from the inventory before every step, exactly like the miners' own goal:
 * timber and a wooden pick, a staircase to stone, stone pick, raw iron and a furnace, an iron pick,
 * then the stairs down to Y -58 where dry and a level branch taking diamonds in view. A failed step
 * is retried from a new heading instead of ending the order. On success the worker climbs its own stairs.
 */
final class DiamondOrder implements Skill {
    static final int DEFAULT = 3;
    static final int MAX = 64;
    // Failed steps allowed since the last real progress (a better pick, more iron, a diamond or eight blocks deeper).
    private static final int ATTEMPTS = 24;
    private static final Pattern COUNTED = Pattern.compile("\\b([1-9][0-9]?) diamonds?\\b");

    private final Tasks tasks;
    private final Agent agent;
    private final int wanted;
    private final MineTrail trail = new MineTrail();
    private Skill current;
    private String currentGoal = "Prepare tools";
    private int initial = -1;
    private int failures;
    private int attempts;
    private int turns;
    private int steps;
    private boolean returning;
    private int got, stage, y, wait, progress = Integer.MIN_VALUE, deepest = Integer.MAX_VALUE;
    private String result;

    DiamondOrder(Tasks tasks, Agent agent, int wanted) {
        this.tasks = tasks;
        this.agent = agent;
        this.wanted = checked(wanted);
    }

    static int checked(int wanted) {
        if (wanted < 1 || wanted > MAX) throw new IllegalArgumentException("Request 1 to " + MAX + " diamonds.");
        return wanted;
    }

    /** The number in a chat request such as "mine 5 diamonds", or the default. Only digits are read. */
    static int count(String line) {
        if (line == null) return DEFAULT;
        var m = COUNTED.matcher(line.toLowerCase(Locale.ROOT));
        if (!m.find()) return DEFAULT;
        return Math.min(MAX, Integer.parseInt(m.group(1)));
    }

    int wanted() { return wanted; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (result != null) return Outcome.FAILED;
        int have = p.getInventory().countItem(Items.DIAMOND);
        if (initial < 0) initial = have;
        got = Math.max(0, have - initial);
        y = p.getBlockY();
        int now = progress(p);
        if (now > progress || y <= deepest - 8) {
            progress = Math.max(progress, now);
            deepest = Math.min(deepest, y);
            attempts = 0;
        }
        if (current == null) {
            // Back off briefly after a failure, as the free-roaming plan does, so a busy furnace or a
            // blocked face is not retried every tick.
            if (wait > 0) {
                wait--;
                return Outcome.RUNNING;
            }
            if (p.level() != p.level().getServer().overworld()) return failed("diamonds are mined in the Overworld");
            // Plan only from a stable stance. Falling, swimming and climbing hand back control on landing.
            if (!p.onGround()) return Outcome.RUNNING;
            if (++steps > 1500) return failed("order took too many steps");
            current = plan(p, have - initial >= wanted);
            if (current == null) {
                if (have - initial >= wanted) return Outcome.SUCCESS;
                return failed(Prospect.packHeavy(p) ? "pack full, no accessible shared chest"
                        : "no safe next step toward diamond level");
            }
        }
        var outcome = current.tick(p);
        if (outcome == Outcome.RUNNING) return outcome;
        var child = current;
        current = null;
        child.stop(p);
        if (outcome == Outcome.SUCCESS) {
            failures = 0;
            return Outcome.RUNNING;
        }
        // On the way home a lost stair is not a reason to fail an order that already has its diamonds.
        if (returning && p.getInventory().countItem(Items.DIAMOND) - initial >= wanted) return Outcome.SUCCESS;
        failures++;
        Olympus.LOG.info("event=diamond_step_failed agent={} attempt={} y={} reason={}", agent.alias(),
                attempts + 1, p.getBlockY(), child.detail());
        if (++attempts >= ATTEMPTS) return failed("gave up after " + ATTEMPTS + " failed steps · " + child.detail());
        if (failures % 2 == 0) turns++;
        wait = Math.min(40, 5 * failures);
        if (child instanceof AtBlock) wait = 100;
        return Outcome.RUNNING;
    }

    // Tools and ore in hand, in the order the plan needs them.
    private static int progress(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        int tier = FieldKit.advancedPick(p) ? 3 : FieldTools.redundant(p, "stone_pickaxe") ? 2
                : FieldTools.redundant(p, "wooden_pickaxe") ? 1 : 0;
        return tier * 1000 + Math.min(9, inv.countItem(Items.RAW_IRON) + inv.countItem(Items.IRON_INGOT)) * 10
                + Math.min(9, inv.countItem(Items.DIAMOND));
    }

    private Skill plan(EntityPlayerMPFake p, boolean enough) {
        if (enough) {
            returning = true;
            var home = trail.retrace(tasks, p, true, false);
            currentGoal = "Climb the stairs home";
            return home == null ? null : home.action();
        }
        returning = false;
        if (got > 0) trail.partialLoad(initial + got);
        // Prospect deliberately ends with two slots left. Once back at
        // the entrance, unload through the normal audited storage job
        // instead of repeatedly starting an already-finished survey.
        if (!trail.active() && Prospect.packHeavy(p)) {
            if (failures >= 3) return null;
            var deposit = tasks.furnishings.store(agent, p, tasks, tasks.settlement);
            currentGoal = "Unload mining supplies";
            return deposit == null ? tasks.mineStore.unload(agent, p, tasks, trail) : deposit.action();
        }
        var decision = Civilization.diamonds(agent, p, tasks, failures, turns, trail, null);
        if (decision != null && decision.action() != null) {
            stage = decision.goal().objective().equals("Mine diamonds") ? decision.goal().current() : stage;
            currentGoal = decision.goal().objective() + " · " + decision.goal().steps().get(
                    Math.min(decision.goal().current(), decision.goal().steps().size() - 1));
            return decision.action();
        }
        // The standing goal stops at eight carried diamonds. A larger order keeps strip mining.
        if (FieldKit.advancedPick(p) && !Prospect.packHeavy(p)) {
            currentGoal = "Strip mine at diamond level";
            stage = 8;
            return new Prospect(tasks, Civilization.heading(agent, turns), failures >= 2, trail, Prospect.Goal.DIAMOND);
        }
        return null;
    }

    private Outcome failed(String reason) {
        result = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() {
        if (result != null) return "mining diamonds · " + result;
        return "mining diamonds " + got + "/" + wanted + " · " + currentGoal
                + (current == null ? "" : " · " + current.detail());
    }

    @Override public int step() {
        return returning ? 3 : stage < 8 ? 0 : y > -50 ? 1 : 2;
    }

    @Override public String skillName() { return "diamonds"; }

    // A threat or a fall into water pauses the order; the plan is rebuilt from the safe landing.
    // An unfinished click or craft is abandoned rather than replayed; the next plan starts over from the inventory.
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (current != null) current.stop(p);
        current = null;
        return p.containerMenu == p.inventoryMenu && !p.isUsingItem();
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (current != null) current.stop(p);
        current = null;
        Survival.inputs(p).stopMovement();
    }
}
