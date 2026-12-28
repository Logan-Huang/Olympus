package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Three crews of two fetch sand from a beach beside a river, {@code :server:smokeSiteLab -PsiteLab=BeachProbe}. One of each wants 64 sand and the other one 32
 * sandstone, which is 128 sand. The beach is cut like the one at -50, 62, -86 of seed 791, where eleven trips brought 130 pieces home: six blocks of sand level with
 * the water, three deep on earth, then one block under water, two under two and one under three, and the river behind that. {@code hand} has nothing to dig with,
 * {@code shovel} has one of stone. It counts what the ticks at the beach go into. Nobody may be hurt or stay under water.
 * {@code :server:smokeOrdinaryStudio -PsiteLab=BeachProbe -PwildernessSeed=791 -PlabCase=real:-17:14:-52:-72} is the way from that house to that beach.
 */
public final class BeachProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FEET = SiteStage.FLOOR, EAST = 100, APART = 160, AWAY = 48, ROWS = 14, DRY = 6, THICK = 3, RIVER = 10;
    private static final int LIMIT = Integer.getInteger("olympus.test.labTicks", 8_000);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "hand,hand,shovel").split(","));

    /** Water over the sand in the columns behind the dry ones. */
    private static final int[] SHELF = {1, 2, 2, 3};

    private static final class Hand {
        final Agent agent;
        final Lane lane;
        final String item;
        final int due;
        final Map<String, Integer> spent = new TreeMap<>();
        MaterialTrip trip;
        Object did;
        Tasks.Completion end;
        int ticks, sunk, most, yields;
        float health, hurt;
        boolean done;
        Hand(Agent agent, Lane lane, String item, int due) {
            this.agent = agent;
            this.lane = lane;
            this.item = item;
            this.due = due;
        }
        int sand(MinecraftServer server) {
            var held = SchematicSupply.held(SiteStage.player(server, agent));
            return held.getOrDefault("sand", 0) + 4 * held.getOrDefault("sandstone", 0);
        }
        /** Blocks of sand broken, whether anybody picked them up or not. */
        int mined(MinecraftServer server) { return SiteStage.player(server, agent).getStats().getValue(Stats.BLOCK_MINED.get(Blocks.SAND)); }
        int wanted() { return item.equals("sand") ? due : 4 * due; }
    }

    /** The trip as a crew's errand carries it: after a retreat it goes on from where the player stands. */
    private record Errand(Hand hand, MaterialTrip trip) implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) { return trip.tick(p); }
        @Override public String detail() { return trip.detail(); }
        @Override public String skillName() { return "gather"; }
        @Override public boolean canResumeAway() { return true; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            boolean yields = trip.yieldForRetreat(p);
            var child = child(trip);
            LOG.info("LAB_YIELD case={} item={} tick={} at={} {} wet={} from={} {}", hand.lane.name, hand.item, hand.ticks, p.blockPosition().subtract(hand.lane.beach).toShortString(),
                    yields, p.isInWater(), child == null ? "none" : child.getClass().getSimpleName(), trip.detail());
            if (yields) hand.yields++;
            return yields;
        }
        @Override public void stop(EntityPlayerMPFake p) { trip.stop(p); }
    }

    private static final class Lane {
        final String name;
        /** The corner of the site, and the first dry column of the beach in its middle row, both at the height of the feet. */
        final BlockPos site, beach;
        /** Generated ground, and the way ends this far from the middle of the beach. */
        final boolean real;
        Lane(MinecraftServer server, int i) {
            real = CASES.get(i).startsWith("real");
            name = real ? "real" : CASES.get(i);
            if (real) {
                var at = CASES.get(i).split(":");
                site = ground(server.overworld(), Integer.parseInt(at[1]), Integer.parseInt(at[2]));
                beach = ground(server.overworld(), Integer.parseInt(at[3]), Integer.parseInt(at[4]));
                return;
            }
            site = new BlockPos(EAST, FEET, SiteStage.shift + (i - CASES.size() / 2) * APART);
            beach = site.offset(AWAY, 0, 0);
        }
        private static BlockPos ground(ServerLevel level, int x, int z) {
            level.getChunk(x >> 4, z >> 4);
            return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
        }
        boolean far(EntityPlayerMPFake p) { return real ? Math.hypot(p.getX() - beach.getX(), p.getZ() - beach.getZ()) > 28 : p.getX() < beach.getX() - 4; }
    }

    private final List<Hand> hands = new ArrayList<>();
    private final List<Lane> lanes = new ArrayList<>();
    private int waited;

    @Override public int limit() { return 4_000 + LIMIT; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (hands.isEmpty()) {
            for (int i = 0; i < CASES.size(); i++) {
                var lane = new Lane(server, i);
                lanes.add(lane);
                for (int n = 0; n < 2; n++) {
                    var slot = Roster.SLOTS.get(2 * i + n);
                    hands.add(new Hand(new Agent(slot, slot), lane, n == 0 ? "sand" : "sandstone", n == 0 ? 64 : 32));
                    command.accept("spawn " + slot);
                }
            }
            return false;
        }
        if (waited >= 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, hands.stream().map(h -> h.agent).toList())) return false;
            waited = -1;
            for (var lane : lanes) if (!lane.real) beach(server.overworld(), lane);
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.overworld().getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            for (var hand : hands) {
                command.accept("mode " + hand.agent.alias() + " manual");
                command.accept("combat " + hand.agent.alias() + " false");
                var p = SiteStage.player(server, hand.agent);
                var pack = new HashMap<>(Map.of("bread", 16, "wooden_pickaxe", 1));
                if (hand.lane.name.equals("shovel")) pack.put("stone_shovel", 1);
                SiteStage.kit(p, pack);
                var start = hand.lane.site.offset(9, 0, hand.item.equals("sand") ? 2 : 5);
                SiteStage.put(p, hand.lane.real ? Lane.ground(server.overworld(), start.getX(), start.getZ()) : start);
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var hand : hands) if (!hand.done) step(server, hand);
        if (!hands.stream().allMatch(h -> h.done)) return false;
        for (var hand : hands) {
            int got = hand.sand(server), there = hand.spent.entrySet().stream().filter(e -> !e.getKey().equals("out") && !e.getKey().equals("back")).mapToInt(Map.Entry::getValue).sum();
            LOG.info("LAB_RESULT scene=beach case={} item={} mined={} sand={} of {} ticks={} there={} each={} spent={} yields={} sunk={} hurt={}", hand.lane.name, hand.item, hand.mined(server), got, hand.wanted(), hand.ticks,
                    there, got == 0 ? 0 : there / got, hand.spent, hand.yields, hand.most, hand.hurt);
        }
        for (var hand : hands) {
            TwinStage.check(hand.most <= 60, hand.agent.alias() + ": eyes under water for " + hand.most + " ticks");
            TwinStage.check(hand.hurt == 0, hand.agent.alias() + ": hurt " + hand.hurt);
            TwinStage.check(REPORT || hand.sand(server) >= hand.wanted(), hand.agent.alias() + ": " + hand.sand(server) + " of " + hand.wanted() + " sand came home");
        }
        return true;
    }

    private void step(MinecraftServer server, Hand hand) {
        var p = SiteStage.player(server, hand.agent);
        TwinStage.check(p != null && p.isAlive(), hand.agent.alias() + " is gone");
        var tasks = StockProbe.tasks();
        if (hand.trip == null) {
            if (!p.onGround()) return;
            // What another resident would have told.
            tasks.claims().vision.forage.remember("sand", hand.lane.beach.getX() + (hand.lane.real ? 0 : 2), hand.lane.beach.getY() - 1, hand.lane.beach.getZ(), server.getTickCount());
            var trip = hand.trip = new MaterialTrip(tasks.claims(), p, hand.item, hand.due, hand.lane.site, hand.lane.site.offset(6, 6, 6));
            hand.health = p.getHealth();
            tasks.start(hand.agent, p, java.util.UUID.randomUUID(), new Errand(hand, trip), done -> hand.end = done);
            return;
        }
        hand.ticks++;
        hand.sunk = p.isUnderWater() ? hand.sunk + 1 : 0;
        hand.most = Math.max(hand.most, hand.sunk);
        hand.hurt += Math.max(0, hand.health - p.getHealth());
        hand.health = p.getHealth();
        hand.spent.merge(what(hand, p), 1, Integer::sum);
        var child = field(hand.trip, "child");
        if (child != hand.did) {
            hand.did = child;
            LOG.info("LAB_STEP case={} item={} tick={} at={} mined={} sand={} {} target={}", hand.lane.name, hand.item, hand.ticks, p.blockPosition().subtract(hand.lane.beach).toShortString(),
                    hand.mined(server), hand.sand(server), child == null ? "none" : child.getClass().getSimpleName(),
                    field(hand.trip, "target") instanceof OutcropSight.Find find ? find.pos().subtract(hand.lane.beach).toShortString() : "none");
        }
        if (hand.ticks % 200 == 0) LOG.info("LAB_NOW case={} item={} tick={} at={} mined={} sand={} {} {}", hand.lane.name, hand.item, hand.ticks, p.blockPosition().subtract(hand.lane.beach).toShortString(),
                hand.mined(server), hand.sand(server), hand.trip.detail(), hand.spent);
        if (hand.end == null && hand.ticks < LIMIT) return;
        hand.done = true;
        LOG.info("LAB_TRIP case={} item={} end={} ticks={} \"{}\"", hand.lane.name, hand.item, hand.end == null ? "limit" : hand.end.status(), hand.ticks, hand.trip.detail());
        if (hand.end == null) tasks.cancel(hand.agent, p);
    }

    /** What this tick went into. */
    private static String what(Hand hand, EntityPlayerMPFake p) {
        if (hand.trip.homebound()) return "back";
        if (hand.lane.far(p)) return "out";
        if (!(child(hand.trip) instanceof Skill skill)) return "look";
        if (skill instanceof Walk) return p.isInWater() ? "swim" : "walk";
        return skill.detail().startsWith("gathering") ? "gather" : skill.skillName();
    }

    private static Object child(MaterialTrip trip) { return field(trip, "child"); }

    private static Object field(MaterialTrip trip, String name) {
        try {
            var field = MaterialTrip.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(trip);
        } catch (ReflectiveOperationException none) {
            throw new AssertionError(none);
        }
    }

    /** Test staging only: the river first and the beach in front of it, flush with the ground around. */
    private static void beach(ServerLevel level, Lane lane) {
        for (int z = -ROWS / 2 - 8; z <= ROWS / 2 + 8; z++) for (int x = 0; x < DRY + SHELF.length + RIVER; x++) {
            boolean row = z >= -ROWS / 2 && z < ROWS / 2;
            if (!row && x < DRY) continue;
            int water = x < DRY ? 0 : row && x < DRY + SHELF.length ? SHELF[x - DRY] : 5;
            boolean sand = row && x < DRY + SHELF.length;
            var top = lane.beach.offset(x, -1, z);
            level.getChunk(top.getX() >> 4, top.getZ() >> 4);
            for (int y = 0; y < water + THICK; y++)
                level.setBlock(top.below(y), (y < water ? Blocks.WATER : sand ? Blocks.SAND : Blocks.DIRT).defaultBlockState(), 2 | 16);
        }
    }
}
