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
    private final Map<Agent, Integer> slots = new HashMap<>();
    private final Map<UUID, LinkedHashMap<Point, Long>> avoid = new HashMap<>();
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
        // One player per tick, one entrance candidate and four first-hit rays. No head movement.
        var direction = CARDINAL[pass % 4];
        int distance = pass / 4 % 4;
        remember(sight.mouth(player.blockPosition().relative(direction, distance * 2), direction));
        for (int i = 0; i < 4; i++) remember(sight.face(i * 90 + pass % 6 * 15, pass / 6 % 2 == 0 ? 5 : 18));
        book.flush(player.level().getGameTime());
    }

    private void remember(Report report) {
        if (report != null && book.record(report) && report.kind() == Kind.CAVE)
            Olympus.LOG.info("event=cave_report agent={} entrance={}", report.witness(), block(report.target()).toShortString());
    }

    private boolean allowed(ServerPlayer p, Report report) {
        for (var pos : List.of(block(report.approach()), block(report.target()))) {
            if (!p.level().getWorldBorder().isWithinBounds(pos) || Protection.blocked(p.level(), pos)
                    || Protection.blocked(p.level(), pos.below()) || Protection.blocked(p.level(), pos.above())
                    || claims != null && (claims.inYard(pos) || claims.building(pos) || claims.building(pos.below())))
                return false;
        }
        return true;
    }

    private Report nearest(ServerPlayer p, Kind kind, boolean travel) {
        long now = p.level().getGameTime();
        var skipped = avoid.get(p.getUUID());
        return book.nearest(p.level().dimension().identifier().toString(), point(p.blockPosition()), now, kind,
                r -> (!travel || !incoming.containsKey(r.approach()) && (skipped == null
                        || skipped.getOrDefault(r.target(), 0L) <= now)) && allowed(p, r));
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
        return visit(p, tasks, null, report);
    }

    Civilization.Decision prospect(EntityPlayerMPFake p, Tasks tasks, MineTrail trail, int stage, int failures) {
        if (trail.active() || p.getBlockY() < 48) return null;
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
        if (!safe(p)) return null;
        if (failures == 0) {
            var ledge = tasks.claims().vision.ledge(p, tasks.claims());
            if (ledge != null) return new Civilization.Decision(new Civilization.Goal("Collect exposed ore",
                    List.of("Walk to the ledge", "Verify the ore and collect it"), 0, ledge.detail(), ""), ledge);
        }
        var priorities = stage == 3 ? List.of(Kind.CAVE, Kind.ROCK)
                : stage == 5 && p.getInventory().countItem(Items.COAL) == 0 ? List.of(Kind.IRON, Kind.CAVE, Kind.COAL, Kind.ROCK)
                : stage == 5 ? List.of(Kind.IRON, Kind.CAVE, Kind.ROCK)
                : List.of(Kind.DIAMOND, Kind.CAVE, Kind.IRON, Kind.ROCK);
        for (var kind : priorities) {
            var report = nearest(p, kind, true);
            if (report != null) return visit(p, tasks, trail, report);
        }
        // Inspect a bounded sector before moving. Do not cut through turf to start a shaft.
        return new Civilization.Decision(new Civilization.Goal("Look for a cave entrance",
                List.of("Inspect exposed rock", "Move to a fresh viewpoint"), failures == 0 ? 0 : 1,
                "No nearby report for this trip", ""), new Search(tasks, priorities));
    }

    private Civilization.Decision visit(EntityPlayerMPFake player, Tasks tasks, MineTrail trail, Report report) {
        var kind = report.kind().name().toLowerCase(java.util.Locale.ROOT);
        String goal = report.kind() == Kind.CAVE ? "Return to a known cave" : "Check a reported " + kind;
        return new Civilization.Decision(new Civilization.Goal(goal,
                List.of("Walk to the observation point", "Verify the report", "Use the confirmed site"),
                0, block(report.target()).toShortString(), ""), new Visit(tasks, trail, report, player.getUUID()));
    }

    private final class Search extends JobSteps {
        private final Tasks tasks;
        private final List<Kind> wanted;
        private int sample;
        Search(Tasks tasks, List<Kind> wanted) { this.tasks = tasks; this.wanted = wanted; }
        @Override String name() { return sample < 40 ? "looking for a cave" : "seeking another viewpoint"; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (sample < 40) {
                if (!safe(p)) { fail("unsafe vantage"); return Outcome.FAILED; }
                var sight = new LandmarkSight(p, tasks.claims());
                var direction = CARDINAL[sample % 4];
                remember(sight.mouth(p.blockPosition().relative(direction, sample / 4), direction));
                for (int i = 0; i < 3; i++) remember(sight.face((sample * 3 + i) * 3, sample % 2 == 0 ? 5 : 15));
                remember(sight.face(sample * 9, sample % 2 == 0 ? 28 : 45));
                sample++;
                if (sample % 10 == 0) book.flush(p.level().getGameTime());
                return Outcome.RUNNING;
            }
            return super.tick(p);
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (sample++ != 40) return null;
            for (var kind : wanted) if (nearest(p, kind, true) != null) return null;
            return new Relocate(tasks.claims(), tasks.claims().prospect(p));
        }
    }

    private final class Visit extends JobSteps {
        private final Tasks tasks;
        private final MineTrail trail;
        private final Report report;
        private final UUID owner;
        private int stage;
        Visit(Tasks tasks, MineTrail trail, Report report, UUID owner) {
            this.tasks = tasks;
            this.trail = trail;
            this.report = report;
            this.owner = owner;
        }
        @Override String name() { return "checking reported " + report.kind().name().toLowerCase(java.util.Locale.ROOT); }
        @Override Skill next(EntityPlayerMPFake p) {
            if (!owner.equals(p.getUUID()) || !safe(p) || !allowed(p, report)
                    || !report.fresh(p.level().getGameTime())) return fail("report unavailable");
            var from = block(report.approach());
            var target = block(report.target());
            if (stage == 0) {
                if (incoming.putIfAbsent(report.approach(), owner) != null) return fail("site already being checked");
                stage = 1;
                return new Walk(from, 0.29).surfaceTrip(p.blockPosition());
            }
            if (stage == 1) {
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
                if (report.kind() == Kind.CAVE) {
                    trail.record(from);
                    trail.departure(p.getInventory().countItem(Items.DIAMOND));
                    return new Walk(target, 0.32, true);
                }
            }
            if (stage++ == 2) {
                if (report.kind() == Kind.CAVE && !target.equals(p.blockPosition())) return fail("missed entrance");
                return new Prospect(tasks, LandmarkSight.heading(report), false, trail, Prospect.Goal.DIAMOND);
            }
            return null;
        }
        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            incoming.remove(report.approach(), owner);
            var deferred = avoid.computeIfAbsent(owner, ignored -> new LinkedHashMap<>());
            deferred.put(report.target(), p.level().getGameTime() + (done() ? 1200 : 600));
            while (deferred.size() > 24) deferred.pollFirstEntry();
        }
    }

    @Override public void close() { book.close(); }
}
