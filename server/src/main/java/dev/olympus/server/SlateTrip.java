package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

/** Try a visible ledge first. Otherwise follow reported mine entrances and retrace the paid cuts. */
final class SlateTrip implements Skill {
    private final Tasks tasks;
    private final Agent agent;
    private final BlockPos origin;
    private final MineTrail trail = new MineTrail();
    private final int start, wanted;
    private Skill child;
    private int ticks, legs, failures, climbs;
    private boolean returning, scanned, triedKit;
    private String detail = "looking for exposed deepslate";

    SlateTrip(Tasks tasks, Agent agent, EntityPlayerMPFake p, int due) {
        this.tasks = tasks;
        this.agent = agent;
        origin = p.blockPosition().immutable();
        start = count(p);
        wanted = Math.clamp(due - start, 1, 64);
    }

    String item() { return "cobbled_deepslate"; }

    private int count(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.COBBLED_DEEPSLATE); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            detail = child.detail();
            if (result == Outcome.FAILED) {
                if (!(child instanceof Quarry)) failures++;
                if (child instanceof Procure) returning = true;
            } else failures = 0;
            child = null;
            return Outcome.RUNNING;
        }
        if (ticks > 36000 || failures >= 8) return fail("could not return from the mine");
        if (!Farm.ready(p) || !p.onGround()) return Outcome.RUNNING;
        int gain = count(p) - start;
        if (gain >= wanted || ticks > 18000 || failures >= 5 || legs >= 64 || Prospect.packHeavy(p)
                || trail.nearLimit() || p.getHealth() <= 8 || p.getFoodData().getFoodLevel() <= 5) returning = true;
        if (returning) {
            var next = trail.active() ? trail.retrace(tasks, p, false, true) : null;
            if (next != null && next.action() != null) child = next.action();
            else if (p.getBlockY() + 3 < origin.getY() && origin.distSqr(p.blockPosition()) <= 96 * 96) {
                if (++climbs > 2) return fail("still below the mine entrance");
                child = LoadedReturn.stairs(tasks, origin, 0.7).fromTunnel(trail.tunnelSide()).ravineBank();
            } else {
                if (gain <= 0) return fail("no deepslate returned");
                detail = "returned with " + gain + " cobbled deepslate";
                Olympus.LOG.info("event=schematic_slate agent={} returned={} wanted={} legs={} ticks={}",
                        agent.alias(), gain, wanted, legs, ticks);
                return Outcome.SUCCESS;
            }
            return Outcome.RUNNING;
        }
        if (!scanned) {
            scanned = true;
            int cuts = Math.clamp(wanted - gain, 1, 64);
            var quarry = new Quarry(tasks.claims(), cuts, true).part();
            if (quarry.supplied(p, 1)) {
                child = quarry;
                return Outcome.RUNNING;
            }
        }
        if (!FieldKit.advancedPick(p)) {
            if (gain > 0 || triedKit || trail.active()) returning = true;
            else {
                triedKit = true;
                child = new Procure(tasks, agent, "iron_pickaxe", 1, new MineTrail(), null);
            }
            return Outcome.RUNNING;
        }
        legs++;
        var site = tasks.landmarks.prospect(p, tasks, trail, 8, failures);
        if (site != null) child = site.action();
        if (child == null) {
            var branch = trail.branch(p.blockPosition(), Civilization.heading(agent, failures));
            if (branch != null) child = new Prospect(tasks, branch, failures >= 2 && trail.length() > 1, trail, Prospect.Goal.STONE);
            else child = trail.backtrack(tasks, p);
        }
        if (child == null) returning = true;
        return Outcome.RUNNING;
    }

    private Outcome fail(String why) { detail = why + " · " + detail; return Outcome.FAILED; }
    @Override public String detail() { return child == null ? detail : item() + " · " + child.detail(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { if (child != null) child.stop(p); }
}
