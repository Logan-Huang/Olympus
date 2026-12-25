package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * An order the way its owner lives through it, from the answer in chat to the tidy house. Counts for every stretch how many
 * residents are at work on the house and what everybody else does meanwhile. Looks at each resident once a tick and changes
 * nothing. The builders' own time is split further by {@link CrewClock}.
 */
final class OrderTimeline {
    /** The stretches in the order they end. SITE: no place yet. WALK: nobody there yet. */
    enum Stage { SITE, WALK, SURVEY, GROUND, FIRST_TENTH, QUARTER, HALF, THREE_QUARTERS, NINE_TENTHS, LAST_BLOCK, TIDY }

    private static final class Stretch {
        int from = -1, ticks, builders, fewest = Integer.MAX_VALUE, most;
        double mspt;
        final Map<String, Integer> others = new HashMap<>();
    }

    private final Map<Stage, Stretch> stretches = new TreeMap<>();
    private final CrewClock clock = new CrewClock();
    private final Logger log;
    private final int asked;
    private Stage last;
    /** How many tenths of the crew have been at work together so far. */
    private int arrived;

    OrderTimeline(Logger log, int asked) {
        this.log = log;
        this.asked = asked;
    }

    /** One look at each of at most twenty-five residents. */
    void tick(int tick, List<Agent> crew, Function<Agent, EntityPlayerMPFake> body, Function<Agent, String> state,
              SchematicBuild build, BaseProject house, ServerLevel world) {
        var stage = build != null ? stage(build) : house != null ? stage(house) : Stage.SITE;
        // A stretch that was over stays over. Blocks lost to a creeper do not turn the clock back.
        if (last != null && stage.compareTo(last) < 0) stage = last;
        if (stage != last) {
            log.info("ORDINARY stretch tick={} since_order={} {}{}", tick, tick - asked, last == null ? "" : last + " -> ", stage);
            last = stage;
        }
        var stretch = stretches.computeIfAbsent(stage, s -> new Stretch());
        if (stretch.from < 0) stretch.from = tick - asked;
        stretch.ticks++;
        stretch.mspt += world.getServer().getAverageTickTimeNanos() / 1e6;
        int builders = 0;
        for (var agent : crew) {
            var p = body.apply(agent);
            String doing = p == null ? "absent" : state.apply(agent);
            boolean onSite = build != null ? build.working(agent) || build.volunteers(agent) : house != null && house.working(agent);
            if (onSite && p != null) builders++;
            // What keeps a builder away from the site counts as well, a fight or a meal.
            if (!onSite || build != null && !doing.startsWith("building"))
                stretch.others.merge((onSite ? "[crew] " : "") + CrewClock.plain(doing), 1, Integer::sum);
        }
        for (int tenths : new int[] {5, 8, 10}) if (tenths > arrived && builders * 10 >= tenths * crew.size()) {
            arrived = tenths;
            log.info("ORDINARY arrived since_order={} builders={}/{}", tick - asked, builders, crew.size());
        }
        stretch.builders += builders;
        stretch.fewest = Math.min(stretch.fewest, builders);
        stretch.most = Math.max(stretch.most, builders);
        if (build != null) clock.tick(build, world);
    }

    private static Stage stage(SchematicBuild build) {
        if (TwinSitesProbe.field(SchematicBuild.class, build, "level") == null) return Stage.WALK;
        if (!TwinSitesProbe.<Boolean>field(SchematicBuild.class, build, "scannedAll")) return Stage.SURVEY;
        return stage(build.verified() - build.prefilled(), build.total() - build.prefilled());
    }

    private static Stage stage(int done, int total) {
        if (done >= total) return Stage.TIDY;
        if (done <= 0) return Stage.GROUND;
        return done * 10 < total ? Stage.FIRST_TENTH : done * 4 < total ? Stage.QUARTER : done * 2 < total ? Stage.HALF
                : done * 4 < total * 3 ? Stage.THREE_QUARTERS : done * 10 < total * 9 ? Stage.NINE_TENTHS : Stage.LAST_BLOCK;
    }

    private static Stage stage(BaseProject house) {
        if (house.placed() > 0) return stage(house.placed(), house.total());
        String status = house.status();
        return status.contains(" survey ") ? Stage.WALK : status.contains(" grade ") ? Stage.SURVEY : Stage.GROUND;
    }

    void report(SchematicBuild build) {
        for (var entry : stretches.entrySet()) {
            var s = entry.getValue();
            int away = s.others.values().stream().mapToInt(n -> n).sum();
            log.info("ORDINARY timeline {} from={} ticks={} builders={} ({} to {}) elsewhere={} mspt={}", entry.getKey(), s.from, s.ticks,
                    round(s.builders, s.ticks), s.fewest, s.most, round(away, s.ticks), round(s.mspt, s.ticks));
            log.info("ORDINARY timeline {} others {}", entry.getKey(), s.others.entrySet().stream()
                    .sorted(Comparator.comparingInt(e -> -e.getValue())).limit(14)
                    .map(e -> e.getKey() + "=" + round(e.getValue(), s.ticks)).collect(Collectors.joining(" | ")));
        }
        if (build != null) clock.lines(build).forEach(line -> log.info("ORDINARY clock {}", line));
    }

    private static String round(double sum, int ticks) { return String.format(java.util.Locale.ROOT, "%.1f", sum / Math.max(1, ticks)); }
}
