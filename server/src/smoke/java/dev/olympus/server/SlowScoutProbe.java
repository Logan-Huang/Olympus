package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** A straight outbound rescue followed by a natural slope replan. The separate switchback
 * diagnostic still requires slow alternating rescues. Both courses are fixed before spawn. */
public final class SlowScoutProbe implements SiteLab {
    private static final boolean SWITCHBACK = switch (System.getProperty("olympus.test.labCase", "")) {
        case "", "straight" -> false;
        case "switchback" -> true;
        default -> throw new IllegalArgumentException("Expected straight or switchback");
    };
    private static final BlockPos A = new BlockPos(240, 64, 240), B = A.south(6), HOME = A.north(SWITCHBACK ? 68 : 109);
    private static final int END = 42, LIMIT = SWITCHBACK ? 14_000 : 2_000;
    private static final String LOG = "spruce_log";
    private static final boolean TRACKED = Arrays.stream(MaterialTrip.class.getDeclaredFields())
            .anyMatch(f -> f.getName().equals("pockets"));
    private final UUID job = UUID.randomUUID();
    private Agent scout;
    private Tasks tasks;
    private MaterialTrip trip;
    private Walk prior, suspended;
    private HoleExit rescue;
    private Object guard;
    private BlockPos thirdFrom, thirdGoal;
    private int thirdRange;
    private Vec3 previous;
    private BlockPos direction, lastHole, gate;
    private int slice = SWITCHBACK ? -END - 1 : -111;
    private int staged, started, walks, changes, escapes, flat, best, lastStart, turned;
    private int mouth = 4;
    private boolean opened;

    @Override public int limit() { return LIMIT + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            check(level.getSeed() == 20261217L && tasks.activeCount() == 0, "Expected a fresh disposable SiteLab");
            check(SWITCHBACK || TRACKED, "Straight course requires the combined ScoutPockets implementation");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            server.tickRateManager().setTickRate(100);
            // Take a resident whose first free search is already south. No prior reports or reservations.
            scout = Roster.SLOTS.stream().map(n -> new Agent(n, n)).filter(a ->
                    tasks.claims().vision.forage.freeHeading(LOG, a.id().hashCode() ^ LOG.hashCode(), 0)
                            == Direction.SOUTH.get2DDataValue()).findFirst().orElseThrow();
        }
        int last = SWITCHBACK ? END + 1 : 60;
        if (slice <= last) {
            if (SWITCHBACK) course(level, slice++);
            else straight(level, slice++);
            if (slice > last) {
                command.accept("spawn " + scout.alias());
                command.accept("mode " + scout.alias() + " manual");
            }
            return false;
        }
        var p = SiteStage.player(server, scout);
        int now = server.getTickCount();
        if (staged == 0) {
            if (p == null || !p.onGround()) return false;
            SiteStage.put(p, HOME);
            staged = now;
            return false;
        }
        check(p != null && p.isAlive() && Survival.allowed(scout, p) && !p.isInLiquid()
                && p.getHealth() == p.getMaxHealth() && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0
                && p.getInventory().isEmpty() && p.containerMenu.getCarried().isEmpty()
                && (previous == null || previous.distanceToSqr(p.position()) < 4), "Unsafe or supplied scout at " + now);
        previous = p.position();
        if (trip == null) {
            if (now - staged < 25 || !p.onGround() || !level.isPositionEntityTicking(HOME.south(24))) return false;
            check(p.blockPosition().equals(HOME) && tasks.activeCount() == 0, "Bad launch footing");
            trip = MaterialTrip.expedition(tasks.claims(), p, LOG, 46, HOME, HOME.offset(1, 1, 1), 0);
            check(trip.heading() == Direction.SOUTH && (float) field(MaterialTrip.class, trip, "yaw") == 0,
                    "Unexpected bearing history");
            started = now;
            Olympus.LOG.info("SLOW_SCOUT_LAUNCH agent={} heading={} tracked={} from={}",
                    scout.profileName(), trip.heading(), TRACKED, HOME.toShortString());
            tasks.start(scout, p, job, trip, result -> {});
            return false;
        }
        int age = now - started;
        if (turned > 0) return age - turned >= 10 && receipt();
        check(tasks.current(scout, job) && tasks.assigned(scout, trip), "Lost expedition " + state(p, age));
        check(field(MaterialTrip.class, trip, "lead") == null && field(MaterialTrip.class, trip, "target") == null
                && field(MaterialTrip.class, trip, "grove") == null, "Real sighting interrupted course " + state(p, age));
        if (trip.farthest() >= best + 3) {
            best = trip.farthest();
            flat = 0;
        }
        if (trip.homebound()) {
            check(SWITCHBACK, "Turned before proving fresh outward progress " + state(p, age));
            turned = age;
            Olympus.LOG.info("SLOW_SCOUT_TURN {} revisits={}", state(p, age), revisits());
            return false;
        }
        Skill child = field(MaterialTrip.class, trip, "child");
        if (child instanceof Walk walk && prior != walk) {
            BlockPos from = field(MaterialTrip.class, trip, "legStart"), to = field(MaterialTrip.class, trip, "leg");
            check("OUT".equals(String.valueOf((Object) field(MaterialTrip.class, trip, "step"))) && from != null,
                    "Unexpected walk " + state(p, age));
            var delta = to.subtract(from);
            if (direction != null && (direction.getX() * delta.getZ() != direction.getZ() * delta.getX()
                    || direction.getZ() * delta.getZ() < 0)) changes++;
            direction = delta;
            prior = walk;
            walks++;
            Olympus.LOG.info("SLOW_SCOUT_LEG {} from={} vector={} revisits={} stalls={}", state(p, age),
                    from.toShortString(), delta.toShortString(), revisits(), (int) field(MaterialTrip.class, trip, "stalls"));
            if (!SWITCHBACK && walks >= 3) recordStart(p, age, from, to);
        }
        observeEscape(p, age, child);
        if (age % 400 == 0) Olympus.LOG.info("SLOW_SCOUT_AT {} action={}", state(p, age), tasks.state(scout));
        if (!SWITCHBACK) return progress(p, age, child);
        check(age < LIMIT && flat < 10, (escapes < 3 ? "No slow alternation " : "No bounded turn ") + state(p, age));
        return false;
    }

    // Read the production ring after a new Walk appears. Never call start() from the observer.
    private void recordStart(EntityPlayerMPFake p, int age, BlockPos from, BlockPos to) {
        Object current = field(MaterialTrip.class, trip, "pockets");
        check(current != null && (guard == null || guard == current), "Missing or replaced guard " + state(p, age));
        int next = field(current.getClass(), current, "next");
        int range = field(current.getClass(), current, "best");
        BlockPos[] recent = field(current.getClass(), current, "recent");
        Olympus.LOG.info("SLOW_SCOUT_RECORD {} next={} best={} recent={}", state(p, age), next, range, Arrays.toString(recent));
        check(next == walks - 2 && from.equals(recent[next - 1]) && range == trip.farthest() && revisits() == 0
                        && from.distSqr(p.blockPosition()) <= 1 && to.equals(from.south(44)),
                "Wrong compass record " + state(p, age));
        if (walks == 3) {
            check(escapes == 0 && from.getZ() < A.getZ() && from.getY() == HOME.getY(), "Late third leg " + from);
            guard = current;
            thirdFrom = from;
            thirdGoal = to;
            thirdRange = range;
        } else {
            // The new start must still be outside normal arrival tolerance of the old goal.
            check(walks == 4 && escapes == 1 && suspended != prior && from.getY() - thirdFrom.getY() >= 5
                            && from.getZ() - thirdFrom.getZ() >= 6 && thirdGoal.getZ() - from.getZ() > 3
                            && range >= thirdRange + 3 && recent[0] == null,
                    "Expected fresh uphill start before the ordinary endpoint " + state(p, age));
        }
    }

    private boolean progress(EntityPlayerMPFake p, int age, Skill child) {
        check(age < LIMIT && changes == 0 && trip.canResumeAway(), "Interrupted straight course " + state(p, age));
        if (guard == null) return false;
        check(field(MaterialTrip.class, trip, "pockets") == guard && revisits() == 0
                        && (boolean) field(MaterialTrip.class, trip, "outside")
                        && (boolean) field(MaterialTrip.class, trip, "wide")
                        && (boolean) field(MaterialTrip.class, trip, "timber")
                        && !(boolean) field(MaterialTrip.class, trip, "recalled")
                        && !(boolean) field(MaterialTrip.class, trip, "spent")
                        && MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel()),
                "Lost empty compass eligibility " + state(p, age));
        if (walks != 4 || child != prior || !p.onGround() || p.getBlockZ() < A.getZ() + 22 || trip.farthest() < 128)
            return false;
        check(p.getBlockY() == A.getY() + 5 && gate == null && escapes == 1 && !tasks.climbsOut(scout)
                        && rescue.cuts() == 0 && rescue.placed() == 0, "Unconfirmed recovery " + state(p, age));
        Olympus.LOG.info("SLOW_SCOUT_PROGRESS {} job={} sameGuard=true revisits={} cuts={} placed={} hp={} food={}",
                state(p, age), job, revisits(), rescue.cuts(), rescue.placed(), p.getHealth(), p.getFoodData().getFoodLevel());
        return true;
    }

    private int revisits() {
        if (!TRACKED) return -1; // The older baseline can show the course but cannot prove a ScoutPockets turn.
        Object pockets = field(MaterialTrip.class, trip, "pockets");
        return pockets == null ? 0 : field(pockets.getClass(), pockets, "revisits");
    }

    private void observeEscape(EntityPlayerMPFake p, int age, Skill child) {
        boolean held = tasks.climbsOut(scout);
        // Sample the former false pocket and the final lip once, from real standing positions.
        int ahead = A.getZ() - p.getBlockZ();
        if (!held && escapes == 0 && p.onGround() && ahead < mouth && (ahead == 3 || ahead == 1)) {
            look(p, age, A);
            mouth = ahead;
        }
        if (held && gate == null) {
            Map<UUID, ?> bodies = field(HoleWatch.class, null, "BODIES");
            var body = bodies.get(p.getUUID());
            HoleWatch.Rounds rounds = field(body.getClass(), body, "rounds");
            BlockPos start = field(body.getClass(), body, "hole");
            int since = lastHole == null ? 0 : age - lastStart;
            double gap = lastHole == null ? 0 : start.distSqr(lastHole);
            Olympus.LOG.info("SLOW_SCOUT_START {} hole={} again={} interval={} gapSquared={}",
                    state(p, age), start.toShortString(), rounds.count, since, gap);
            var well = escapes % 2 == 0 ? A : B;
            var side = !SWITCHBACK ? Direction.SOUTH : well.equals(A) ? Direction.WEST : Direction.EAST;
            gate = well.relative(side, 2);
            boolean inside = start.equals(well) || start.equals(well.relative(side));
            if (!inside) look(p, age, well);
            check(inside && p.onGround() && p.blockPosition().equals(start),
                    "Recovery before entering " + well + " " + state(p, age));
            check(rounds.count == 0 && (lastHole == null || since >= HoleWatch.Rounds.SOON && gap >= 16 && gap < 81)
                    && child == prior && prior != null, "Unexpected recovery start " + state(p, age));
            if (!SWITCHBACK) {
                check(walks == 3 && guard != null && escapes == 0, "Expected one guarded third-leg recovery " + state(p, age));
                rescue = field(body.getClass(), body, "exit");
            }
            lastStart = age;
            lastHole = start;
            suspended = prior;
            opened = false;
        }
        if (gate == null) return;
        var panel = p.level().getBlockState(gate);
        check(panel.is(Blocks.OAK_FENCE_GATE), "Gate removed " + gate);
        boolean open = panel.getValue(FenceGateBlock.OPEN);
        opened |= open;
        if (held) return;
        double beyond = SWITCHBACK ? (p.getX() - gate.getX() - .5) * (gate.getX() < A.getX() ? -1 : 1)
                : p.getZ() - gate.getZ() - .5;
        check(opened && !open && !tasks.shutIn(p) && child == suspended && p.onGround()
                && beyond > .5, "Unconfirmed gate exit " + state(p, age));
        escapes++;
        flat++;
        Olympus.LOG.info("SLOW_SCOUT_EXIT {} gate={} duration={}", state(p, age), gate.toShortString(), age - lastStart);
        gate = null;
    }

    // Independent eye observations only. Nothing is fed into the trip or its navigator.
    private void look(EntityPlayerMPFake p, int age, BlockPos well) {
        var pocket = HoleExit.look(p);
        var terrain = new NavigationTerrain(p, true).onFoot().surfaceTrip();
        var roof = Sight.soil(p, p.getEyePosition().add(0, 8, 0));
        var here = terrain.at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
        var landing = well.closerThan(p.blockPosition(), 6)
                ? terrain.at(new NavigationRoute.Cell(well.getX(), well.getZ())) : null;
        Olympus.LOG.info("SLOW_SCOUT_MOUTH {} feet={} cells={} room={} doubt={} hole={} roof={} floor={} well={} landing={} walk={}",
                state(p, age), p.position(), pocket.cells().size(), pocket.room(), pocket.doubt(), pocket.hole(),
                roof == null ? null : roof.getType() + "@" + roof.getBlockPos().toShortString(), here,
                well.toShortString(), landing, prior == null ? null : prior.detail());
    }

    private String state(EntityPlayerMPFake p, int age) {
        return "age=" + age + " at=" + p.blockPosition().toShortString() + " farthest=" + trip.farthest()
                + " exits=" + escapes + " flat=" + flat + " walks=" + walks + " changes=" + changes;
    }

    private boolean receipt() {
        try (var lines = Files.lines(Path.of("logs/latest.log"))) {
            var turns = lines.filter(s -> s.contains("event=field_turn ") && s.contains("item=" + LOG + " ")
                    && (s.contains("agent=" + scout.profileName() + " ") || s.contains("agent=" + scout.alias() + " "))).toList();
            check(escapes >= 3 && gate == null && flat >= 2, "Turn before a repeated slow pair " + turns);
            check(turns.size() == 1 && turns.getFirst().contains("reason=BLOCKED_ROUTE ")
                    && turns.getFirst().contains("loaded=0 ") && revisits() >= 8,
                    "No confirmed ScoutPockets turn, revisits=" + revisits() + " " + turns);
            return true;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // Keep the broad crest and two-block drop. After the south gate, five ordinary
    // steps rise before the third compass goal, followed by a level run across 128.
    private static void straight(ServerLevel level, int z) {
        int width = z < -26 || z >= -1 && z <= 2 ? 0 : z < 3 ? 1 : 6;
        int y = z < -24 ? 0 : z < -20 ? 1 : z < 0 ? 2 : Math.clamp(z - 5, 0, 5);
        for (int x = -width - 1; x <= width + 1; x++) {
            var base = A.offset(x, 0, z);
            if (x == -width - 1 || (base.getX() & 15) == 0) level.getChunk(base.getX() >> 4, base.getZ() >> 4);
            boolean wall = Math.abs(x) > width || z == -111 || z == 60;
            for (int up = -1; up <= y + 6; up++) {
                if (wall || up < y || up == y + 6) level.setBlock(base.above(up), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            }
        }
        if (z == 2) level.setBlock(A.south(2), Blocks.OAK_FENCE_GATE.defaultBlockState()
                .setValue(FenceGateBlock.FACING, Direction.SOUTH), 2);
    }

    // Two six-high covered switchbacks. Each high arm folds back to a two-block
    // step down into the opposite recess. Soul sand slows the straight sections
    // in real time. All jumps, gate mouths and drop landings are full stone.
    private static void course(ServerLevel level, int x) {
        int d = Math.abs(x);
        int first = d <= 1 ? -70 : d == 2 ? -27 : -2;
        for (int z = first; z <= 7; z++) {
            var base = A.offset(x, 0, z);
            if (z == first || (base.getZ() & 15) == 0) level.getChunk(base.getX() >> 4, base.getZ() >> 4);
            int y = -1;
            boolean slow = false;
            // HoleWatch saw only the five cells of the original crest before the well.
            // Keep the original single-file lip, with a broad level approach behind it.
            if (x == 0 && z >= -69 && z < 0 || d == 1 && z >= -26 && z <= -2)
                y = z < -24 ? 0 : z < -20 ? 1 : 2;
            if (d == END && z > 0 && z < 6) y = (x < 0 ? z : 6 - z) < 3 ? 10 : 8;
            if (d <= END && (z == 0 || z == 6 || d >= 5 && d < END && (z == -1 || z == 5))) {
                boolean out = z <= 0 ? x < 0 : x > 0;
                if (d == 0) y = 0;
                else if (out) {
                    y = Math.clamp(d - 7, 0, 5) + Math.clamp(d - 25, 0, 5);
                    slow = d >= 14 && d <= 23 || d >= 32 && d <= END - 2;
                } else {
                    y = 2 + Math.clamp(d - 6, 0, 3) + Math.clamp(d - 24, 0, 3);
                    slow = d >= 11 && d <= 22 || d >= 29 && d <= END - 2;
                }
            }
            for (int up = -1; up <= (z < -2 ? 8 : 16); up++) {
                var at = base.above(up);
                var state = y >= 0 && up >= y && up < y + 6 ? Blocks.AIR.defaultBlockState()
                        : (slow && up == y - 1 ? Blocks.SOUL_SAND : Blocks.STONE_BRICKS).defaultBlockState();
                if (at.equals(A.west(2)) || at.equals(B.east(2))) state = Blocks.OAK_FENCE_GATE.defaultBlockState()
                        .setValue(FenceGateBlock.FACING, x < 0 ? Direction.WEST : Direction.EAST);
                if (!state.isAir()) level.setBlock(at, state, 2);
            }
        }
    }
}
