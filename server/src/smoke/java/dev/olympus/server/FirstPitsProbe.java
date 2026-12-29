package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The first stones for a house on generated ground: four of the crew with a wooden pickaxe each set out from the site for 64 cobblestones,
 * the way they do for the lodge, and whoever comes home sets out again. Two of them carry a bench and two sticks as well, and two have nothing
 * but the pickaxe. It measures when each load comes home, and how many stones are there after 1,500 and after 3,100 ticks, which are 2,400
 * and 4,000 at a lodge. Before that everybody has walked round the site, so that the crew knows the ground as it does then.
 * One turn for the lodge and one for each of two other places. {@code :server:smokeOrdinaryStudio -PsiteLab=FirstPitsProbe -PwildernessSeed=1},
 * with {@code -PlabShovel=true} for a wooden shovel in each pack, {@code -PlabCase=x,z;x,z} for the corners of other houses,
 * {@code -PlabHands=8 -PlabLoad=32} for more people with less each, {@code -PlabKits=true} for a bench and two sticks in every pack and {@code -PlabTicks=3100}. With {@code -PlabReport=true} it also logs how deep the rock lies round the site, which no resident is told.
 */
public final class FirstPitsProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final int HANDS = Integer.getInteger("olympus.test.labHands", 4), TIME = Integer.getInteger("olympus.test.labTicks", 3_100);
    private static final int LOAD = Integer.getInteger("olympus.test.labLoad", 64), EARLY = 1_500, WIDTH = 26, LENGTH = 14, HEIGHT = 13;
    /** When so many stones are at the site. */
    private static final int[] MARKS = {60, 100, 200, 300};
    private final int[] marks = {-1, -1, -1, -1};
    /** Ticks at each of the places round the site before anybody sets out. */
    private static final int LOOK = 40;

    private static final class Hand {
        final Agent agent;
        StoneTrip trip;
        Tasks.Completion end;
        int before, out, worn;
        Hand(Agent agent) { this.agent = agent; }
    }

    private final List<Hand> hands = Roster.SLOTS.subList(0, HANDS).stream().map(slot -> new Hand(new Agent(slot, slot))).toList();
    private final List<String> loads = new ArrayList<>();
    private final List<BlockPos> corners = new ArrayList<>();
    private BlockPos corner;
    private BlockPos site;
    private boolean called;
    private int waited, turn, looks, clock, home, early = -1, whole;

    public FirstPitsProbe() {
        for (var place : System.getProperty("olympus.test.labCase", "148,202;-160,90;90,330").split(";")) {
            var at = place.split(",");
            corners.add(new BlockPos(Integer.parseInt(at[0].trim()), 0, Integer.parseInt(at[1].trim())));
        }
    }

    @Override public int limit() { return corners.size() * (TIME + 1_000) + 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var hand : hands) command.accept("spawn " + hand.agent.alias());
            return false;
        }
        if (waited >= 0) {
            SiteStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, hands.stream().map(h -> h.agent).toList())) return false;
            waited = -1;
            for (var hand : hands) {
                command.accept("mode " + hand.agent.alias() + " manual");
                command.accept("combat " + hand.agent.alias() + " false");
            }
            server.tickRateManager().setTickRate(200);
            return false;
        }
        if (looks == 0) {
            corner = corners.get(turn);
            int x = corner.getX() + WIDTH / 2, z = corner.getZ() + LENGTH / 2;
            site = new BlockPos(x, ground(level, x, z), z);
            SiteStage.forget(StockProbe.tasks());
            StockProbe.tasks().claims().reserveYard(new AABB(corner.getX(), site.getY(), corner.getZ(), corner.getX() + WIDTH, site.getY() + HEIGHT, corner.getZ() + LENGTH));
            if (Boolean.getBoolean("olympus.test.labReport")) rock(level);
        }
        // Everybody sees the ground round the site from places on two rings, as after the first walks for wood.
        int places = 24, rounds = Math.ceilDiv(places, HANDS);
        if (looks < rounds * LOOK) {
            if (looks++ % LOOK == 0) for (int i = 0; i < HANDS; i++) {
                int n = (looks / LOOK * HANDS + i) % places;
                double angle = 2 * Math.PI * n / (places / 2), far = n < places / 2 ? 20 : 36;
                int x = site.getX() + (int) Math.round(far * Math.cos(angle)), z = site.getZ() + (int) Math.round(far * Math.sin(angle));
                SiteStage.put(SiteStage.player(server, hands.get(i).agent), new BlockPos(x, ground(level, x, z), z));
            }
            return false;
        }
        var tasks = StockProbe.tasks();
        if (clock++ == 0) for (int i = 0; i < HANDS; i++) {
            var p = SiteStage.player(server, hands.get(i).agent);
            var kit = new java.util.HashMap<>(i % 2 == 0 || Boolean.getBoolean("olympus.test.labKits") ? Map.of("bread", 16, "wooden_pickaxe", 1, "crafting_table", 1, "stick", 2) : Map.of("bread", 16, "wooden_pickaxe", 1));
            if (Boolean.getBoolean("olympus.test.labShovel")) kit.put("wooden_shovel", 1);
            SiteStage.kit(p, kit);
            int x = corner.getX() + 4 + 24 * i / HANDS, z = corner.getZ() + LENGTH + 2;
            SiteStage.put(p, new BlockPos(x, ground(level, x, z), z));
        }
        if (clock < 20) return false;
        for (var hand : hands) {
            var p = SiteStage.player(server, hand.agent);
            SiteStage.check(p != null && p.isAlive(), hand.agent.alias() + " did not come back");
            if (hand.trip == null) {
                if (hand.worn > 0) continue;
                hand.before = stones(p);
                hand.out = clock;
                hand.end = null;
                var trip = hand.trip = new StoneTrip(tasks.claims(), site, LOAD, () -> true, new PitPick(tasks));
                tasks.start(hand.agent, p, UUID.randomUUID(), trip, done -> { if (hand.trip == trip) hand.end = done; });
                continue;
            }
            if (clock % 100 == 0) LOG.info("LAB_NOW agent={} tick={} at={} stones={} {}", hand.agent.alias(), clock, p.blockPosition().toShortString(), stones(p), hand.trip.detail());
            if (hand.end == null) continue;
            int got = stones(p) - hand.before;
            home += got;
            for (int i = 0; i < MARKS.length; i++) if (marks[i] < 0 && home >= MARKS[i]) marks[i] = clock;
            whole += got >= LOAD / 2 ? 1 : 0;
            int pick = FieldTools.level(p, "pickaxe");
            // Nobody makes another one here. At a house somebody with wood does.
            if (pick == 0) hand.worn = clock;
            var line = "at=" + corner.getX() + "," + corner.getZ() + " tick=" + clock + " agent=" + hand.agent.alias() + " stones=" + got + " out=" + (clock - hand.out) + " pick=" + pick + " sticks=" + SchematicSupply.held(p).getOrDefault("stick", 0)
                    + " bench=" + SchematicSupply.held(p).getOrDefault("crafting_table", 0) + " \"" + hand.end.detail() + "\"";
            loads.add(line);
            LOG.info("LAB_LOAD {} at={}", line, p.blockPosition().toShortString());
            hand.trip = null;
        }
        if (clock == EARLY) early = home;
        if (clock < TIME) return false;
        for (var hand : hands) if (hand.trip != null) {
            var p = SiteStage.player(server, hand.agent);
            loads.add("at=" + corner.getX() + "," + corner.getZ() + " still out agent=" + hand.agent.alias() + " stones=" + (stones(p) - hand.before) + " out=" + (clock - hand.out) + " \"" + hand.trip.detail() + "\"");
            tasks.cancel(hand.agent, p);
        }
        loads.forEach(line -> LOG.info("LAB_RESULT scene=first-pits {}", line));
        LOG.info("LAB_RESULT scene=first-pits at={},{} hands={} load={} homeAt{}={} homeAt{}={} loadsOf32={} home60/100/200/300={}", corner.getX(), corner.getZ(), HANDS, LOAD, EARLY, early, TIME, home, whole, java.util.Arrays.toString(marks));
        java.util.Arrays.fill(marks, -1);
        loads.clear();
        for (var hand : hands) {
            hand.trip = null;
            hand.worn = 0;
        }
        looks = clock = home = whole = 0;
        early = -1;
        return ++turn >= corners.size();
    }

    private static int stones(EntityPlayerMPFake p) { return SchematicSupply.held(p).getOrDefault("cobblestone", 0); }

    private static int ground(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        // Under a tree the snow lies on its crown. Nobody is set down up there.
        var pos = new BlockPos.MutableBlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        while (pos.getY() > level.getMinY() && (level.getBlockState(pos.below()).is(net.minecraft.tags.BlockTags.LEAVES) || level.getBlockState(pos.below()).is(net.minecraft.tags.BlockTags.LOGS)
                || level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty() && level.getFluidState(pos.below()).isEmpty())) pos.move(0, -1, 0);
        return pos.getY();
    }

    /** For whoever reads the log: the height of the ground, and how many blocks of soil lie on the rock. w is water. */
    private void rock(ServerLevel level) {
        for (int z = site.getZ() - 54; z <= site.getZ() + 54; z += 3) {
            var line = new StringBuilder();
            for (int x = site.getX() - 54; x <= site.getX() + 54; x += 3) {
                int y = ground(level, x, z);
                boolean wet = !level.getFluidState(new BlockPos(x, y - 1, z)).isEmpty();
                int deep = 0;
                while (deep < 20 && !level.getBlockState(new BlockPos(x, y - 1 - deep, z)).is(Blocks.STONE)) deep++;
                line.append(wet ? " w" : " ").append(y).append(wet ? "" : ":" + deep);
            }
            LOG.info("LAB_ROCK z={} from x={}{}", z, site.getX() - 54, line);
            line.setLength(0);
            for (int x = site.getX() - 54; x <= site.getX() + 54; x += 9)
                line.append(' ').append(FieldOfView.id(level.getBlockState(new BlockPos(x, ground(level, x, z) - 1, z))));
            LOG.info("LAB_TOP z={} from x={}{}", z, site.getX() - 54, line);
        }
    }
}
