package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NetherPortal.Aim;
import dev.olympus.server.PortalKit.Errand;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reach the Nether from an ordinary pack. Use a lit portal in view, else walk back to one the crew remembers, else
 * make one: craft the kit, search on foot for water, gravel and a lava pool, carry ten obsidian home and build there.
 * Every part is an existing survival job. This only looks at the pack and the view, and chooses the next one.
 */
final class NetherJourney extends JobSteps {
    private static final int STOPS = 56, SPACING = 48, REMEMBERED = 400, POOLS = 256;
    /** Searching costs daylight and food. The kit's own mining has its own limits. */
    private static final int SEARCH_TICKS = 20 * 60 * 25;

    private final Tasks tasks;
    private final Agent agent;
    private final boolean cross;
    private final PortalCourt court;
    private final List<TrekPlan.Spot> stands;
    private final MineTrail trail = new MineTrail();
    private final List<Vista.Sighting> seen = new ArrayList<>();
    private final List<BlockPos> refused = new ArrayList<>();
    private final Set<PortalBook.Spot> gone = new HashSet<>();
    private Skill child;
    private BlockPos base, looked, shift;
    private PortalBook.Spot known;
    private Vista.Sighting target;
    private boolean look, direct, close, home, built;
    private int steps, kits, stop, searching, sites, troubles, repeats, carried;
    private String activity = "getting ready for the Nether";
    private int stage;

    /** @param cross walk through at the end; otherwise a lit portal is enough */
    NetherJourney(Tasks tasks, Agent agent, boolean cross) { this(tasks, agent, cross, null); }

    /** Build beside a finished house. The search still starts from wherever the worker is. */
    NetherJourney(Tasks tasks, Agent agent, boolean cross, PortalCourt court) {
        this.tasks = tasks;
        this.agent = agent;
        this.cross = cross;
        this.court = court;
        stands = court == null ? List.of() : court.stands();
        look = cross;
        direct = court == null;
    }

    /** Bring the obsidian to this place, where the player who asked is standing. */
    NetherJourney near(BlockPos place) {
        base = place.immutable();
        return this;
    }

    boolean crossing() { return cross; }

    @Override String name() { return activity; }
    @Override public String skillName() { return cross ? "nether" : "nether_portal"; }
    @Override public int step() { return stage; }

    /** The kit is made around a bench, a furnace or a mine. Everything after it can start again from a new spot. */
    @Override public boolean canResumeAway() { return !(child instanceof Procure); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (child instanceof Trek || child instanceof Vista) searching++;
        return super.tick(p);
    }

    private Skill run(String what, int stage, Skill skill) {
        activity = what;
        this.stage = stage;
        return child = skill;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        child = null;
        if (p.level().dimension() == Level.NETHER) {
            activity = "in the Nether";
            return cross ? null : fail("build portals from the Overworld");
        }
        if (p.level().dimension() != Level.OVERWORLD) return fail("start from the Overworld");
        if (base == null) base = p.blockPosition().immutable();
        if (++steps > 240) return fail("took too many steps");
        if (built && !cross) {
            activity = "finished the Nether portal";
            return null;
        }
        if (look) {
            look = false;
            // Piglins leave anyone in a piece of gold alone. Worn only if it is already in the pack.
            if (NetherSafety.carriesGold(p)) NetherSafety.wearGold(p);
            return run("looking for a portal", 0, new PortalTrip(tasks, true));
        }
        if (shift != null) {
            var to = shift;
            shift = null;
            return run("looking for level ground", 1, Trek.toward(to, 2.5));
        }
        if (cross) {
            known = Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, REMEMBERED, spot -> !gone.contains(spot));
            if (known != null) return run("walking to the portal", 0, known.close()
                    ? Trek.to(LandmarkSight.block(known.front()), 2) : Trek.toward(LandmarkSight.block(known.at()), 8));
            if (built) return fail("built a portal but could not walk into it");
        }
        return prepare(p);
    }

    private Skill prepare(EntityPlayerMPFake p) {
        var pack = MenuActions.inventory(p);
        var kit = PortalKit.missing(pack, FieldKit.diamondPick(p));
        if (!kit.isEmpty()) {
            if (++kits > 3) return fail("could not get " + PortalKit.describe(kit));
            return run("getting " + PortalKit.describe(kit), 0, new Procure(tasks, agent, kit, trail, this::mine));
        }
        if (direct && !far(p, base, 12)) {
            // Everything may already be in view of this spot. The builder finds that out in a second.
            direct = false;
            return run("checking this spot for a portal", 1, new NetherPortal(tasks, p));
        }
        var left = PortalKit.errands(pack);
        return left.isEmpty() ? construct(p) : errand(p, left);
    }

    private Skill mine(String id, Agent worker, EntityPlayerMPFake p, int count) {
        return id.equals("diamonds") ? new DiamondOrder(tasks, worker, Math.clamp(count, 1, DiamondOrder.MAX)) : null;
    }

    private Skill construct(EntityPlayerMPFake p) {
        if (court != null) {
            // One stand per try: walk there, look for level ground, and move to the next if there is none.
            if (!home) {
                home = true;
                var stand = stands.get(sites);
                return run("carrying the obsidian to the house", 1,
                        Trek.toward(BlockPos.containing(stand.x(), p.getY(), stand.z()), 2.5));
            }
            return run("building the portal beside the house", 1, new NetherPortal(tasks, p).beside(court));
        }
        if (!home && far(p, base, 12)) {
            home = true;
            return run("carrying the obsidian home", 1, Trek.to(base, 2.5));
        }
        return run("building the portal", 1, new NetherPortal(tasks, p));
    }

    private static boolean far(EntityPlayerMPFake p, BlockPos to, double blocks) {
        return Math.hypot(p.getX() - to.getX() - 0.5, p.getZ() - to.getZ() - 0.5) > blocks;
    }

    // ---- Errands ----

    private Skill errand(EntityPlayerMPFake p, Set<Errand> left) {
        if (target != null && !wanted(target.kind(), left)) target = null;
        if (target == null) target = choose(p, left);
        if (target != null) return visit(p);
        if (looked == null || looked.distSqr(p.blockPosition()) > 100) {
            looked = p.blockPosition().immutable();
            return run("searching for " + PortalKit.describe(left), 1, new Vista(tasks));
        }
        // A pool someone saw earlier beats walking blind. It needs a full bucket first.
        if (left.contains(Errand.OBSIDIAN) && !left.contains(Errand.WATER)) {
            var pool = Portals.nearest(tasks.portals, p, PortalBook.Kind.LAVA, POOLS, spot -> !gone.contains(spot)
                    && !refused(LandmarkSight.block(spot.at())));
            if (pool != null) {
                gone.add(pool);
                target = new Vista.Sighting(Vista.Kind.LAVA, LandmarkSight.block(pool.at()));
                return visit(p);
            }
        }
        if (searching > SEARCH_TICKS || stop >= STOPS)
            return fail("searched " + stop + " places around here without finding " + PortalKit.describe(left));
        int quarter = Math.floorMod(agent.slot().hashCode(), 4);
        var place = TrekPlan.stop(new TrekPlan.Spot(base.getX(), base.getZ()), stop++, SPACING, quarter);
        return run("searching for " + PortalKit.describe(left), 1,
                Trek.toward(BlockPos.containing(place.x(), p.getY(), place.z()), 10));
    }

    private static boolean wanted(Vista.Kind kind, Set<Errand> left) {
        return switch (kind) {
            case WATER -> left.contains(Errand.WATER);
            case GRAVEL -> left.contains(Errand.FLINT);
            case OBSIDIAN -> left.contains(Errand.OBSIDIAN);
            case LAVA -> left.contains(Errand.OBSIDIAN) && !left.contains(Errand.WATER);
            case PORTAL -> false;
        };
    }

    private boolean refused(BlockPos at) { return refused.stream().anyMatch(pos -> pos.distSqr(at) < 64); }

    private Vista.Sighting choose(EntityPlayerMPFake p, Set<Errand> left) {
        return seen.stream().filter(s -> wanted(s.kind(), left) && !refused(s.at()))
                .min(java.util.Comparator.comparingDouble(s -> s.at().distSqr(p.blockPosition()))).orElse(null);
    }

    private Skill visit(EntityPlayerMPFake p) {
        String what = target.kind().name().toLowerCase(java.util.Locale.ROOT);
        // Stand level with the surface, a few blocks short of it: close enough to see it from above, never on the rim.
        if (!close && far(p, target.at(), 6)) return run("walking to " + what, 1, Trek.to(target.at().above(), 4.5));
        close = false;
        carried = p.getInventory().countItem(Items.OBSIDIAN);
        return switch (target.kind()) {
            case WATER -> run("filling the bucket", 1, new FillBucket(tasks.claims()));
            case GRAVEL -> run("getting flint", 1, new NetherPortal(tasks, p, Aim.LIGHTER));
            default -> run("getting obsidian", 1, new NetherPortal(tasks, p, Aim.OBSIDIAN));
        };
    }

    private void abandon() {
        if (target != null) {
            var at = target.at();
            refused.add(at);
            seen.removeIf(s -> s.at().distSqr(at) < 64);
        }
        target = null;
        close = false;
    }

    // ---- Results ----

    @Override void completed(EntityPlayerMPFake p, Skill done) {
        child = null;
        if (done instanceof Vista vista) {
            for (var sighting : vista.found()) if (!refused(sighting.at())) seen.add(sighting);
            while (seen.size() > 96) seen.removeFirst();
        } else if (done instanceof Trek) {
            if (known != null) look = true;
            else if (target != null) close = true;
        } else if (done instanceof FillBucket) {
            target = null;
        } else if (done instanceof NetherPortal) {
            // An errand has a target. Without one the whole portal was built and lit.
            built = target == null;
            if (built && court != null) tasks.portals.built(court);
            look = built && cross;
            target = null;
            stage = built ? 2 : 1;
        }
    }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        child = null;
        Olympus.LOG.info("event=nether_journey agent={} at={} step={} detail={}", agent.alias(),
                p.blockPosition().toShortString(), activity, failed.detail());
        if (failed instanceof PortalTrip trip) {
            if (known != null) {
                // Seen by someone once, not there now.
                gone.add(known);
                if (trip.unseen() && known.close()) tasks.portals.forget(known);
                known = null;
                return true;
            }
            // Nothing in view: remember, or make one.
            if (trip.unseen()) return true;
            look = ++troubles <= 2;
            return look;
        }
        if (failed instanceof Trek) {
            if (known != null) {
                gone.add(known);
                known = null;
            } else if (target != null) abandon();
            // An unreachable search stop is skipped. A failed walk home is judged where the portal is started.
            return true;
        }
        if (failed instanceof FillBucket) {
            abandon();
            return true;
        }
        if (failed instanceof NetherPortal portal) return recover(p, portal);
        return false;
    }

    private boolean recover(EntityPlayerMPFake p, NetherPortal portal) {
        boolean gathering = target != null;
        switch (portal.need()) {
            case SITE -> {
                if (court != null) {
                    home = false;
                    return ++sites < stands.size();
                }
                if (++sites > 6) return false;
                // Circle outward from where the work began and look for level ground again.
                var place = TrekPlan.stop(new TrekPlan.Spot(base.getX(), base.getZ()), sites - 1, 12, 0);
                home = true;
                shift = BlockPos.containing(place.x(), p.getY(), place.z());
                return true;
            }
            case NONE -> {
                abandon();
                return ++troubles <= 2;
            }
            default -> {
                // A cast rarely covers ten sources. The same pool is good for another as long as it keeps paying.
                boolean paid = p.getInventory().countItem(Items.OBSIDIAN) > carried;
                if (gathering && !paid) abandon();
                return gathering || ++repeats <= 4;
            }
        }
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        child = null;
    }
}
