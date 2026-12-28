package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Where the ticks go between the order and the arrival of those who are down in the mine: for every kind of step how long it took, how many cells it brought and
 * how many of its ticks the body stood still. One look at each of at most 25 residents a tick. It changes nothing.
 */
final class HomeSplit {
    /** Whoever is this low at the order comes up a stair. */
    private static final int DOWN = 50;
    /** The grass at the house lies some blocks higher than this. */
    private static final int GRASS = 58, DAY = 10;
    /** So near to the middle of the house somebody is at the site. */
    private static final int YARD = 24;
    private static final double STILL = 0.03;

    private static final class Part {
        int ticks, cells, rise, still, air;
        void add(Part o) { ticks += o.ticks; cells += o.cells; rise += o.rise; still += o.still; air += o.air; }
        @Override public String toString() { return ticks + "t/" + cells + "c/" + rise + "up/" + still + "still/" + air + "air"; }
    }

    private static final class Way {
        final Map<String, Part> parts = new HashMap<>();
        BlockPos on;
        double x, y, z;
        int from, up = -1, under;
        boolean over, there;
        /** The climb of the last tick, or null, and how far the body has dropped so far. */
        String climb;
        double drop;
    }

    private final Logger log;
    private final Map<String, Way> ways = new HashMap<>();
    private final Map<String, Part> all = new HashMap<>();

    HomeSplit(Logger log) { this.log = log; }

    void look(String who, EntityPlayerMPFake p, String state, BlockPos site, int tick) {
        var way = ways.get(who);
        if (way == null) {
            ways.put(who, way = new Way());
            way.there = way.over = p.getBlockY() > DOWN;
            way.from = tick;
            way.on = p.blockPosition();
            way.y = p.getY();
        } else if (!way.over) {
            if (state.startsWith("building")) {
                way.over = true;
                log.info("HOME split agent={} ticks={} up={} underwater={} at={} {}", who, tick - way.from, way.up, way.under, p.blockPosition().toShortString(), text(way.parts));
                way.parts.forEach((kind, part) -> all.computeIfAbsent(kind, k -> new Part()).add(part));
            } else {
                var part = way.parts.computeIfAbsent(kind(state), k -> new Part());
                part.ticks++;
                if (p.isUnderWater()) way.under++;
                if (way.up < 0 && p.onGround() && p.getBlockY() >= GRASS && p.level().getBrightness(net.minecraft.world.level.LightLayer.SKY, p.blockPosition()) >= DAY) way.up = tick - way.from;
                if (!p.onGround()) part.air++;
                if (Math.abs(p.getX() - way.x) + Math.abs(p.getY() - way.y) + Math.abs(p.getZ() - way.z) < STILL) part.still++;
                if (p.onGround() && !p.blockPosition().equals(way.on)) {
                    part.cells++;
                    part.rise += p.getBlockY() - way.on.getY();
                    way.on = p.blockPosition();
                }
            }
        }
        int sky = p.level().getBrightness(net.minecraft.world.level.LightLayer.SKY, p.blockPosition());
        var climb = climb(state) ? state.replaceAll(" · .*", "") : null;
        if (way.climb != null && climb == null)
            log.info("HOME climb agent={} ticks={} ends={} at={} sky={} hp={} then=\"{}\"", who, tick - way.from, way.climb, p.blockPosition().toShortString(), sky, p.getHealth(), state);
        way.climb = climb;
        double fell = way.y - p.getY();
        if (fell > 0 && !p.onGround() && !p.isInWater() && !p.onClimbable()) way.drop += fell;
        else {
            if (way.drop + Math.max(0, fell) > 3 && !p.isInWater() && !p.onClimbable())
                log.info("HOME fall agent={} ticks={} blocks={} at={} sky={} hp={} state=\"{}\"", who, tick - way.from, Math.round(way.drop + Math.max(0, fell)), p.blockPosition().toShortString(), sky, p.getHealth(), state);
            way.drop = 0;
        }
        if (!way.there && site != null && p.blockPosition().distSqr(site) <= YARD * YARD) {
            way.there = true;
            log.info("HOME there agent={} ticks={} up={} underwater={} state=\"{}\"", who, tick - way.from, way.up, way.under, state);
        }
        way.x = p.getX();
        way.y = p.getY();
        way.z = p.getZ();
    }

    void report() {
        ways.forEach((who, way) -> { if (!way.over) log.info("HOME never agent={} up={} underwater={} {}", who, way.up, way.under, text(way.parts)); });
        log.info("HOME all arrived={} {}", ways.values().stream().filter(way -> way.over && !way.parts.isEmpty()).count(), text(all));
    }

    static boolean climb(String state) {
        return state.startsWith("returning from the mine") || state.startsWith("returning to the surface") || state.startsWith("hauling mining supplies home")
                || state.startsWith("following the stairs home");
    }

    /** The step without its places and numbers. What stands before "steps" is the job, the same for the whole way. */
    static String kind(String state) {
        int at = state.lastIndexOf(" steps");
        var job = state.startsWith("returning from the mine") ? "" : state.split(" · ")[0].replaceAll("[0-9-].*", "").strip() + ": ";
        var step = at < 0 ? "" : state.substring(at + 6).replaceAll("(-?\\d|\\bAI\\.).*", "").strip();
        return job + (step.isEmpty() ? "-" : step);
    }

    private static String text(Map<String, Part> parts) {
        return parts.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue().ticks)).map(e -> "[" + e.getKey() + "] " + e.getValue()).collect(Collectors.joining(" | "));
    }
}
