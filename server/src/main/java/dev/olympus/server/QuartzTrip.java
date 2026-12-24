package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/**
 * One round trip for the raw materials of the Nether, a handful or a full pack of several kinds. A builder keeps its
 * placement reserved through the round trip. Only a returned load counts.
 */
final class QuartzTrip implements Skill {
    private enum Phase { KIT, OUT, VIEW, WALK, PREPARE, BUILD, REKIT, REJOIN, SEARCH, RETURN, IN, BACK }
    /** How far the crew walks to a portal somebody remembers before it builds another one. */
    static final int REMEMBERED = 400;
    /** Steps of getting ready, and what a new stone pickaxe lasts. */
    private static final int KITS = 8, STONE = 131;
    private final Tasks tasks;
    private final Agent agent;
    private final Map<NetherMaterial, Integer> wanted;
    private final Map<String, Integer> load;
    private final Map<NetherMaterial, Integer> start = new EnumMap<>(NetherMaterial.class);
    private final NetherWalk walk = new NetherWalk();
    private final NetherGuard guard = new NetherGuard();
    private final HashSet<BlockPos> banks = new HashSet<>();
    private final HashSet<SupplyPortal.Shortage> commissioned = new HashSet<>();
    private final HashSet<PortalBook.Spot> gone = new HashSet<>();
    private final BlockPos departure;
    private BlockPos workshop;
    private PortalBook.Spot known;
    private int missing;
    private Phase phase = Phase.KIT;
    private Skill child;
    private NetherHarvest search;
    private BlockPos gate;
    private int ticks, returns, retries, crossings, kits, uneasy;
    private boolean built, recalled, lost, viewed;
    private String detail = "checking for a portal";
    private String reason;

    QuartzTrip(Tasks tasks, Agent agent, EntityPlayerMPFake p, int due, NetherMaterial material) {
        this(tasks, agent, p, Map.of(material.id, Math.clamp(due - SchematicSupply.held(p).getOrDefault(material.id, 0), 1, 64)));
    }

    /** @param load how many more of each material to bring than the traveller carries now */
    QuartzTrip(Tasks tasks, Agent agent, EntityPlayerMPFake p, Map<String, Integer> load) {
        if (load.isEmpty() || load.values().stream().anyMatch(n -> n < 1)) throw new IllegalArgumentException("A trip needs a load");
        this.tasks = tasks;
        this.agent = agent;
        // Taken up again on the far side after a restart: nobody remembers where from.
        departure = p.level().dimension() == Level.OVERWORLD ? p.blockPosition().immutable() : null;
        this.load = Map.copyOf(load);
        wanted = new EnumMap<>(NetherMaterial.class);
        for (var e : load.entrySet()) wanted.put(java.util.Objects.requireNonNull(NetherMaterial.source(e.getKey()), e.getKey()), e.getValue());
        for (var material : wanted.keySet()) start.put(material, p.getInventory().countItem(material.drop));
    }

    /** The material this trip is mostly about. */
    String item() {
        return wanted.entrySet().stream().max(java.util.Comparator.comparingLong(e -> (long) e.getValue() * HaulPlan.pace(e.getKey().id))).orElseThrow().getKey().id;
    }

    /** What the traveller was sent for. The site counts on it until the trip ends. */
    Map<String, Integer> load() { return load; }

    private int brought(EntityPlayerMPFake p, NetherMaterial material) {
        return Math.max(0, p.getInventory().countItem(material.drop) - start.get(material));
    }

    private int brought(EntityPlayerMPFake p) { return wanted.keySet().stream().mapToInt(m -> brought(p, m)).sum(); }

    private String describe(EntityPlayerMPFake p) {
        return String.join(", ", wanted.keySet().stream().map(m -> brought(p, m) + " " + m.id.replace('_', ' ')).toList());
    }

    @Override public boolean crossed(EntityPlayerMPFake p) { return child != null && child.crossed(p); }

    void recall() { recalled = true; }

    boolean surveyed() { return search != null; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        // Whoever asked for it: nobody sets out for what is left alone.
        if (ticks++ == 0 && load.keySet().stream().anyMatch(item -> !HaulPlan.fetched(item))) return fail(HaulPlan.LEFT);
        if (child != null) {
            // On the way out of there nobody else looks after the body either.
            if (p.level().dimension() == Level.NETHER && guard.tick(p, () -> child.yieldForRetreat(p))) return Outcome.RUNNING;
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            var done = child;
            child = null;
            done.stop(p);
            return finished(p, done, result);
        }
        switch (phase) {
            case KIT -> {
                child = p.level().dimension() == Level.OVERWORLD && p.onGround() && kits < KITS ? kit(p) : null;
                if (child == null && (p.onGround() || ++kits > 40)) phase = Phase.OUT;
            }
            case OUT -> {
                // Taken up again after a restart on the far side. The way back is what the crew remembers.
                if (p.level().dimension() == Level.NETHER) {
                    if (!p.onGround()) return Outcome.RUNNING;
                    var spot = Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, REMEMBERED, s -> true);
                    gate = spot == null ? null : LandmarkSight.block(spot.at());
                    return arrive(p);
                }
                String need = unready(p);
                if (need != null) return fail(need);
                if (!NetherSafety.gold(p) && NetherSafety.carriesGold(p) && !NetherSafety.wearGold(p))
                    return fail("could not equip carried gold");
                child = new PortalTrip(tasks, true);
            }
            case WALK -> child = known.close() ? Trek.to(LandmarkSight.block(known.front()), 2).wild(tasks.claims())
                    : Trek.toward(LandmarkSight.block(known.at()), 8).wild(tasks.claims());
            case PREPARE -> {
                if (ticks > 3600) return fail("portal supply run timed out");
                if (!p.onGround()) return Outcome.RUNNING;
                child = supplies(p);
                if (child == null) {
                    phase = Phase.BUILD;
                    child = new SupplyPortal(tasks, p).returningTo(departure);
                }
            }
            case VIEW, BUILD, REKIT, REJOIN -> throw new IllegalStateException("Missing frame job");
            case SEARCH -> {
                // A raised shield or a burning sleeve passes. Only what lasts is a reason to go home.
                uneasy = Farm.ready(p) || search.fighting() ? 0 : uneasy + 1;
                if (recalled || uneasy > 200 || p.isInLiquid() || p.getHealth() <= NetherRules.RETURN_HEALTH
                        || p.getFoodData().getFoodLevel() < 5) return home(p, recalled ? "called back" : "came home hurt or hungry");
                var result = search.tick(p);
                if (result != Outcome.RUNNING) return home(p, search.detail());
            }
            case RETURN -> {
                if (gate != null && p.onGround() && gate.distSqr(p.blockPosition()) <= 9
                        && (gate.getY() == p.getBlockY() || gate.getY() == p.getBlockY() + 1)
                        && Sight.sees(p, gate) && p.level().getBlockState(gate).is(Blocks.NETHER_PORTAL)) {
                    phase = Phase.IN;
                    return Outcome.RUNNING;
                }
                var way = search.back();
                // The passages it dug and the ground it walked, cell by cell. Only what is known to hold.
                if (way.size() > 1 && returns++ < 3) {
                    detail = "retracing the Nether route to the portal";
                    child = new WalkBack(tasks.claims(), way, way.size());
                } else phase = Phase.IN;
            }
            case BACK -> {
                // The portal may stand a good way from the site. The load is of no use to anybody there.
                if (departure == null || p.level().dimension() != Level.OVERWORLD || Math.hypot(p.getX() - departure.getX(), p.getZ() - departure.getZ()) < 20) return delivered(p);
                child = Trek.toward(departure, 8).wild(tasks.claims());
            }
            case IN -> child = crossings++ == 0 ? new PortalTrip(tasks, false).escape().prefer(gate) : new NetherReturn(tasks).escape();
        }
        return Outcome.RUNNING;
    }

    private String unready(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || p.getHealth() <= NetherRules.RETURN_HEALTH || p.getFoodData().getFoodLevel() < 6
                || p.getInventory().getFreeSlot() < 0) return "need health, food and pack space for a Nether trip";
        for (var material : wanted.keySet())
            if (material.needsPick && Excavate.pick(p, material.block.defaultBlockState()) < 0) return "need a pickaxe for " + item();
        return null;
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

    /** Food and pickaxes enough for a long trip, if the stores or the pack have what it takes. Nobody waits for either. */
    private Skill kit(EntityPlayerMPFake p) {
        if (agent == null || HaulPlan.work(load) < HaulPlan.WORK / 6 || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
        while (kits < KITS) {
            int step = kits++;
            var held = SchematicSupply.held(p);
            if (step == 0) {
                if (Provisions.count(p) < 8) for (var ration : MealPolicy.RATIONS) {
                    var visit = fetch(p, ration, 16);
                    if (visit != null) return visit;
                }
                continue;
            }
            // The way there and back on top of what the load itself wears out.
            int lack = 60 + HaulPlan.uses(load) - uses(p);
            if (HaulPlan.uses(load) == 0 || lack <= 0) return null;
            int picks = Math.min(4, Math.ceilDiv(lack, STONE)), sticks = held.getOrDefault("stick", 0);
            if (step <= 2) {
                var visit = fetch(p, "iron_pickaxe", 1);
                if (visit != null) return visit;
            } else if (step == 3 && sticks < 2 * picks) {
                int planks = held.entrySet().stream().filter(e -> e.getKey().endsWith("_planks")).mapToInt(Map.Entry::getValue).max().orElse(0);
                if (planks >= 2) return tasks.craft("sticks", Math.min(planks / 2, Math.ceilDiv(2 * picks - sticks, 4)));
                var visit = fetch(p, "stick", 2 * picks - sticks);
                if (visit != null) return visit;
            } else if (step > 3 && sticks >= 2 && held.getOrDefault("cobblestone", 0) >= 12) return Workshop.craft(tasks, p, p.getDirection(), "stone_pickaxe", 1);
        }
        return null;
    }

    private Skill fetch(EntityPlayerMPFake p, String item, int count) {
        return tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(), new StockRun.Need(0, 0, Map.of(item, count)));
    }

    /** What is left in every pickaxe carried. */
    static int uses(EntityPlayerMPFake p) {
        int left = 0;
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(net.minecraft.tags.ItemTags.PICKAXES)) left += FieldKit.usesLeft(stack);
        return left;
    }

    private Outcome finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (phase == Phase.KIT) return Outcome.RUNNING;
        if (phase == Phase.BACK) return delivered(p);
        if (phase == Phase.PREPARE) return Outcome.RUNNING;
        if (phase == Phase.RETURN) {
            // The way back is broken somewhere. The portal may be in view from here all the same.
            if (result == Outcome.FAILED) phase = Phase.IN;
            return Outcome.RUNNING;
        }
        if (phase == Phase.VIEW) {
            known = remembered(p);
            phase = known == null ? Phase.PREPARE : Phase.WALK;
            if (known == null && ((Vista) done).frame() instanceof BlockPos frame) {
                // Seen from its narrow side nobody can tell whether it burns. Go round to where one can look into it.
                child = Trek.toward(round(p.blockPosition(), frame), 3).wild(tasks.claims());
                phase = Phase.WALK;
            }
            return Outcome.RUNNING;
        }
        if (phase == Phase.WALK) {
            if (result == Outcome.FAILED && known != null) {
                gone.add(known);
                known = null;
            }
            phase = Phase.OUT;
            return Outcome.RUNNING;
        }
        if (result == Outcome.FAILED) {
            if (phase == Phase.BUILD && done instanceof SupplyPortal portal && portal.shortage() != null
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
                if (known != null) {
                    gone.add(known);
                    if (known.close()) tasks.portals.forget(known);
                }
                // The gate of an earlier trip, though it stands a walk away from this site, before ten more obsidian.
                known = remembered(p);
                phase = known == null ? Phase.PREPARE : Phase.WALK;
                if (known == null && agent != null && !viewed) {
                    // One look at the horizon first. A frame is ten obsidian, and one may stand in plain view that nobody wrote down.
                    viewed = true;
                    phase = Phase.VIEW;
                    child = Vista.horizon(tasks);
                }
                return Outcome.RUNNING;
            }
            if (p.level().dimension() == Level.NETHER && retries++ < 3) {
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
            child = new SupplyPortal(tasks, p).returningTo(departure);
        } else if (phase == Phase.BUILD) {
            built = true;
            phase = Phase.OUT;
        } else if (phase == Phase.OUT) {
            gate = ((PortalTrip) done).landingGate();
            return arrive(p);
        } else {
            note(p);
            phase = Phase.BACK;
            return Outcome.RUNNING;
        }
        return Outcome.RUNNING;
    }

    /** Six blocks beside it, about square to the line of sight. */
    private static BlockPos round(BlockPos from, BlockPos frame) {
        int dx = frame.getX() - from.getX(), dz = frame.getZ() - from.getZ();
        // On the side where the viewer stands already, or else on either.
        return Math.abs(dx) >= Math.abs(dz) ? frame.offset(0, 0, dz > 0 ? -6 : 6) : frame.offset(dx > 0 ? -6 : 6, 0, 0);
    }

    private PortalBook.Spot remembered(EntityPlayerMPFake p) {
        return agent == null ? null : Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, REMEMBERED, spot -> !gone.contains(spot));
    }

    /** What came home and what did not, so that nobody sets out again at once for what was not to be found. */
    private void note(EntityPlayerMPFake p) {
        if (search == null || recalled) return;
        var brought = new HashMap<String, Integer>();
        // Hurt, out of time or with a full pack: that says nothing about the place.
        for (var material : wanted.keySet()) if (search.bare() || brought(p, material) > 0) brought.put(material.id, brought(p, material));
        var notes = tasks.portals.notes();
        notes.returned(brought, p.level().getServer().overworld().getGameTime());
        int told = 0;
        for (var e : search.left().entrySet()) if (!e.getValue().ground() && told++ < 64) notes.left(e.getValue().id, LandmarkSight.point(e.getKey()));
        tasks.portals.noted();
    }

    private Outcome delivered(EntityPlayerMPFake p) {
        int brought = brought(p);
        if (p.level().dimension() != Level.OVERWORLD || brought <= 0)
            return fail(reason == null ? "no " + item() + " returned" : reason);
        detail = "brought back " + describe(p);
        Olympus.LOG.info("event=schematic_quartz agent={} returned={} wanted={} ticks={} builtPortal={} item={} load=\"{}\" end=\"{}\"",
                agent == null ? p.getScoreboardName() : agent.alias(), brought, wanted.values().stream().mapToInt(Integer::intValue).sum(),
                ticks, built, item(), describe(p), reason);
        return Outcome.SUCCESS;
    }

    private Outcome arrive(EntityPlayerMPFake p) {
        // A pack that came along half full is not a reason to come home with less than fits.
        int budget = (int) Math.clamp(2 * HaulPlan.work(load), 4800, 16_000);
        var hints = tasks.portals.notes().near(LandmarkSight.point(p.blockPosition()), NetherHarvest.RADIUS,
                item -> wanted.containsKey(NetherMaterial.source(item)));
        search = new NetherHarvest(tasks.claims(), walk, p, wanted, budget).hinted(hints.stream().limit(6).map(LandmarkSight::block).toList());
        for (var hint : hints.subList(0, Math.min(6, hints.size()))) tasks.portals.notes().visited(hint);
        phase = Phase.SEARCH;
        return Outcome.RUNNING;
    }

    private Outcome home(EntityPlayerMPFake p, String why) {
        reason = why;
        search.stop(p);
        phase = Phase.RETURN;
        detail = "retracing the Nether route to the portal";
        Olympus.LOG.info("event=nether_haul agent={} at={} load=\"{}\" cuts={} ticks={} reason=\"{}\"", p.getScoreboardName(),
                p.blockPosition().toShortString(), describe(p), search.broken(), ticks, why);
        return Outcome.RUNNING;
    }

    private Outcome fail(String why) { detail = why; return Outcome.FAILED; }

    /** A meal only pauses the work. Who is called home for good is told so by {@link #recall}. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null) return child.yieldForRetreat(p);
        if (phase == Phase.SEARCH) search.yieldForRetreat(p);
        walk.stop(p);
        return true;
    }
    /** The name under which {@link NetherSafety} leaves a traveller to its own guard. */
    @Override public String skillName() { return "quartz"; }

    /** Over there it goes on from wherever it stands: every step looks for its own way. */
    @Override public boolean displaced(EntityPlayerMPFake p) {
        return p.level().dimension() == Level.NETHER && (phase == Phase.SEARCH || phase == Phase.RETURN || phase == Phase.IN);
    }

    /** Over there it digs and lays its own way out of anything, and stands in tunnels most of the time. */
    @Override public boolean leavesHoles() { return phase == Phase.SEARCH || phase == Phase.RETURN || phase == Phase.IN; }

    @Override public String detail() {
        return child != null ? item() + " · " + child.detail() : phase == Phase.SEARCH ? search.detail() : detail;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        if (search != null) search.stop(p);
        guard.stop(p);
        walk.stop(p);
        if (p.isAlive() || search == null || lost || p.level().dimension() != Level.NETHER) return;
        // Whoever fell there does not send the next one after it at once. The load counts as not found.
        lost = true;
        var none = new HashMap<String, Integer>();
        for (var material : wanted.keySet()) none.put(material.id, 0);
        tasks.portals.notes().returned(none, p.level().getServer().overworld().getGameTime());
        tasks.portals.noted();
        Olympus.LOG.info("event=nether_haul_lost agent={} at={} load=\"{}\"", p.getScoreboardName(), p.blockPosition().toShortString(), describe(p));
    }
}
