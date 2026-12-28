package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A crew, one storehouse with one door, and five kinds of goods for everybody: the time until all are outside again with what they came for. The first round
 * is in a house that nobody has seen from inside, the others are not. After the rounds of the crew one goes alone. At a lodge of the 26th twelve went into such
 * a store at the start, four of them for 170 to 310 ticks each.
 * {@code -PlabRuns=3 -PlabCase=even}, or {@code mixed} for counts as the builders ask for them. Fails when somebody comes out without the goods or hurt,
 * when a piece has got lost or the door stays open, unless {@code -PlabReport=true}.
 */
public final class StoreDoorProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 12, BUDGET = 3000, RUNS = Integer.getInteger("olympus.test.labRuns", 3);
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> GOODS = List.of("oak_planks", "oak_log", "cobblestone", "glass", "stone_bricks");
    private static final List<Integer> COUNTS = System.getProperty("olympus.test.labCase", "even").equals("mixed") ? List.of(40, 13, 24, 58, 8) : List.of(32, 32, 32, 32, 32);
    /** Nobody uses a store under the ground, and the flat world lies deep. So all of it stands on a meadow in the air. */
    private static final BlockPos CORNER = new BlockPos(200, 71, 0), DOOR = CORNER.offset(10, 1, 1);

    private final List<Agent> crew = new ArrayList<>();
    private final Map<Agent, Integer> out = new LinkedHashMap<>();
    private final Map<String, Integer> spent = new HashMap<>();
    private final Map<Agent, net.minecraft.world.phys.Vec3> was = new HashMap<>();
    private final List<String> wrong = new ArrayList<>();
    /** Per person the tick it came in by the door and the one it was out again, and for how long it stands now where a mate is in the doorway. */
    private final Map<Agent, int[]> visits = new HashMap<>();
    private int stood, stops;
    private Tasks tasks;
    private int ticks, round, age = -60, swings;
    private boolean open;
    private Map<String, Integer> stock;

    @Override public int limit() { return 20_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < CREW) return false;
        if (crew.isEmpty()) {
            server.tickRateManager().setTickRate(RATE);
            var goods = new HashMap<String, Integer>();
            for (var item : GOODS) goods.put(item, (RUNS * CREW + RUNS) * each(item));
            for (var at : BlockPos.betweenClosed(CORNER.offset(-12, -1, -16), CORNER.offset(44, 0, 32)))
                server.overworld().setBlock(at, (at.getY() < CORNER.getY() ? Blocks.STONE : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
            MegabaseProbe.depot(server, server.overworld(), goods, depth -> CORNER);
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                crew.add(new Agent(slot, slot));
            }
        }
        // The crew first, then one alone.
        var goers = round < RUNS ? crew : crew.subList(0, 1);
        if (++age == -40) for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of());
            boolean goes = i < goers.size();
            SiteStage.put(p, goes ? DOOR.offset(9 + i % 3 * 2, 0, -3 + 2 * (i / 3)) : DOOR.offset(24, 0, 2 * i));
        }
        if (age < 0) return false;
        if (age == 0) {
            out.clear();
            spent.clear();
            visits.clear();
            swings = stood = stops = 0;
            open = opened(server);
            stock = stored(server);
            for (var agent : goers) start(server, agent);
        }
        if (opened(server) != open) {
            open = !open;
            swings++;
        }
        for (var agent : goers) {
            var p = SiteStage.player(server, agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
            var visit = visits.computeIfAbsent(agent, a -> new int[]{-1, -1, 0});
            boolean inside = p.getX() < DOOR.getX();
            if (inside && visit[0] < 0) visit[0] = age;
            if (inside) visit[1] = -1;
            else if (visit[0] >= 0 && visit[1] < 0) visit[1] = age;
            var before = was.get(agent);
            // Within two blocks and a half of the door, while a mate is in it.
            boolean stands = !out.containsKey(agent) && before != null && before.distanceToSqr(p.position()) < 0.0009 && DOOR.distToCenterSqr(p.position()) < 6.25
                    && goers.stream().anyMatch(mate -> mate != agent && DOOR.distToCenterSqr(SiteStage.player(server, mate).position()) < 1);
            if (stands) stood++;
            visit[2] = stands ? visit[2] + 1 : 0;
            if (visit[2] == 3) stops++;
            if (!out.containsKey(agent)) spent.merge(kind(tasks.state(agent), p, agent), 1, Integer::sum);
        }
        if (age % 100 == 50) LOG.info("LAB_PACE round={} age={} out={}/{} doing={}", round + 1, age, out.size(), goers.size(),
                goers.stream().filter(a -> !out.containsKey(a)).map(a -> a.alias() + "@" + SiteStage.player(server, a).blockPosition().subtract(DOOR).toShortString() + " " + tasks.state(a)).toList());
        if (out.size() < goers.size() && age < BUDGET) return false;
        int last = out.values().stream().mapToInt(at -> at).max().orElse(-1);
        LOG.info("LAB_RESULT round={} people={} out={} last={} mean={} swings={} shut={} spent={}", round + 1, goers.size(), out.size(), last,
                Math.round(out.values().stream().mapToInt(at -> at).average().orElse(0)), swings, !opened(server), new java.util.TreeMap<>(spent));
        var stays = visits.values().stream().filter(v -> v[0] >= 0 && v[1] >= 0).mapToInt(v -> v[1] - v[0]).sorted().toArray();
        LOG.info("LAB_RESULT round={} visits={} insideSum={} insideMax={} inside={} stopsForAMate={} stoodForAMate={}", round + 1, stays.length, java.util.Arrays.stream(stays).sum(),
                stays.length == 0 ? 0 : stays[stays.length - 1], java.util.Arrays.toString(stays), stops, stood);
        var left = stored(server);
        for (var agent : goers) SchematicSupply.held(SiteStage.player(server, agent)).forEach((item, n) -> left.computeIfPresent(item, (name, had) -> had + n));
        if (!left.equals(stock)) wrong.add("round " + (round + 1) + " there were " + stock + " and now " + left);
        for (var agent : goers) {
            var p = SiteStage.player(server, agent);
            var held = SchematicSupply.held(p);
            if (!out.containsKey(agent) || GOODS.stream().anyMatch(item -> held.getOrDefault(item, 0) != each(item)) || p.getHealth() < p.getMaxHealth())
                wrong.add("round " + (round + 1) + " " + agent.alias() + " out=" + out.get(agent) + " held=" + held + " health=" + p.getHealth());
            tasks.cancel(agent, p);
        }
        if (opened(server)) wrong.add("round " + (round + 1) + " the door is open");
        age = -60;
        if (++round < 2 * RUNS) return false;
        LOG.info("LAB_RESULT done wrong={}", wrong);
        SiteStage.check(REPORT || wrong.isEmpty(), wrong.toString());
        return true;
    }

    private void start(MinecraftServer server, Agent agent) {
        var p = SiteStage.player(server, agent);
        var due = new HashMap<String, Integer>();
        for (var item : GOODS) due.put(item, each(item));
        int now = server.getTickCount();
        var trip = tasks.homes.fetch(agent, p, tasks, due, tasks.homes.lots(p.blockPosition(), due, now));
        SiteStage.check(trip != null, "No trip for " + agent.alias());
        tasks.start(agent, p, UUID.randomUUID(), trip, result -> {
            if (result.status().equals("succeeded")) out.put(agent, age);
            LOG.info("LAB_PACE home round={} agent={} age={} {} {} lacking={} misses={} last=\"{}\"", round + 1, agent.alias(), age, result.status(), result.detail(),
                    ((HouseTrip) trip).lacking(), read(trip, "misses"), read(trip, "why"));
        });
    }

    private static int each(String item) { return COUNTS.get(GOODS.indexOf(item)); }

    private static Map<String, Integer> stored(MinecraftServer server) {
        var found = new HashMap<String, Integer>();
        for (var item : GOODS) found.put(item, 0);
        for (var at : BlockPos.betweenClosed(CORNER.offset(-4, -4, -4), CORNER.offset(28, 12, 28)))
            if (server.overworld().getBlockEntity(at) instanceof net.minecraft.world.Container box)
                for (int i = 0; i < box.getContainerSize(); i++) {
                    var stack = box.getItem(i);
                    if (!stack.isEmpty()) found.computeIfPresent(MenuActions.read(stack).id(), (item, n) -> n + stack.getCount());
                }
        return found;
    }

    private static Object read(Skill trip, String name) {
        try {
            var field = HouseTrip.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(trip);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static boolean opened(MinecraftServer server) {
        var state = server.overworld().getBlockState(DOOR);
        SiteStage.check(state.getBlock() instanceof DoorBlock, "The door is gone");
        return state.getValue(DoorBlock.OPEN);
    }

    /** What somebody is at: the lid, the clicks, or the way. That is split by where it is, and by whether the feet stand. */
    private String kind(String state, net.minecraft.server.level.ServerPlayer p, Agent agent) {
        var at = p.position();
        var before = was.put(agent, at);
        if (state.contains("waiting for a turn")) return "lid";
        boolean walk = state.contains("leaving") || state.contains("going to the storage");
        if (!walk && !state.contains("walking")) return "chest";
        var feet = p.blockPosition();
        boolean inside = feet.getX() < DOOR.getX(), near = DOOR.distSqr(feet) <= 6;
        return (near ? "door" : !inside ? "yard" : state.contains("leaving") ? "leave" : "between") + (before != null && before.distanceToSqr(at) < 0.0009 ? "_still" : "");
    }
}
