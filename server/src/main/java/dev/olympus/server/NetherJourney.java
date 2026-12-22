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
 * make one: craft the kit, search on foot for water and gravel, take obsidian from a lava pool met on the way or dig
 * down to the lava in deep caves, carry ten home and build there.
 * Every part is an existing survival job. This only looks at the pack and the view, and chooses the next one.
 */
final class NetherJourney extends JobSteps {
    private static final int STOPS = 56, SPACING = 48, REMEMBERED = 400, POOLS = 256;
    /** Searching costs daylight and food. The kit's own mining has its own limits. */
    private static final int SEARCH_TICKS = 20 * 60 * 25;
    /** Rays a tick while walking, against twelve when standing still to look. */
    private static final int GLANCES = 10;

    private final Tasks tasks;
    private final Agent agent;
    private final boolean cross;
    private final PortalCourt court;
    private final List<TrekPlan.Spot> stands;
    private final MineTrail trail = new MineTrail();
    private final List<Vista.Sighting> seen = new ArrayList<>();
    /** Places not worth another try, and how far around them. */
    private record Refusal(BlockPos at, int radius) {}
    private final List<Refusal> refused = new ArrayList<>();
    private final Set<PortalBook.Spot> gone = new HashSet<>();
    private Skill child;
    private BlockPos base, looked, shift, boxed, roofless;
    private PortalBook.Spot known;
    private Vista.Sighting target;
    private PortalFrame.Site frame;
    private boolean given, drink, look, direct, close, home, built, there, salvage;
    private int steps, kits, stop, searching, sites, troubles, repeats, carried, gaze, resumes, moves, climbs, trapped, mines, flints, climbouts, risen, rises;
    private BlockPos rose;
    /** The last thing done may have ended underground. */
    private boolean below = true;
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
        given = true;
        return this;
    }

    boolean crossing() { return cross; }

    @Override String name() { return activity; }
    @Override public String skillName() { return cross ? "nether" : "nether_portal"; }
    @Override public int step() { return stage; }

    /** The kit is made around a bench, a furnace or a mine. Everything after it can start again from a new spot. */
    @Override public boolean canResumeAway() { return !(child instanceof Procure); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (child instanceof Trek trek ? !trek.resting() : child instanceof Vista) searching++;
        var result = super.tick(p);
        if (child instanceof Trek trek && !trek.resting() && result == Outcome.RUNNING && p.onGround()) glance(p);
        return result;
    }

    /** Keep looking on the way. Stops are 48 blocks apart, and on a plain a look from one leaves rings unseen. */
    private void glance(EntityPlayerMPFake p) {
        var sights = new ArrayList<Vista.Sighting>();
        for (int i = 0; i < GLANCES; i++) {
            var look = TrekPlan.gaze(gaze++);
            Vista.look(p, tasks.portals, tasks.claims(), p.getYRot() + look.turn(), look.pitch(), sights);
        }
        for (var sight : sights) {
            note(sight);
            // From a cliff over the sea the water is in reach long before any beach is.
            drink |= sight.kind() == Vista.Kind.WATER && p.getEyePosition().distanceTo(FillBucket.surface(sight.at())) < FillBucket.REACH;
        }
    }

    private void note(Vista.Sighting sight) {
        if (refused(sight.at()) || seen.stream().anyMatch(s -> s.kind() == sight.kind() && s.at().distSqr(sight.at()) < 9)) return;
        seen.add(sight);
        if (seen.size() > 96) seen.removeFirst();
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
        if (climbs < 3 && TreeDescent.stranded(p)) {
            climbs++;
            return run("climbing down from a tree", 0, new TreeDescent(tasks.claims()));
        }
        if (look) {
            look = false;
            // Piglins leave anyone in a piece of gold alone. Worn only if it is already in the pack.
            if (NetherSafety.carriesGold(p)) NetherSafety.wearGold(p);
            return run("looking for a portal", 0, new PortalTrip(tasks, true).patient());
        }
        if (salvage) {
            salvage = false;
            return run("taking the frame down", 1, new NetherPortal(tasks, p, Aim.OBSIDIAN));
        }
        if (shift != null) {
            var to = shift;
            shift = null;
            return run("looking for level ground", 1, Trek.toward(to, 2.5).wild(tasks.claims()));
        }
        if (cross) {
            known = Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, REMEMBERED, spot -> !gone.contains(spot));
            if (known != null) return run("walking to the portal", 0, known.close()
                    ? Trek.to(LandmarkSight.block(known.front()), 2).wild(tasks.claims()) : Trek.toward(LandmarkSight.block(known.at()), 8).wild(tasks.claims()));
            if (built) return fail("built a portal but could not walk into it");
        }
        // Ten obsidian are in the frame, the pack or both. Go back to it before looking for more.
        if (frame != null) {
            if (!there) {
                there = true;
                var front = frame.at(PortalFrame.LOW_U, 1, PortalFrame.LOW_N);
                return run("going back to the frame", 1, Trek.to(new BlockPos(front[0], front[1], front[2]), 4).wild(tasks.claims()));
            }
            return run("finishing the portal", 1, new NetherPortal(tasks, p).resume(frame));
        }
        return prepare(p);
    }

    private Skill prepare(EntityPlayerMPFake p) {
        var pack = MenuActions.inventory(p);
        var kit = PortalKit.missing(pack, FieldKit.diamondPick(p));
        if (!kit.isEmpty()) {
            if (++kits > 6) return fail("could not get " + PortalKit.describe(kit));
            return run("getting " + PortalKit.describe(kit), 0, new Procure(tasks, agent, kit, trail, this::mine));
        }
        // Left at the bottom of a mine or a cave by whatever came before. Nothing on the surface can be walked to from there.
        // A walk that simply went downhill and under an overhang is no reason to dig back up the mountain.
        if (below && climbouts < 3 && p.level().dimension() == Level.OVERWORLD && ClimbOut.needed(p, base)) {
            climbouts++;
            return run("climbing out", 1, new ClimbOut(tasks, base));
        }
        // Lava and a half-built frame are no work for the dark, with a pack worth losing.
        if ((roofless == null || roofless.distSqr(p.blockPosition()) > 100) && NightHole.wanted(p, tasks.claims()))
            return run("sheltering for the night", 1, new NightHole(tasks.claims()));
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
        // A second mine may have started inside the first one, and its way home ends there.
        // Four tries from one place are enough. Somewhere else the rock is different.
        if (rose != null && rose.distSqr(p.blockPosition()) > 24 * 24 && rises < 16) risen = 0;
        if (risen < 4 && ClimbOut.buried(p, base)) {
            risen++;
            rises++;
            rose = p.blockPosition().immutable();
            return run("climbing out to open ground", 1, new ClimbOut(tasks, base).toGrass());
        }
        if (court != null) {
            // One stand per try: walk there, look for level ground, and move to the next if there is none.
            if (!home) {
                home = true;
                var stand = stands.get(sites);
                return run("carrying the obsidian to the house", 1,
                        Trek.toward(BlockPos.containing(stand.x(), p.getY(), stand.z()), 2.5).wild(tasks.claims()));
            }
            return run("building the portal beside the house", 1, new NetherPortal(tasks, p).beside(court));
        }
        if (!home && far(p, base, 12)) {
            home = true;
            return run("carrying the obsidian home", 1, Trek.to(base, 2.5).wild(tasks.claims()));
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
        // Gravel dug up along the way can be set down and dug again until it gives a flint.
        if (left.contains(Errand.FLINT) && p.getInventory().countItem(Items.GRAVEL) > 0 && ++flints <= 3)
            return run("getting flint", 1, new NetherPortal(tasks, p, Aim.LIGHTER));
        // Walking until a pool turns up on the surface takes days. The lava in deep caves is always there.
        if (left.contains(Errand.OBSIDIAN) && !left.contains(Errand.WATER) && ++mines <= 3)
            return run("mining for obsidian", 1, new LavaMine(tasks, agent));
        // Ten uses finish a portal, but not another mine. Say what is missing instead of wandering through caves with it.
        if (left.contains(Errand.OBSIDIAN) && mines > 0 && !FieldKit.diamondPick(p, 150))
            return fail("have " + p.getInventory().countItem(Items.OBSIDIAN) + " of ten obsidian and need another diamond pickaxe for the rest");
        if (searching > SEARCH_TICKS || stop >= STOPS)
            return fail("searched " + stop + " places around here without finding " + PortalKit.describe(left));
        int quarter = Math.floorMod(agent.slot().hashCode(), 4);
        var place = TrekPlan.stop(new TrekPlan.Spot(base.getX(), base.getZ()), stop++, SPACING, quarter);
        return run("searching for " + PortalKit.describe(left), 1,
                Trek.toward(BlockPos.containing(place.x(), p.getY(), place.z()), 10).wild(tasks.claims()).until(() -> choose(p, left) != null));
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

    private boolean refused(BlockPos at) {
        return refused.stream().anyMatch(r -> r.at().distSqr(at) < r.radius() * r.radius());
    }

    private Vista.Sighting choose(EntityPlayerMPFake p, Set<Errand> left) {
        return seen.stream().filter(s -> wanted(s.kind(), left) && !refused(s.at()))
                .min(java.util.Comparator.comparingDouble(s -> s.at().distSqr(p.blockPosition()))).orElse(null);
    }

    private Skill visit(EntityPlayerMPFake p) {
        drink = false;
        String what = target.kind().name().toLowerCase(java.util.Locale.ROOT);
        // Stand level with the surface, a few blocks short of it: close enough to see it from above, never on the rim.
        if (!close && far(p, target.at(), 6)) return run("walking to " + what, 1, Trek.to(target.at().above(), 4.5).wild(tasks.claims())
                .until(() -> drink && target != null && target.kind() == Vista.Kind.WATER));
        close = false;
        carried = p.getInventory().countItem(Items.OBSIDIAN);
        return switch (target.kind()) {
            case WATER -> run("filling the bucket", 1, new FillBucket(tasks.claims()));
            case GRAVEL -> run("getting flint", 1, new NetherPortal(tasks, p, Aim.LIGHTER));
            default -> run("getting obsidian", 1, new NetherPortal(tasks, p, Aim.OBSIDIAN));
        };
    }

    /** Work that failed says little about the next pool. A walk that failed says a lot about the whole slope. */
    private void abandon(int radius) {
        if (target != null) {
            refused.add(new Refusal(target.at(), radius));
            seen.removeIf(s -> refused(s.at()));
        }
        target = null;
        close = false;
    }

    // ---- Results ----

    @Override void completed(EntityPlayerMPFake p, Skill done) {
        child = null;
        // Started in a treetop. Home is the ground under it.
        if (done instanceof TreeDescent && !given && steps <= 2) base = p.blockPosition().immutable();
        if (done instanceof LavaMine || done instanceof Procure) below = true;
        else if (done instanceof Trek || done instanceof ClimbOut) below = false;
        if (done instanceof LavaMine) looked = null;
        else if (done instanceof Vista vista) {
            for (var sighting : vista.found()) note(sighting);
        } else if (done instanceof Trek) {
            if (known != null) look = true;
            else if (target != null) close = true;
        } else if (done instanceof FillBucket) {
            target = null;
        } else if (done instanceof NetherPortal portal) {
            built = portal.whole();
            frame = null;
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
        if (failed instanceof LavaMine || failed instanceof Procure || failed instanceof Trek) below = true;
        if (failed instanceof TreeDescent || failed instanceof LavaMine || failed instanceof ClimbOut) return true;
        if (failed instanceof NightHole) {
            roofless = p.blockPosition().immutable();
            return true;
        }
        if (failed instanceof Procure && ++moves <= 3) {
            // A slope or a thicket has no room for a bench. Kits are only made where the ground allows it.
            var place = TrekPlan.stop(new TrekPlan.Spot(p.getX(), p.getZ()), moves - 1, 14, 0);
            shift = BlockPos.containing(place.x(), p.getY(), place.z());
            return true;
        }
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
            } else if (target != null) abandon(24);
            if (boxed != null && boxed.distSqr(p.blockPosition()) < 9) {
                // Another direction from the same spot fares no better. The walk's own reason says where it is boxed in.
                if (++trapped >= 5) return false;
            } else trapped = 0;
            boxed = p.blockPosition().immutable();
            // An unreachable search stop is skipped. A failed walk home is judged where the portal is started.
            return true;
        }
        if (failed instanceof FillBucket) {
            abandon(8);
            return true;
        }
        if (failed instanceof NetherPortal portal) return recover(p, portal);
        return false;
    }

    private boolean recover(EntityPlayerMPFake p, NetherPortal portal) {
        boolean gathering = target != null;
        if (portal.begun() != null) {
            frame = portal.begun();
            there = false;
            if (++resumes <= 3) return true;
            // Something keeps spoiling this spot. Take the obsidian and start somewhere else.
            frame = null;
            salvage = true;
            resumes = 0;
            return elsewhere(p);
        }
        switch (portal.need()) {
            case SITE -> { return elsewhere(p); }
            case NONE -> {
                abandon(8);
                return ++troubles <= 2;
            }
            default -> {
                // A cast rarely covers ten sources. The same pool is good for another as long as it keeps paying.
                boolean paid = p.getInventory().countItem(Items.OBSIDIAN) > carried;
                if (gathering && !paid) abandon(8);
                return gathering || ++repeats <= 4;
            }
        }
    }

    /** Try another spot: the next one beside the house, or circle outward from where the work began. */
    private boolean elsewhere(EntityPlayerMPFake p) {
        if (court != null) {
            home = false;
            return ++sites < stands.size();
        }
        // Close by first, then farther out: in the mountains there may be no level spot near home, and ten obsidian took days.
        if (++sites > 14) return false;
        var place = TrekPlan.stop(new TrekPlan.Spot(base.getX(), base.getZ()), sites <= 6 ? sites - 1 : sites - 7, sites <= 6 ? 12 : 28, 0);
        home = true;
        shift = BlockPos.containing(place.x(), p.getY(), place.z());
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        child = null;
    }
}
