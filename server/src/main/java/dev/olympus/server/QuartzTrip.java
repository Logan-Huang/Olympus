package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** A builder keeps its placement reserved through the round trip. Only a returned load counts. */
final class QuartzTrip implements Skill {
    private enum Phase { OUT, PREPARE, BUILD, REKIT, REJOIN, SEARCH, RETURN, IN }
    private final Tasks tasks;
    private final Agent agent;
    private final NetherMaterial material;
    private final int start, wanted;
    private final NetherWalk walk = new NetherWalk();
    private final HashSet<BlockPos> banks = new HashSet<>();
    private final HashSet<NetherPortal.Shortage> commissioned = new HashSet<>();
    private BlockPos workshop;
    private final BlockPos departure;
    private int missing;
    private Phase phase = Phase.OUT;
    private Skill child;
    private QuartzSearch search;
    private BlockPos gate;
    private List<BlockPos> trail;
    private int index, ticks, returnTicks, legTicks, retries;
    private boolean built, recalled;
    private String detail = "checking for a portal";
    private String reason;

    QuartzTrip(Tasks tasks, Agent agent, EntityPlayerMPFake p, int due, NetherMaterial material) {
        this.material = material;
        this.tasks = tasks;
        this.agent = agent;
        this.departure = p.blockPosition().immutable();
        start = count(p);
        wanted = Math.clamp(due - SchematicSupply.held(p).getOrDefault(item(), 0), 1, 64);
    }

    String item() { return material.id; }

    private int count(EntityPlayerMPFake p) { return p.getInventory().countItem(material.drop); }

    boolean arrived(ServerPlayer p) { return child instanceof PortalTrip trip && trip.arrived(p); }

    void recall() { recalled = true; }

    boolean surveyed() { return search != null; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            var done = child;
            child = null;
            done.stop(p);
            return finished(p, done, result);
        }
        switch (phase) {
            case OUT -> {
                if (!Farm.ready(p) || p.getHealth() <= NetherRules.RETURN_HEALTH || p.getFoodData().getFoodLevel() < 6
                        || p.getInventory().getFreeSlot() < 0
                        || material.needsPick && Excavate.pick(p, material.block.defaultBlockState()) < 0)
                    return fail("need health, food, pack space and tools for " + item());
                if (!NetherSafety.gold(p) && NetherSafety.carriesGold(p) && !NetherSafety.wearGold(p))
                    return fail("could not equip carried gold");
                child = new PortalTrip(tasks, true);
            }
            case PREPARE -> {
                if (ticks > 3600) return fail("portal supply run timed out");
                if (!p.onGround()) return Outcome.RUNNING;
                child = supplies(p);
                if (child == null) {
                    phase = Phase.BUILD;
                    child = new NetherPortal(tasks, p).returningTo(departure);
                }
            }
            case BUILD, REKIT, REJOIN -> throw new IllegalStateException("Missing frame job");
            case SEARCH -> {
                if (recalled || !Farm.ready(p) || p.getHealth() <= NetherRules.RETURN_HEALTH
                        || p.getFoodData().getFoodLevel() < 5) return home(p, "called back or unsafe");
                if (ticks % 5 == 0 && !NetherFight.hostiles(p, 7).isEmpty())
                    return home(p, "hostiles near the Nether route");
                if (count(p) - start >= wanted) return home(p, null);
                if (search.tick(p) == Outcome.FAILED) return home(p, search.detail());
            }
            case RETURN -> {
                // A survey may circle the portal. Do not retrace a loop through the portal itself.
                if (++returnTicks > 3600 || gate != null && p.onGround() && gate.distSqr(p.blockPosition()) <= 9
                        && (gate.getY() == p.getBlockY() || gate.getY() == p.getBlockY() + 1)
                        && Sight.sees(p, gate) && p.level().getBlockState(gate).is(Blocks.NETHER_PORTAL))
                    index = -1;
                if (index >= 0) {
                    var step = walk.toward(p, Vec3.atBottomCenterOf(trail.get(index)), index == 0 ? 0.4 : 1.1);
                    if (step != NetherWalk.Result.WALKING || ++legTicks >= 160) {
                        walk.stop(p);
                        legTicks = 0;
                        index--;
                    }
                } else {
                    walk.stop(p);
                    phase = Phase.IN;
                }
            }
            case IN -> child = new PortalTrip(tasks, false).escape().prefer(gate);
        }
        return Outcome.RUNNING;
    }

    /** Only request missing parts from witnessed settlement deposits. The portal skill handles
     * making a pick, casting and harvesting obsidian, working gravel and building the frame. */
    private Skill supplies(EntityPlayerMPFake p) {
        var kit = SchematicSupply.held(p);
        var need = new HashMap<String, Integer>();
        int obsidian = PortalFrame.OBSIDIAN - kit.getOrDefault("obsidian", 0);
        if (obsidian > 0) {
            need.put("obsidian", obsidian);
            if (!kit.containsKey("water_bucket") && !kit.containsKey("bucket")) {
                need.put("water_bucket", 1);
                need.put("bucket", 1);
                int iron = kit.containsKey("flint_and_steel") ? 3 : 4;
                need.put("iron_ingot", iron - kit.getOrDefault("iron_ingot", 0));
            }
            if (!FieldKit.diamondPick(p)) {
                need.put("diamond", 3 - kit.getOrDefault("diamond", 0));
                need.put("stick", 2 - kit.getOrDefault("stick", 0));
            }
        }
        if (!kit.containsKey("flint_and_steel")) {
            if (!kit.containsKey("iron_ingot")) need.putIfAbsent("iron_ingot", 1);
            if (!kit.containsKey("flint")) need.put("flint", 1);
        }
        int support = kit.getOrDefault("cobblestone", 0) + kit.getOrDefault("cobbled_deepslate", 0)
                + kit.getOrDefault("dirt", 0);
        need.put("cobblestone", PortalFrame.FILLER - support);
        need.values().removeIf(n -> n <= 0);
        // A bank trip takes one kind of item. Revisit the same chest for a different
        // ingredient only after the preceding withdrawal reduced the actual shortage.
        int shortfall = need.values().stream().mapToInt(Integer::intValue).sum();
        if (shortfall < missing) banks.clear();
        missing = shortfall;
        return need.isEmpty() ? null : tasks.furnishings.withdraw(agent, p, tasks, banks, new StockRun.Need(0, 0, need));
    }

    private Outcome finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (phase == Phase.PREPARE) return Outcome.RUNNING;
        if (result == Outcome.FAILED) {
            if (phase == Phase.BUILD && done instanceof NetherPortal portal && portal.shortage() != null
                    && commissioned.add(portal.shortage()) && Farm.ready(p)) {
                // Commission each missing component only once. Revisit the actual surveyed location
                // and perform a fresh scan after the mine trip in case the source has changed.
                workshop = p.blockPosition().immutable();
                var need = portal.shortage();
                child = new Procure(tasks, agent, need.item(), need.total(), new MineTrail(), null);
                phase = Phase.REKIT;
                return Outcome.RUNNING;
            }
            if (phase == Phase.OUT && !built && done instanceof PortalTrip portal && portal.missing()) {
                phase = Phase.PREPARE;
                return Outcome.RUNNING;
            }
            if (p.level().dimension() == Level.NETHER && retries++ < 2) {
                phase = Phase.IN;
                return Outcome.RUNNING;
            }
            return fail(done.detail());
        }
        if (phase == Phase.REKIT && workshop.distSqr(p.blockPosition()) > 4) {
            phase = Phase.REJOIN;
            child = new Walk(workshop, 1.5).timberReturn(p.blockPosition(), tasks.claims());
        } else if (phase == Phase.REKIT || phase == Phase.REJOIN) {
            phase = Phase.BUILD;
            child = new NetherPortal(tasks, p).returningTo(departure);
        } else if (phase == Phase.BUILD) {
            built = true;
            phase = Phase.OUT;
        } else if (phase == Phase.OUT) {
            gate = ((PortalTrip) done).landingGate();
            walk.mark(p);
            search = new QuartzSearch(tasks.claims(), walk, material);
            phase = Phase.SEARCH;
        } else {
            int brought = count(p) - start;
            if (p.level().dimension() != Level.OVERWORLD || brought <= 0)
                return fail(reason == null ? "no " + item() + " returned" : reason);
            detail = "brought back " + brought + " " + item();
            Olympus.LOG.info("event=schematic_quartz agent={} returned={} wanted={} ticks={} builtPortal={} item={}",
                    agent.alias(), brought, wanted, ticks, built, item());
            return Outcome.SUCCESS;
        }
        return Outcome.RUNNING;
    }

    private Outcome home(EntityPlayerMPFake p, String why) {
        reason = why;
        search.stop(p);
        trail = List.copyOf(walk.trail());
        index = trail.size() - 1;
        phase = Phase.RETURN;
        detail = "retracing the Nether route to the portal";
        return Outcome.RUNNING;
    }

    private Outcome fail(String why) { detail = why; return Outcome.FAILED; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null) return child.yieldForRetreat(p);
        if (phase == Phase.SEARCH) {
            search.stop(p);
            recall();
        }
        walk.stop(p);
        return true;
    }
    @Override public String detail() {
        return child != null ? item() + " · " + child.detail() : phase == Phase.SEARCH ? search.detail() : detail;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        if (search != null) search.stop(p);
        walk.stop(p);
    }
}
