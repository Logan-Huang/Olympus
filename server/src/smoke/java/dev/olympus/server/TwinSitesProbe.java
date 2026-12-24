package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Two survival orders at once: a spruce lodge at 476 of 1,240 and a sandstone cottage at 130 of 142, resumed from their
 * receipts the way a restarted server does it. Everything after the staging is the shipped crew with its production
 * defaults. {@code -PtwinCase=tail} is the cottage alone, with three residents who already hold the twelve sandstone.
 * {@code hostile} is the full scene with one raid at work tick {@code -PtwinRaid}. {@code -PtwinSeed} moves the snow,
 * the clutter and the places of the crew. {@code -PtwinTicks} is the budget: a run that uses it up has TIMED OUT.
 */
public final class TwinSitesProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final String CASE = System.getProperty("olympus.test.twinCase", "plain");
    private static final long SEED = Long.getLong("olympus.test.twinSeed", 1);
    private static final boolean TAIL = CASE.equals("tail"), HOSTILE = CASE.equals("hostile");
    private static final int BUDGET = Integer.getInteger("olympus.test.twinTicks", TAIL ? 6_000 : 36_000);
    private static final int RAID = Integer.getInteger("olympus.test.twinRaid", 3_000);
    /** Off only to tell what the snow costs. The scene of the live game has it. */
    private static final boolean SNOW = !"0".equals(System.getProperty("olympus.test.twinSnow", "1"));
    /** {@code far} leaves only the knoll 27 blocks from the lodge, to see how the crew sources stone over a distance. */
    private static final String ROCK = System.getProperty("olympus.test.twinRock", "near");
    private static final float RATE = Float.parseFloat(System.getProperty("olympus.test.twinRate", "400"));
    /** Server ticks between two progress lines, and the longest an unfinished site may go without a new block. */
    private static final int REPORT = 200, GAP = 1_200;
    /** Ticks for the crew to join, before play begins. */
    private static final int JOIN = 3_000;
    private static final Pattern PLACE = Pattern.compile("-?\\d+, ?-?\\d+, ?-?\\d+");

    /** Where a resident has been standing, since when, and whether that was reported. */
    private record Stay(BlockPos at, int since, boolean told) {}

    /** What the scene saw of one order. Its counters add up over every builder object that worked on it. */
    private static final class Site {
        final TwinStage.Order order;
        final Map<BlockPos, BlockState> before;
        final List<SchematicBuild> builds = new ArrayList<>();
        final Map<String, Integer> failures = new HashMap<>();
        /** The last child of each builder. One that is gone has ended, and its last words tell how. */
        final Map<Object, Skill> steps = new IdentityHashMap<>();
        /** What each builder's present walk is for, and how the refused ones ended, by purpose and failed check. */
        final Map<Object, String> errands = new IdentityHashMap<>();
        final Map<String, Integer> refused = new HashMap<>();
        /** The builder's own count of misses for each target, as last seen, and what a miss looked like, by height. */
        int[] tries;
        final Map<Integer, Misses> misses = new java.util.TreeMap<>();
        final CrewClock clock = new CrewClock();
        final DirtTrouble earth = new DirtTrouble();
        int stands, reported, changed, longest, flagged, stations, finished = -1;
        List<String> left = List.of();

        Site(TwinStage.Order order, Map<BlockPos, BlockState> before) {
            this.order = order;
            this.before = before;
            stands = reported = order.standing().size();
        }
        SchematicBuild build() { return builds.isEmpty() ? null : builds.getLast(); }
        int sum(java.util.function.ToIntFunction<SiteStats> counter) { return builds.stream().mapToInt(b -> counter.applyAsInt(b.stats())).sum(); }
        int total() { return order.plan().targets.size(); }
    }

    /** Misses at one height: all, without any face to click against, and while open cells of a lower band were waiting. */
    private static final class Misses {
        int all, faceless, early;
        @Override public String toString() { return all + "/" + faceless + "/" + early; }
    }

    private final List<Agent> crew = Roster.SLOTS.subList(0, TAIL ? 3 : Roster.SLOTS.size()).stream().map(slot -> new Agent(slot, slot)).toList();
    private final List<Site> sites = new ArrayList<>();
    private final Map<Agent, Integer> deaths = new HashMap<>();
    private final Map<Agent, Stay> stays = new HashMap<>();
    /** Resident-ticks outside both crews, by what the resident was doing. */
    private final Map<String, Integer> others = new HashMap<>();
    private List<Mob> raid = List.of();
    private AgentManager manager;
    private boolean called;
    private int waited, ticks;
    private long nanos, worst;

    @Override public int limit() { return BUDGET + JOIN + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            TwinStage.check(List.of("tail", "plain", "hostile").contains(CASE) && List.of("near", "far").contains(ROCK), "Unknown case " + CASE + " " + ROCK);
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 4, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), TwinStage.LODGE.offset(6, 0, 26), 0, 0));
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (sites.isEmpty()) {
            TwinStage.check(++waited < JOIN, "The crew did not join: " + list.getPlayerCount() + " of " + crew.size());
            if (list.getPlayerCount() < crew.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            stage(server, level);
            return false;
        }
        ticks++;
        long spent = server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        nanos += spent;
        worst = Math.max(worst, spent);
        observe(level);
        var builders = sites.stream().filter(s -> s.build() != null).flatMap(s -> s.build().snapshot().workers().stream()).collect(Collectors.toSet());
        for (var agent : crew) if (!builders.contains(agent.alias())) others.merge(CrewClock.plain(StockProbe.tasks().state(agent)), 1, Integer::sum);
        if (ticks % 3_000 == 0) LOG.info("TWIN dirt tick={} {}", ticks, dirt(server, level));
        if (ticks % 20 == 0) stays(server, level);
        if (HOSTILE && ticks == RAID) {
            raid = TwinStage.raid(level, SEED);
            LOG.info("TWIN raid tick={} mobs={}", ticks, raid.size());
        }
        if (HOSTILE && !raid.isEmpty() && ticks > RAID && raid.stream().noneMatch(Mob::isAlive)) {
            LOG.info("TWIN raid_over tick={} after={}", ticks, ticks - RAID);
            raid = List.of();
        }
        if (ticks % REPORT == 0) report(server);
        boolean done = sites.stream().allMatch(s -> s.finished >= 0);
        if (!done && ticks < BUDGET) return false;
        for (var site : sites) result(server, level, site);
        LOG.info("TWIN_TIME off the crews {}", top(others, 30));
        LOG.info("TWIN_DIRT {}", dirt(server, level));
        if (!TAIL) LOG.info("TWIN_RAW left rock={} {}", ROCK, TwinStage.raw(level, sites.stream().map(s -> s.order).toList()));
        // Both when it finished and now: a crew that has gone home does not come back for its pillars.
        var litter = sites.stream().filter(s -> s.finished >= 0 && !(s.left.isEmpty() && left(level, s).isEmpty()))
                .map(s -> s.order.name() + " at the finish " + s.left + " now " + left(level, s)).toList();
        TwinStage.check(litter.isEmpty(), "Left behind: " + litter);
        var open = sites.stream().filter(s -> s.finished < 0).map(s -> s.order.name() + " " + s.stands + "/" + s.total()).toList();
        TwinStage.check(open.isEmpty(), "TIMED OUT after " + ticks + " work ticks: " + open);
        LOG.info("TWIN_DONE case={} seed={} ticks={}", CASE, SEED, ticks);
        return true;
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        manager = field(Olympus.class, null, "manager");
        var orders = TAIL ? List.of(TwinStage.cottage(server)) : List.of(TwinStage.lodge(server), TwinStage.cottage(server));
        if (!TAIL) {
            TwinStage.dig(level);
            TwinStage.clutter(level, SEED);
            TwinStage.supplies(level, ROCK.equals("near"));
        }
        for (var order : orders) TwinStage.raise(level, order);
        if (SNOW) TwinStage.snow(level, SEED);
        if (!TAIL) {
            var raw = TwinStage.raw(level, orders);
            LOG.info("TWIN raw start rock={} {}", ROCK, raw);
            TwinStage.solvable(orders, raw, ROCK.equals("near"));
        }
        var bodies = crew.stream().map(a -> body(server, a)).toList();
        TwinStage.gather(level, bodies, SEED);
        for (var p : bodies) {
            TwinStage.tools(p);
            if (TAIL) TwinStage.give(p, "sandstone", 4);
            deaths.put(agent(p), deaths(p));
        }
        SchematicArchive archive = call("schematicArchive");
        for (var order : orders) {
            sites.add(new Site(order, TwinStage.survey(level, order)));
            int stands = TwinStage.standing(level, order);
            TwinStage.check(stands == order.standing().size(), order.name() + " stands at " + stands + " instead of "
                    + order.standing().size() + ": " + TwinStage.wrong(level, order).stream().limit(12).toList());
            LOG.info("TWIN stage site={} origin={} fingerprint={} standing={}/{} due={} temporary={} order={}", order.name(),
                    order.origin().toShortString(), order.plan().fingerprint, stands, order.plan().targets.size(),
                    TwinPlans.bill(order.spec(), order.standing()), order.plan().temps.size(), order.plan().report.notes());
            TwinStage.receipt(archive, order);
        }
        LOG.info("TWIN start case={} seed={} snow={} crew={} budget={} rate={} waited={} clock={}", CASE, SEED, SNOW, crew.size(), BUDGET, RATE,
                waited, level.getOverworldClockTime());
        server.tickRateManager().setTickRate(RATE);
    }

    /** Reads the crew's own state and the world. Nothing here changes either. */
    private void observe(ServerLevel level) {
        List<ConstructionJob> commissions = field(AgentManager.class, manager, "commissions");
        for (var site : sites) {
            for (var job : commissions) if (job instanceof SchematicBuild b && b.origin.equals(site.order.origin())
                    && b.fingerprint().equals(site.order.plan().fingerprint) && !site.builds.contains(b)) {
                site.builds.add(b);
                LOG.info("TWIN resumed site={} tick={} status={}", site.order.name(), ticks, b.status());
            }
            var build = site.build();
            if (build == null || site.finished >= 0) continue;
            endings(site, build);
            site.clock.tick(build, level);
            misses(level, site, build);
            if (ticks % 20 == 0 || build.built()) {
                int stands = TwinStage.standing(level, site.order);
                if (stands != site.stands) site.changed = ticks;
                site.stands = stands;
            }
            int gap = ticks - site.changed;
            site.longest = Math.max(site.longest, gap);
            if (gap >= GAP && gap / GAP > site.flagged) {
                site.flagged = gap / GAP;
                LOG.info("TWIN GAP_FLAG site={} tick={} gap={} stands={}/{} blocker=\"{}\" due={} open={} actions={} packs={}", site.order.name(), ticks, gap,
                        site.stands, site.total(), build.houseReport(), build.due(), build.open(24), build.actions(), packs(level.getServer(), build));
            } else if (gap < GAP) site.flagged = 0;
            if (!build.built()) continue;
            // The crew says it is done. Believe the world instead.
            var wrong = TwinStage.wrong(level, site.order);
            TwinStage.check(wrong.isEmpty(), site.order.name() + " reported built with wrong=" + wrong);
            site.finished = ticks;
            // What lies around fails the scene at its end, so that the other order still gets its numbers.
            site.left = left(level, site);
            LOG.info("TWIN finished site={} tick={} leftover={} status={}", site.order.name(), ticks, site.left, build.status());
        }
    }

    /** A builder's child ends inside one tick. What it said last is the only place that tells why a station failed. */
    private void endings(Site site, SchematicBuild build) {
        List<Object> members = field(SchematicBuild.class, build, "members");
        for (var worker : members) {
            Skill now = field(worker.getClass(), worker, "child"), was = site.steps.get(worker);
            if (was == now) continue;
            if (now == null) site.steps.remove(worker);
            else site.steps.put(worker, now);
            String errand = now instanceof Walk walk ? errand(worker, walk) : null;
            if ("fetch dirt".equals(errand)) {
                EntityPlayerMPFake p = field(worker.getClass(), worker, "body");
                var far = site.order.far();
                int dx = Math.max(0, Math.max(build.origin.getX() - p.getBlockX(), p.getBlockX() - far.getX()));
                int dz = Math.max(0, Math.max(build.origin.getZ() - p.getBlockZ(), p.getBlockZ() - far.getZ()));
                site.earth.look(p, build, build.origin, far, Math.max(dx, dz));
            }
            String before = errand == null ? site.errands.remove(worker) : site.errands.put(worker, errand);
            if (was == null) continue;
            String end = PLACE.matcher(String.valueOf(was.detail())).replaceAll("*");
            if (end.contains("alcove") || end.contains("nstall")) site.stations++;
            String kind = was.getClass().getSimpleName();
            EntityPlayerMPFake p = field(worker.getClass(), worker, "body");
            if (was instanceof Walk walk && p != null && !walk.detail().matches("walking to [-0-9, ]+"))
                site.refused.merge(before + ": " + WalkTrouble.check(p, walk), 1, Integer::sum);
            if (!kind.equals("Hop") && !kind.equals("Follow")) site.failures.merge(kind + ": " + end, 1, Integer::sum);
        }
    }

    /** Who asked for this walk. The four callers in the builder differ in the radius they pass. */
    private static String errand(Object worker, Walk walk) {
        double radius = WalkTrouble.<Double>field(walk, "radius");
        String sourcing = field(worker.getClass(), worker, "sourcing");
        return radius == 4 ? "to the site" : radius < 0.3 ? "to a stance" : sourcing != null ? "fetch " + sourcing : "radius " + radius;
    }

    /** Where the scaffold earth is: in the packs, how many residents have none, and lying around near the sites. */
    private String dirt(MinecraftServer server, ServerLevel level) {
        var packs = crew.stream().map(a -> SchematicSupply.held(body(server, a)).getOrDefault("dirt", 0)).sorted().toList();
        var near = net.minecraft.world.phys.AABB.encapsulatingFullBlocks(TwinStage.LODGE.offset(-16, -4, -16), TwinStage.LODGE.offset(48, 20, 48));
        int loose = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, near, e -> e.getItem().is(net.minecraft.world.item.Items.DIRT))
                .stream().mapToInt(e -> e.getItem().getCount()).sum();
        return "carried=" + packs.stream().mapToInt(n -> n).sum() + " packs=" + packs + " loose=" + loose;
    }

    /** Leftovers of one site. The two yards overlap: a block in the books of the other crew, which still works, is not one of them. */
    private List<String> left(ServerLevel level, Site site) {
        var found = new ArrayList<>(TwinStage.leftovers(level, site.order, site.before, sites.stream().map(s -> s.order).toList()));
        for (var other : sites) {
            if (other == site || other.finished >= 0 || other.build() == null) continue;
            for (var book : List.of("scaffold", "outstanding")) {
                java.util.Collection<BlockPos> theirs = field(SchematicBuild.class, other.build(), book);
                for (var at : theirs) {
                    String cell = at.subtract(site.order.origin()).toShortString().replace(" ", "") + "=";
                    if (found.removeIf(left -> left.startsWith(cell)))
                        LOG.info("TWIN neighbour site={} cell={} belongs to the {} of {}", site.order.name(), cell, book, other.order.name());
                }
            }
        }
        return found;
    }

    /** Which of the blocks still due each builder carries. */
    private String packs(MinecraftServer server, SchematicBuild build) {
        var names = build.snapshot().workers();
        return crew.stream().filter(a -> names.contains(a.alias())).map(a -> {
            var held = new java.util.TreeMap<>(SchematicSupply.held(body(server, a)));
            held.keySet().removeIf(id -> !build.due().containsKey(id) && !id.equals("dirt"));
            return a.alias() + held;
        }).collect(Collectors.joining(" "));
    }

    /** Builders who have not left their block for 600 ticks, once for each place, with the footing around them. */
    private void stays(MinecraftServer server, ServerLevel level) {
        for (var agent : crew) {
            var p = body(server, agent);
            var stay = stays.get(agent);
            if (stay == null || !stay.at().equals(p.blockPosition())) { stays.put(agent, new Stay(p.blockPosition(), ticks, false)); continue; }
            if (stay.told() || ticks - stay.since() < 600) continue;
            stays.put(agent, new Stay(stay.at(), stay.since(), true));
            var around = new StringBuilder();
            for (int y = 2; y >= -2; y--) for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
                var state = level.getBlockState(stay.at().offset(x, y, z));
                if (state.isAir()) continue;
                around.append(' ').append(x).append(',').append(y).append(',').append(z).append('=').append(TwinStage.id(state));
                if (state.hasProperty(net.minecraft.world.level.block.SnowLayerBlock.LAYERS))
                    around.append(state.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS));
            }
            LOG.info("TWIN_STILL agent={} tick={} since={} health={} food={} floor={} body={} ground={} task=\"{}\" held={} around={}", agent.alias(), ticks, stay.since(),
                    p.getHealth(), p.getFoodData().getFoodLevel(), WalkTrouble.floor(p),
                    String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f", p.getX(), p.getY(), p.getZ()), p.onGround(),
                    StockProbe.tasks().state(agent), SchematicSupply.held(p), around);
        }
    }

    /** Looks at every target that was given up since the last tick. At most one pass over the plan, and nothing is asked of the builder. */
    private void misses(ServerLevel level, Site site, SchematicBuild build) {
        int[] now = field(SchematicBuild.class, build, "tries");
        if (site.tries == null || site.tries.length != now.length) { site.tries = now.clone(); return; }
        for (int t = 0; t < now.length; t++) {
            if (now[t] == site.tries[t]) continue;
            boolean missed = now[t] > site.tries[t];
            site.tries[t] = now[t];
            if (!missed) continue;
            var target = site.order.plan().targets.get(t);
            var at = site.order.at(target);
            var tally = site.misses.computeIfAbsent(target.y(), y -> new Misses());
            tally.all++;
            boolean faced = false;
            for (var side : net.minecraft.core.Direction.values()) {
                var beside = at.relative(side);
                faced |= !level.getBlockState(beside).getShape(level, beside).isEmpty();
            }
            if (!faced) tally.faceless++;
            int band = target.y() / SchematicOrder.BAND;
            java.util.BitSet done = field(SchematicBuild.class, build, "done");
            for (int o = done.nextClearBit(0); o < now.length; o = done.nextClearBit(o + 1)) {
                var other = site.order.plan().targets.get(o);
                if (other.y() / SchematicOrder.BAND < band && site.order.plan().stage[o] < SchematicOrder.CLOSING) { tally.early++; break; }
            }
        }
    }

    private void report(MinecraftServer server) {
        for (var site : sites) {
            var build = site.build();
            if (build == null || site.finished >= 0) continue;
            LOG.info("TWIN site={} tick={} stands={}/{} delta={} due={} workers={} {} mspt={}", site.order.name(), ticks, site.stands, site.total(),
                    site.stands - site.reported, build.due(), build.snapshot().workers().size(), build.stats().line(build.origin), mspt());
            site.reported = site.stands;
            if (ticks % (5 * REPORT) == 0) LOG.info("TWIN crew site={} tick={} actions={} ends={}", site.order.name(), ticks, build.actions(), top(site.failures, 8));
            if (ticks % (5 * REPORT) == 0) LOG.info("TWIN refused site={} tick={} {}", site.order.name(), ticks, top(site.refused, 12));
            if (ticks % (5 * REPORT) == 0) LOG.info("TWIN clock site={} tick={} {}", site.order.name(), ticks, site.clock.check(build));
            if (ticks % (5 * REPORT) == 0) LOG.info("TWIN misses site={} tick={} byHeight(all/faceless/early)={}", site.order.name(), ticks, site.misses);
        }
        if (ticks % (5 * REPORT) == 0) {
            var tasks = StockProbe.tasks();
            var away = sites.stream().filter(s -> s.build() != null).flatMap(s -> s.build().snapshot().workers().stream()).collect(Collectors.toSet());
            LOG.info("TWIN others tick={} {}", ticks, crew.stream().filter(a -> !away.contains(a.alias()))
                    .map(a -> a.alias() + "@" + body(server, a).blockPosition().toShortString().replace(" ", "") + " " + tasks.state(a)).toList());
        }
    }

    private void result(MinecraftServer server, ServerLevel level, Site site) {
        var build = site.build();
        site.stands = TwinStage.standing(level, site.order);
        int paid = Math.max(1, site.sum(SiteStats::paid)), dead = crew.stream().mapToInt(a -> deaths(body(server, a)) - deaths.get(a)).sum();
        LOG.info("TWIN_RESULT case={} seed={} snow={} rock={} site={} {} done={}/{} ticks={} workTicks={} longestGap={} noClick={} cannotReach={} stationFailures={} scaffoldUp={}"
                        + " scaffoldDown={} faces={} deaths={} walkPerBlock={} mspt={} worst={}", CASE, SEED, SNOW, ROCK, site.order.name(),
                site.finished >= 0 ? "FINISHED" : "TIMED_OUT", site.stands, site.total(), site.finished >= 0 ? site.finished : ticks,
                site.sum(SiteStats::ticks), site.longest, site.sum(s -> s.deferrals("no reachable click")), site.sum(s -> s.deferrals("cannot reach")),
                site.stations, site.sum(SiteStats::scaffoldUp), site.sum(SiteStats::scaffoldDown), site.sum(SiteStats::faces), dead,
                String.format(java.util.Locale.ROOT, "%.1f", site.sum(s -> s.spent(SiteStats.Use.WALK)) / (double) paid), mspt(), worst / 1_000_000);
        LOG.info("TWIN ends site={} {}", site.order.name(), top(site.failures, 30));
        LOG.info("TWIN_REFUSED site={} {}", site.order.name(), top(site.refused, 40));
        LOG.info("TWIN_MISSES site={} byHeight(all/faceless/early)={}", site.order.name(), site.misses);
        if (build == null) return;
        LOG.info("TWIN_EARTH site={} {}", site.order.name(), site.earth);
        site.clock.lines(build).forEach(line -> LOG.info("TWIN_TIME site={} {}", site.order.name(), line));
        LOG.info("TWIN last site={} {}", site.order.name(), build.stats().line(build.origin));
        if (site.finished >= 0) return;
        LOG.info("TWIN_OPEN site={} count={} due={} cells={}", site.order.name(), site.total() - site.stands, build.due(), TwinStage.wrong(level, site.order));
        LOG.info("TWIN_LAST site={} report=\"{}\" actions={} packs={}", site.order.name(), build.houseReport(), build.actions(), packs(server, build));
    }

    private String mspt() { return String.format(java.util.Locale.ROOT, "%.2f", nanos / 1e6 / Math.max(1, ticks)); }

    private static String top(Map<String, Integer> counts, int most) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(most).map(e -> e.getKey() + " x" + e.getValue()).collect(Collectors.joining("; "));
    }

    private Agent agent(EntityPlayerMPFake p) { return crew.stream().filter(a -> a.id().equals(p.getUUID())).findFirst().orElseThrow(); }

    private static EntityPlayerMPFake body(MinecraftServer server, Agent agent) {
        var p = server.getPlayerList().getPlayer(agent.id());
        TwinStage.check(p instanceof EntityPlayerMPFake, "Lost " + agent.alias());
        return (EntityPlayerMPFake) p;
    }

    private static int deaths(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS)); }

    private static final Map<String, Field> FIELDS = new HashMap<>();

    @SuppressWarnings("unchecked") static <T> T field(Class<?> type, Object owner, String name) {
        try {
            var field = FIELDS.get(type.getName() + "." + name);
            if (field == null) {
                field = type.getDeclaredField(name);
                field.setAccessible(true);
                FIELDS.put(type.getName() + "." + name, field);
            }
            return (T) field.get(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    @SuppressWarnings("unchecked") private <T> T call(String name) {
        try {
            var method = AgentManager.class.getDeclaredMethod(name);
            method.setAccessible(true);
            return (T) method.invoke(manager);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
