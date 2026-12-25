package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Splits the worker-ticks of one site by purpose and by how the job they belonged to ended. Looks at each worker once a
 * tick, right after its turn, the way the crew's own books do, and changes nothing.
 */
final class CrewClock {
    /** How a job ended. SCAFFOLD: no block of the house, but at least one of a pillar. NO_JOB: ticks between two jobs. */
    private enum End { PLACED, SCAFFOLD, HELPER, CLEANUP, NOTHING, NO_JOB, UNSETTLED }

    private static final class Hand {
        final Map<String, Integer> spent = new HashMap<>();
        Object job;
        int raised;
        String sourcing;
        int had, since;
        /** The last look into a furnace on this trip. */
        KilnMenu fire;
    }
    /** Trips for one item: how many, their ticks, how many put a load into a furnace, how many did neither that nor bring
     * any, and the pieces gained. */
    private static final class Errands { int trips, ticks, filled, empty, gained; }

    private final Map<Object, Hand> hands = new IdentityHashMap<>();
    private final Map<String, int[]> table = new HashMap<>();
    private final Map<String, Errands> errands = new HashMap<>();
    private final int[] jobs = new int[End.values().length], pillars = new int[End.values().length];
    private Set<BlockPos> stood = Set.of();
    private final int[] firewood = new int[3];
    private int ticks, interrupted;

    /** At most one pass over the crew and one over its standing scaffold. */
    void tick(SchematicBuild build, ServerLevel level) {
        ticks++;
        List<Object> members = TwinSitesProbe.field(SchematicBuild.class, build, "members");
        Collection<BlockPos> scaffold = TwinSitesProbe.field(SchematicBuild.class, build, "scaffold");
        BitSet done = TwinSitesProbe.field(SchematicBuild.class, build, "done");
        var fresh = scaffold.stream().filter(pos -> !stood.contains(pos)).toList();
        stood = new HashSet<>(scaffold);
        int wood = 0;
        for (var worker : members) if (!(boolean) get(worker, "ended") && firewood(worker)) wood++;
        if (wood > 0) firewood[Math.min(wood, firewood.length) - 1]++;
        for (var worker : members) {
            EntityPlayerMPFake p = get(worker, "body");
            if (p == null || (boolean) get(worker, "ended")) continue;
            var hand = hands.computeIfAbsent(worker, w -> new Hand());
            Object job = get(worker, "job");
            if (job != hand.job) {
                settle(hand, ending(hand.job, job, hand.raised, done, level));
                hand.job = job;
            }
            for (var pos : fresh) if (pos.getX() == p.getBlockX() && pos.getZ() == p.getBlockZ() && Math.abs(pos.getY() - p.getBlockY()) <= 2) hand.raised++;
            Agent agent = get(worker, "agent");
            String state = StockProbe.tasks().state(agent);
            if (!state.startsWith("building")) {
                interrupted++;
                hand.spent.merge("not on the site: " + plain(state), 1, Integer::sum);
                continue;
            }
            hand.spent.merge(purpose(worker, job), 1, Integer::sum);
            errand(hand, p, get(worker, "child") instanceof SiteErrand load ? load.load().work() + " " + load.load().item()
                    : get(worker, "fetching") ? get(worker, "sourcing") : null);
            Skill step = get(worker, "child");
            if (step instanceof SiteErrand) step = get(step, "child");
            if (step instanceof KilnVisit) hand.fire = get(step, "menu");
        }
    }

    private void errand(Hand hand, EntityPlayerMPFake p, String sourcing) {
        if (java.util.Objects.equals(sourcing, hand.sourcing)) return;
        if (hand.sourcing != null) {
            var trip = errands.computeIfAbsent(hand.sourcing, s -> new Errands());
            int gained = SchematicSupply.held(p).getOrDefault(item(hand.sourcing), 0) - hand.had;
            trip.trips++;
            trip.ticks += ticks - hand.since;
            boolean filled = hand.fire != null && (int) get(hand.fire, "put") > 0;
            if (filled) trip.filled++;
            if (gained > 0) trip.gained += gained;
            else if (!filled) trip.empty++;
        }
        hand.fire = null;
        hand.sourcing = sourcing;
        hand.since = ticks;
        hand.had = sourcing == null ? 0 : SchematicSupply.held(p).getOrDefault(item(sourcing), 0);
    }

    private static String item(String errand) { return errand.substring(errand.indexOf(' ') + 1); }

    private static End ending(Object job, Object next, int raised, BitSet done, ServerLevel level) {
        if (job == null) return End.NO_JOB;
        String kind = kind(job);
        int target = TwinSitesProbe.field(job.getClass(), job, "target");
        BlockPos pos = TwinSitesProbe.field(job.getClass(), job, "pos");
        if (kind.equals("PLACE")) return done.get(target) ? End.PLACED
                : next != null && !kind(next).equals("PLACE") ? End.HELPER : raised > 0 ? End.SCAFFOLD : End.NOTHING;
        boolean empty = level.getBlockState(pos).isAir();
        if (kind.equals("FILL") || kind.equals("TEMP")) return empty ? raised > 0 ? End.SCAFFOLD : End.NOTHING : End.HELPER;
        return empty ? End.CLEANUP : raised > 0 ? End.SCAFFOLD : End.NOTHING;
    }

    private void settle(Hand hand, End end) {
        jobs[end.ordinal()]++;
        pillars[end.ordinal()] += hand.raised;
        hand.spent.forEach((purpose, spent) -> table.computeIfAbsent(purpose, s -> new int[End.values().length])[end.ordinal()] += spent);
        hand.spent.clear();
        hand.raised = 0;
    }

    /** The same order of questions as the crew's own tally, with the reason behind each use. */
    private static String purpose(Object worker, Object job) {
        Skill child = get(worker, "child");
        String kind = job == null ? "no job" : kind(job), sourcing = get(worker, "sourcing"), reason = plain(get(worker, "reason"));
        if (child instanceof SchematicBuild.SchematicPillar pillar) return "CLIMB " + (pillar.down ? "down" : (boolean) get(worker, "looking") ? "up to look" : "up to place");
        if (child instanceof SchematicBreak) return "CUT " + kind;
        if (child instanceof SiteErrand errand) return "ERRAND " + errand.load().work() + " " + errand.load().item() + " by " + errand.skillName();
        if (child != null && (boolean) get(worker, "fetching")) return "FETCH " + sourcing + " by " + child.getClass().getSimpleName()
                + (child instanceof MaterialTrip trip ? " for " + trip.item() : "");
        if (child instanceof Walk || child != null && (child.getClass().getSimpleName().equals("Hop") || child.getClass().getSimpleName().equals("Follow"))) {
            if (job == null) return "WALK no job: " + reason;
            if (!kind.equals("PLACE")) return "WALK to " + kind;
            return get(worker, "pending") != null ? "WALK to pillar base" : get(worker, "aim") != null ? "WALK to stance" : "WALK other: " + reason;
        }
        if (child != null) return "LOOK " + child.getClass().getSimpleName();
        return job != null ? "AIM " + kind : "WAIT " + reason;
    }

    /** On a way to the trees for a furnace. */
    private static boolean firewood(Object worker) {
        Skill child = get(worker, "child");
        if (child instanceof SiteErrand errand) return errand.load().work() == SupplyPlan.Work.SMELT
                && SiteWood.trip(TwinSitesProbe.<Skill>field(SiteErrand.class, errand, "child"));
        SiteKiln.Step kiln = get(worker, "kiln");
        return kiln != null && child != null && child == kiln.skill() && (boolean) get(worker, "fetching") && SiteWood.trip(child);
    }

    private static String kind(Object job) { return String.valueOf(TwinSitesProbe.<Object>field(job.getClass(), job, "kind")); }

    static String plain(String text) {
        String first = text == null ? "" : text.split(" · ")[0].replaceAll("-?\\d+(, -?\\d+)*", "*");
        return first.length() > 48 ? first.substring(0, 48) : first;
    }

    private static <T> T get(Object worker, String name) { return TwinSitesProbe.field(worker.getClass(), worker, name); }

    /** The worker-ticks seen here against the crew's own count. The two must agree. */
    String check(SchematicBuild build) {
        int all = table.values().stream().mapToInt(row -> java.util.Arrays.stream(row).sum()).sum()
                + hands.values().stream().flatMap(hand -> hand.spent.values().stream()).mapToInt(n -> n).sum(), own = 0;
        for (var use : SiteStats.Use.values()) own += build.stats().spent(use);
        return "ticks=" + ticks + " workerTicks=" + all + " offSite=" + interrupted + " crewsOwnBooks=" + own;
    }

    /** The whole split. Jobs still running are booked as UNSETTLED, so this is for the end of a scene. */
    List<String> lines(SchematicBuild build) {
        hands.values().forEach(hand -> settle(hand, End.UNSETTLED));
        var lines = new ArrayList<String>();
        lines.add(check(build));
        lines.add("wood for the fire, ticks with one, two, three or more out for it: " + java.util.Arrays.toString(firewood));
        lines.add("ends " + ends(jobs) + " pillarBlocks " + ends(pillars));
        table.entrySet().stream().sorted(Comparator.comparingInt(e -> -java.util.Arrays.stream(e.getValue()).sum())).limit(48)
                .forEach(e -> lines.add("row " + java.util.Arrays.stream(e.getValue()).sum() + " | " + e.getKey() + " | " + ends(e.getValue())));
        errands.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue().ticks)).forEach(e -> lines.add("errand " + e.getKey() + " trips="
                + e.getValue().trips + " ticks=" + e.getValue().ticks + " filled=" + e.getValue().filled + " empty=" + e.getValue().empty + " gained=" + e.getValue().gained));
        return lines;
    }

    private static String ends(int[] row) {
        return java.util.Arrays.stream(End.values()).map(end -> end.name().toLowerCase(java.util.Locale.ROOT) + "=" + row[end.ordinal()]).collect(Collectors.joining(" "));
    }
}
