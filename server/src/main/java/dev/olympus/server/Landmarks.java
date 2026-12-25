package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.FieldNotes.Point;
import dev.olympus.server.LandmarkBook.Kind;
import dev.olympus.server.LandmarkBook.Report;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.olympus.server.LandmarkSight.block;
import static dev.olympus.server.LandmarkSight.point;

/** Server-thread only. All players can use a report, but each must see and reach it anew. */
final class Landmarks implements AutoCloseable {
    private static final Direction[] CARDINAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private final LandmarkBook book;
    private final MineRoutes routes = new MineRoutes();
    final MiningLanes lanes = new MiningLanes();
    private final Map<Agent, Integer> slots = new HashMap<>();
    private final Map<UUID, LinkedHashMap<Point, Long>> avoid = new HashMap<>();
    private final Map<UUID, LandmarkBook.BlockedApproach> blocked = new HashMap<>();
    private final Map<Point, UUID> incoming = new HashMap<>();
    private Claims claims;

    Landmarks(Path root) { book = new LandmarkBook(root); }

    private static boolean safe(EntityPlayerMPFake player) {
        return player.level() == player.level().getServer().overworld() && player.isAlive() && player.onGround()
                && !player.isInLiquid() && !player.isOnFire() && !player.isPassenger()
                && player.getHealth() > 6 && player.getFoodData().getFoodLevel() > 0
                && Protection.permits(player, player.blockPosition());
    }

    void observe(Agent agent, EntityPlayerMPFake player, Claims claims) {
        int tick = player.level().getServer().getTickCount();
        if (tick % Roster.SLOTS.size() != slots.computeIfAbsent(agent, a -> slots.size()) || !safe(player)
                || !player.getUUID().equals(agent.id())) return;
        this.claims = claims;
        int pass = tick / Roster.SLOTS.size();
        var sight = new LandmarkSight(player, claims);
        // One player per tick. Check the four adjacent lips while walking past a
        // narrow opening, plus one more distant candidate and four first-hit rays.
        for (var dir : CARDINAL) remember(sight.mouth(player.blockPosition(), dir));
        var direction = CARDINAL[pass % 4];
        int distance = 1 + pass / 4 % 5;
        remember(sight.mouth(player.blockPosition().relative(direction, distance), direction));
        for (int i = 0; i < 4; i++) remember(sight.face(i * 90 + pass % 6 * 15, pass / 6 % 2 == 0 ? 5 : 18));
        book.flush(player.level().getGameTime());
    }

    private void remember(Report report) {
        // A pit that a crew digs is no cave and no mine.
        if (report != null && claims != null && claims.pits.owns(block(report.target()))) return;
        if (report != null && book.record(report) && report.kind() == Kind.CAVE)
            Olympus.LOG.info("event=cave_report agent={} entrance={}", report.witness(), block(report.target()).toShortString());
    }

    // Only the miner who actually cut and descended the first step can publish it.
    void descended(EntityPlayerMPFake p, BlockPos from) {
        if (!safe(p) || from.getY() < 48 || p.getBlockY() != from.getY() - 1
                || p.blockPosition().distManhattan(from) != 2) return;
        var stair = new Report(Kind.STAIR, point(p.blockPosition()), point(from),
                p.getUUID(), p.level().getGameTime());
        if (book.record(stair))
            Olympus.LOG.info("event=mine_entrance agent={} from={} to={}", p.getScoreboardName(),
                    from.toShortString(), p.blockPosition().toShortString());
    }

    private boolean allowed(ServerPlayer p, Report report) {
        for (var pos : List.of(block(report.approach()), block(report.target()))) {
            if (!p.level().getWorldBorder().isWithinBounds(pos) || Protection.blocked(p.level(), pos)
                    || Protection.blocked(p.level(), pos.below()) || Protection.blocked(p.level(), pos.above())
                    || claims != null && (claims.pits.owns(pos) || claims.inYard(pos) || claims.building(pos) || claims.building(pos.below())))
                return false;
        }
        return switch (report.kind()) {
            case CAVE, IRON, DIAMOND, COAL, ROCK -> !Craters.homeGround(p.level(), block(report.target()));
            // A bench, a furnace and the stairs the crew already has stay in use.
            case BENCH, FURNACE, STAIR -> true;
        };
    }

    private Report nearest(ServerPlayer p, Kind kind, boolean travel) {
        long now = p.level().getGameTime();
        var skipped = avoid.get(p.getUUID());
        return book.nearest(p.level().dimension().identifier().toString(), point(p.blockPosition()), now, kind,
                r -> (!travel || !incoming.containsKey(r.approach()) && (skipped == null
                        || !deferred(skipped, r, now))) && allowed(p, r)
                        // A plain rock report is a proposed stairhead. Repeatedly walking
                        // to one in the town buffer strands a new miner without stone.
                        && (kind != Kind.ROCK || r.approach().y() < 48 || claims == null
                        || !claims.nearSettlement(block(r.approach())) && !claims.nearSettlement(block(r.target()))));
    }

    private static boolean deferred(Map<Point, Long> skipped, Report report, long now) {
        if (skipped.getOrDefault(report.target(), 0L) > now) return true;
        if (report.kind() == Kind.CAVE) for (var e : skipped.entrySet())
            if (e.getValue() > now && block(report.target()).distSqr(block(e.getKey())) < 49) return true;
        return false;
    }

    BlockPos nearestCave(ServerPlayer observer) {
        if (observer == null || !observer.isAlive() || observer.level() != observer.level().getServer().overworld()
                || !observer.level().isInWorldBounds(observer.blockPosition())) return null;
        var report = nearest(observer, Kind.CAVE, false);
        return report == null ? null : block(report.target());
    }

    Civilization.Decision station(EntityPlayerMPFake p, Tasks tasks, Kind kind) {
        if (!safe(p)) return null;
        var report = nearest(p, kind, true);
        if (report == null || block(report.approach()).distSqr(p.blockPosition()) > 24 * 24) return null;
        return visit(p, tasks, null, report, null);
    }

    Civilization.Decision prospect(EntityPlayerMPFake p, Tasks tasks, MineTrail trail, int stage, int failures) {
        if (failures > 0 && p.getBlockY() >= 48) trail.leaveStart(p.blockPosition());
        boolean surface = !trail.active() && p.getBlockY() >= 48;
        boolean ready = safe(p);
        var stuck = blocked.get(p.getUUID());
        boolean local = stuck != null && surface && ready
                && stuck.tryLocal(point(p.blockPosition()), p.level().getGameTime())
                && !tasks.claims().nearSettlement(p.blockPosition()) && !tasks.claims().inYard(p.blockPosition());
        var goal = stage == 3 ? Prospect.Goal.STONE : stage == 5 ? Prospect.Goal.IRON : Prospect.Goal.DIAMOND;
        if (surface && ready) {
            if (failures == 0) {
                var ledge = tasks.claims().vision.ledge(p, tasks.claims(), stage >= 5);
                if (ledge != null) return new Civilization.Decision(new Civilization.Goal("Collect exposed ore",
                        List.of("Walk to the ledge", "Verify the ore and collect it"), 0, ledge.detail(), ""), ledge);
            }
            var survey = new LandmarkSight(p, tasks.claims());
            for (var dir : CARDINAL) remember(survey.mouth(p.blockPosition(), dir));
            if (local) {
                var mouth = nearest(p, Kind.CAVE, true);
                return mouth != null && block(mouth.approach()).distSqr(p.blockPosition()) <= 9
                        ? visit(p, tasks, trail, mouth, goal) : null;
            }
        }
        if (stage >= 5 && ready) {
            routes.report(p, trail);
            if (failures == 0 && !trail.returning()) {
                // Inspect nearby evidence on the way out. Never leave a working
                // descent to chase a report, or queue at a busy mouth over a proven route.
                if (surface) for (var kind : List.of(stage == 5 ? Kind.IRON : Kind.DIAMOND, Kind.CAVE)) {
                    var report = nearest(p, kind, true);
                    if (report != null && block(report.approach()).distSqr(p.blockPosition()) <= 24 * 24)
                        return visit(p, tasks, trail, report, goal);
                }
                var descent = routes.descend(p, tasks.claims(), trail,
                        stage == 5 ? 16 : trail.branchLevel(p.blockPosition()));
                if (descent != null) return new Civilization.Decision(new Civilization.Goal("Reuse a surveyed mine",
                        List.of("Find the shared entrance", "Follow the marked steps", "Start a fresh branch"),
                        trail.active() ? 1 : 0, descent.detail(), ""), descent);
            }
        }
        if (!surface) return null;
        // Work permission and passage are different. Returning a null decision
        // at protected spawn would start another shaft on the exact same tile.
        if (p.level() == p.level().getServer().overworld() && p.isAlive() && p.onGround()
                && !p.isInLiquid() && !p.isOnFire() && !p.isPassenger()
                && p.level().getServer().isUnderSpawnProtection(p.level(), p.blockPosition(), p)) {
            var claims = tasks.claims();
            var trip = claims.vision.patrol(p, p.blockPosition(), claims);
            return new Civilization.Decision(new Civilization.Goal("Find a mine outside spawn",
                    List.of("Walk out of protected ground", "Inspect exposed rock"), 0,
                    "Leaving the protected area", ""),
                    trip != null ? trip : new Relocate(claims, claims.prospect(p)));
        }
        if (!ready) return null;
        var priorities = stage == 3 ? List.of(Kind.CAVE, Kind.STAIR, Kind.ROCK)
                : stage == 5 && p.getInventory().countItem(Items.COAL) == 0 ? List.of(Kind.IRON, Kind.CAVE, Kind.STAIR, Kind.COAL, Kind.ROCK)
                : stage == 5 ? List.of(Kind.IRON, Kind.CAVE, Kind.STAIR, Kind.ROCK)
                : List.of(Kind.DIAMOND, Kind.CAVE, Kind.STAIR, Kind.IRON, Kind.ROCK);
        for (var kind : priorities) {
            var report = nearest(p, kind, true);
            if (report != null && reach(p, report) <= range(kind, stage))
                return visit(p, tasks, trail, report, goal);
            if (kind.entrance()) {
                var busy = nearest(p, kind, false);
                if (busy != null && incoming.containsKey(busy.approach()) && reach(p, busy) <= range(kind, stage)
                        && !avoid.getOrDefault(p.getUUID(), new LinkedHashMap<>()).containsKey(busy.target()))
                    return visit(p, tasks, trail, busy, goal);
            }
        }
        // No worthwhile report: a player digs a staircase down where they stand (Prospect cuts through turf
        // and soil to the rock). Only near the settlement walk out first, so no pits open beside the homes.
        if (tasks.claims().nearSettlement(p.blockPosition()) || failures >= 3)
            return new Civilization.Decision(new Civilization.Goal("Look for a mining site",
                    List.of("Walk away from the homes", "Dig a staircase down"), 0,
                    "No nearby report for this trip", ""), new Relocate(tasks.claims(), tasks.claims().prospect(p)));
        return null;
    }

    private static double reach(EntityPlayerMPFake p, Report report) {
        double dx = report.approach().x() + 0.5 - p.getX(), dz = report.approach().z() + 0.5 - p.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    // Horizontal blocks worth walking for each report on this stage of the mining plan.
    private static int range(Kind kind, int stage) {
        return switch (kind) {
            case DIAMOND -> 96;
            case IRON -> stage == 5 ? 64 : 32;
            case CAVE, STAIR -> stage == 3 ? 32 : 80;
            case COAL -> 32;
            case ROCK -> stage == 3 ? 24 : 16;
            default -> 24;
        };
    }

    private Civilization.Decision visit(EntityPlayerMPFake player, Tasks tasks, MineTrail trail, Report report,
                                        Prospect.Goal objective) {
        var kind = report.kind().name().toLowerCase(java.util.Locale.ROOT);
        String goal = report.kind() == Kind.CAVE ? "Return to a known cave"
                : report.kind() == Kind.STAIR ? "Reuse the mine entrance" : "Check a reported " + kind;
        return new Civilization.Decision(new Civilization.Goal(goal,
                List.of("Walk to the observation point", "Verify the report", "Use the confirmed site"),
                0, block(report.target()).toShortString(), ""), new Visit(tasks, trail, report, player.getUUID(), objective));
    }

    private final class Visit extends JobSteps {
        private final Tasks tasks;
        private final MineTrail trail;
        private final Report report;
        private final UUID owner;
        private final Prospect.Goal objective;
        private int stage;
        private int waiting;
        Visit(Tasks tasks, MineTrail trail, Report report, UUID owner, Prospect.Goal objective) {
            this.tasks = tasks;
            this.trail = trail;
            this.report = report;
            this.owner = owner;
            this.objective = objective;
        }
        @Override String name() { return "checking reported " + report.kind().name().toLowerCase(java.util.Locale.ROOT); }
        @Override boolean reposition(EntityPlayerMPFake p, Walk walk) {
            if (trail != null && stage == 1 && walk.obstructed() && safe(p))
                blocked.put(owner, LandmarkBook.BlockedApproach.miss(blocked.get(owner),
                        point(p.blockPosition()), p.level().getGameTime()));
            return false;
        }
        @Override Skill next(EntityPlayerMPFake p) {
            if (!owner.equals(p.getUUID()) || !safe(p) || !allowed(p, report)
                    || !report.fresh(p.level().getGameTime())) return fail("report unavailable");
            var from = block(report.approach());
            var target = block(report.target());
            if (stage == 0) {
                if (incoming.putIfAbsent(report.approach(), owner) != null) {
                    if (!report.kind().entrance() || ++waiting > 30) return fail("site already being checked");
                    if (waiting == 1 && from.distSqr(p.blockPosition()) > 25)
                        return new Walk(from, 4.25).surfaceTrip(p.blockPosition());
                    return new Skill() {
                        int ticks;
                        @Override public String detail() { return "waiting for the entrance to clear"; }
                        @Override public Outcome tick(EntityPlayerMPFake actor) {
                            return ++ticks < 10 ? Outcome.RUNNING : Outcome.SUCCESS;
                        }
                        @Override public void stop(EntityPlayerMPFake actor) {}
                    };
                }
                stage = 1;
                return new Walk(from, 0.29).surfaceTrip(p.blockPosition());
            }
            if (stage == 1) {
                if (trail != null) blocked.remove(owner);
                if (!new LandmarkSight(p, tasks.claims()).confirms(report)) {
                    book.forget(report);
                    Olympus.LOG.info("event=landmark_stale agent={} type={}", p.getScoreboardName(), report.kind());
                    return fail("report no longer visible or safe");
                }
                Olympus.LOG.info("event=landmark_verified agent={} type={} shared={} at={}", p.getScoreboardName(),
                        report.kind(), !owner.equals(report.witness()), target.toShortString());
                if (trail == null) {
                    stage = 3;
                    return report.kind() == Kind.IRON || report.kind() == Kind.COAL
                            ? ExposedOre.find(p, tasks.claims()) : null;
                }
                stage = 2;
                if (report.kind().entrance()) {
                    trail.record(p, from);
                    trail.departure(p.getInventory().countItem(Items.DIAMOND));
                    return new Walk(target, 0.32, true);
                }
            }
            if (stage++ == 2) {
                if (report.kind().entrance() && !target.equals(p.blockPosition())) return fail("missed entrance");
                incoming.remove(report.approach(), owner);
                var heading = LandmarkSight.heading(report);
                if (report.kind().entrance()) {
                    if (report.kind() == Kind.CAVE) trail.enterRavine(target);
                    var branch = trail.branch(p.blockPosition(), heading);
                    if (branch == null) return fail("no fresh route from this entrance");
                    heading = branch;
                }
                return new Prospect(tasks, heading, false, trail, objective);
            }
            return null;
        }
        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            incoming.remove(report.approach(), owner);
            var deferred = avoid.computeIfAbsent(owner, ignored -> new LinkedHashMap<>());
            // A miner who reached the lip but could not descend needs time to
            // try another bank. Walking around one ravine can itself take 600 ticks.
            int cooldown = done() ? 1200 : report.kind() == Kind.CAVE && stage >= 2 ? 3600 : 600;
            deferred.put(report.target(), p.level().getGameTime() + cooldown);
            while (deferred.size() > 24) deferred.pollFirstEntry();
        }
    }

    @Override public void close() { book.close(); }
}
