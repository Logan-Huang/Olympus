package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Which free resident should help at which building site, and which helper another site waits for. The sites say what they
 * can use at this moment. Nobody gets a lasting job here: every answer holds for one decision round.
 * Bounded by the residents times the running sites, both of them at most a few dozen.
 */
final class CrewBalance {
    /** Open cells that keep one builder busy. With fewer to choose from they stand in each other's way. */
    static final int CELLS = 3;
    /** Missing blocks one supplier brings from one trip. */
    static final int LOAD = 32;
    /** Logs one of them brings, three trees. A log takes a person about as long as three stones. */
    static final int LOGS = 16;
    /** Columns of the plan for each builder. A cottage of 7 x 7 has room for seven. */
    static final int ROOM = 8;
    /** Ticks without a turn, for example in a fight or over a meal, then ticks without a turn until somebody else may fill in. */
    static final int AWAY = 40, GONE = 400;
    /** Ticks on duty with nothing to do. */
    static final int IDLE = 60;
    /** After somebody left for want of work, the site asks nobody for this long. */
    static final int QUIET = 200;

    enum State { WORKING, SUPPLYING, IDLE, AWAY, GONE }

    /** Fighting, eating or hiding is not idleness, and neither is a trip for blocks. */
    static State state(int now, int turn, int worked, boolean supplying) {
        if (now - turn > GONE) return State.GONE;
        if (now - turn > AWAY) return State.AWAY;
        if (supplying) return State.SUPPLYING;
        return now - worked > IDLE ? State.IDLE : State.WORKING;
    }

    /**
     * What a site can use now.
     * @param area columns of the plan
     * @param limit most residents a site takes at all
     * @param open unclaimed cells that could be filled now by the block they take, "" for work without a block
     * @param due blocks the whole plan still takes
     * @param held blocks in the packs of the crew
     * @param quiet somebody left just now because there was nothing to do
     * @param trips loads of raw material for the whole plan that nobody has or is out for, see {@link #trips}
     */
    record Site(int area, int limit, Map<String, Integer> open, Map<String, Integer> due, Map<String, Integer> held,
                Map<State, Integer> crew, boolean quiet, int trips) {
        Site(int area, int limit, Map<String, Integer> open, Map<String, Integer> due, Map<String, Integer> held,
             Map<State, Integer> crew, boolean quiet) { this(area, limit, open, due, held, crew, quiet, 0); }

        private int count(State... states) {
            int sum = 0;
            for (var state : states) sum += crew.getOrDefault(state, 0);
            return sum;
        }

        int hands() { return count(State.WORKING, State.SUPPLYING, State.IDLE, State.AWAY); }

        /** Cells whose block somebody here has. */
        int placeable() {
            int sum = 0;
            for (var cell : open.entrySet()) sum += cell.getKey().isEmpty() ? cell.getValue()
                    : Math.min(cell.getValue(), held.getOrDefault(cell.getKey(), 0));
            return sum;
        }

        /** Blocks of one kind nobody here has, though there is a place for them now. */
        int lacking(String item) {
            return item.isEmpty() || !open.containsKey(item) ? 0
                    : Math.max(0, due.getOrDefault(item, 0) - held.getOrDefault(item, 0));
        }

        int most() { return Math.min(limit, Math.max(CrewOrder.MIN + 1, Math.ceilDiv(area, ROOM))); }

        /** How many more this site can keep busy. Where most of the crew is idle, the open cells are not for the taking. */
        int room() {
            int places = Math.ceilDiv(placeable() + count(State.WORKING), CELLS), loads = 0;
            for (var item : open.keySet()) loads += Math.ceilDiv(lacking(item), LOAD);
            // Empty hands go for the courses above, too. Those who are out already are not among the trips that are left.
            int more = Math.max(0, places - count(State.WORKING, State.AWAY, State.IDLE)) + Math.max(trips, loads - count(State.SUPPLYING));
            int idle = count(State.IDLE), busy = count(State.WORKING, State.SUPPLYING);
            if (quiet) more = 0;
            // Fresh eyes may see a way to what the whole crew gave up on. One at a time.
            else if (idle > 0 && idle >= busy) more = busy == 0 && placeable() > 0 ? 1 : 0;
            // Whoever is out for a load does not stand in anybody's way, as long as there are loads to bring.
            int beside = trips > 0 ? count(State.SUPPLYING) + trips : 0;
            return Math.clamp(Math.max(more, CrewOrder.MIN - hands()), 0, Math.max(0, Math.min(limit, most() + beside) - hands()));
        }

        /** How many blocks of this pack the site waits for. */
        int waitsFor(Map<String, Integer> pack) {
            int sum = 0;
            for (var item : open.keySet()) sum += Math.min(lacking(item), pack.getOrDefault(item, 0));
            return sum;
        }

        /** Somebody who brings what is missing is welcome beside idle hands, as long as there is a place to stand. */
        boolean welcomes(Map<String, Integer> pack) {
            return waitsFor(pack) > 0 && hands() - count(State.IDLE) < most();
        }

        /** An idle carrier can help a quiet site even while the individual cells are
         * claimed or resting. Leave active helpers and full or closed sites alone. */
        CrewStock.Inputs inputs() {
            if (hands() >= most() || open.isEmpty() || open.size() == 1 && open.containsKey(""))
                return new CrewStock.Inputs(0, 0, 0, 0);
            return CrewStock.inputs(due, held);
        }

        /** This site has enough without this pack of what the other one waits for. */
        private boolean spares(Map<String, Integer> pack, Site other) {
            for (var item : other.open().keySet()) {
                int left = due.getOrDefault(item, 0);
                if (item.equals("white_wool") && pack.getOrDefault(item, 0) > 0) {
                    int stairs = held.getOrDefault("white_wool_stairs", 0) - pack.getOrDefault("white_wool_stairs", 0);
                    left += CrewStock.stairWool(due, Math.max(0, stairs));
                }
                if (other.lacking(item) > 0 && left > 0 && held.getOrDefault(item, 0) - pack.getOrDefault(item, 0) < left) return false;
            }
            return true;
        }
    }

    /** How many hands it takes to bring this raw material, each with one load. A small rest goes along with another load. */
    static int trips(Map<String, Integer> raw) {
        double sum = 0;
        for (var due : raw.entrySet()) sum += Math.max(0, due.getValue()) / (double) (due.getKey().endsWith("_log") ? LOGS : LOAD);
        return (int) Math.ceil(sum);
    }

    /** Somebody without a job. {@code blocks} has the way to each site in the order of the sites, -1 if it failed or there was nothing to do just now. */
    record Free<T>(T who, Map<String, Integer> pack, int[] blocks) {}
    /** A helper on one of the sites. {@code called} leaves as soon as the block in hand is placed. */
    record Helper<T>(T who, int site, State state, boolean called, Map<String, Integer> pack) {}
    record Offer<T>(T who, int site) {}

    /**
     * Every sensible pair, the best first. Try them in this order, start with the first that works and ask again.
     * Missing blocks come before hands. The site that needs the fewest hands is next, so a small one is never left waiting
     * for a large one, and it is full after a few. Equal pairs keep the order of the residents.
     */
    static <T> List<Offer<T>> offers(List<Site> sites, List<Free<T>> residents) {
        return offers(sites, residents, who -> false);
    }

    static <T> List<Offer<T>> offers(List<Site> sites, List<Free<T>> residents, Predicate<T> idle) {
        record Pair<T>(Offer<T> offer, int brings, int room, int far, double demand) {}
        var pairs = new ArrayList<Pair<T>>();
        for (int s = 0; s < sites.size(); s++) {
            var site = sites.get(s);
            int room = site.room();
            var inputs = site.inputs();
            double demand = CrewOrder.volunteerDemand(site.area(), 1, site.open().values().stream().mapToInt(Integer::intValue).sum(),
                    site.crew().values().stream().mapToInt(Integer::intValue).sum());
            for (var resident : residents) {
                if (resident.blocks()[s] < 0) continue;
                int brings = site.welcomes(resident.pack()) ? site.waitsFor(resident.pack()) : 0;
                // Only free offers use ingredient demand. Never recall a worker from another
                // project or interrupt a timber survey merely to borrow its inputs.
                if (inputs.missing() && idle.test(resident.who()))
                    brings += inputs.brings(resident.pack(), site.lacking("white_wool"));
                if (brings > 0 || room > 0) pairs.add(new Pair<>(new Offer<>(resident.who(), s), brings, room, resident.blocks()[s] / 32, demand));
            }
        }
        pairs.sort(Comparator.comparingInt((Pair<T> p) -> -p.brings()).thenComparingInt(Pair::room).thenComparingInt(Pair::far)
                .thenComparingDouble(p -> -p.demand()));
        return pairs.stream().map(Pair::offer).toList();
    }

    /**
     * Helpers to call away from their site because another one waits for what they carry, at most one for each site.
     * A supplier under way, a fighter and somebody whose own site needs the same blocks stay.
     */
    static <T> List<T> calls(List<Site> sites, List<Helper<T>> helpers, List<Free<T>> residents) {
        var called = new ArrayList<T>();
        var gone = new HashSet<T>();
        for (int s = 0; s < sites.size(); s++) {
            var site = sites.get(s);
            int from = s;
            // Somebody is on the way already, or free to go.
            if (residents.stream().anyMatch(r -> r.blocks()[from] >= 0 && site.waitsFor(r.pack()) > 0)
                    || helpers.stream().anyMatch(h -> h.called() && site.waitsFor(h.pack()) > 0)) continue;
            helpers.stream().filter(h -> h.site() != from && !gone.contains(h.who()) && (h.state() == State.WORKING || h.state() == State.IDLE)
                            && site.welcomes(h.pack()) && sites.get(h.site()).spares(h.pack(), site))
                    .max(Comparator.comparingInt(h -> site.waitsFor(h.pack()))).ifPresent(h -> {
                        gone.add(h.who());
                        called.add(h.who());
                    });
        }
        return called;
    }

    /**
     * One decision round over the running drawings: the sites to try for each free resident, best first. Helpers another
     * site waits for are told to finish and leave. Server thread only.
     */
    static Map<Agent, List<ConstructionJob>> round(List<SchematicBuild> builds, Map<Agent, EntityPlayerMPFake> residents, int now) {
        return round(builds, residents, now, agent -> false);
    }

    static Map<Agent, List<ConstructionJob>> round(List<SchematicBuild> builds, Map<Agent, EntityPlayerMPFake> residents,
                                                   int now, Predicate<Agent> idle) {
        var offers = new LinkedHashMap<Agent, List<ConstructionJob>>();
        if (builds.isEmpty()) return offers;
        var sites = builds.stream().map(SchematicBuild::need).toList();
        // Nobody opens a pack unless a site waits for something.
        boolean packs = sites.stream().anyMatch(site -> site.inputs().missing()
                || site.open().keySet().stream().anyMatch(item -> site.lacking(item) > 0));
        var free = new ArrayList<Free<Agent>>();
        residents.forEach((agent, p) -> free.add(new Free<>(agent, packs ? SchematicSupply.held(p) : Map.of(),
                builds.stream().mapToInt(build -> build.approaches.ready(agent, now) && build.idled.ready(agent, now) ? build.away(p.blockPosition()) : -1).toArray())));
        if (packs && builds.size() > 1) {
            var helpers = new ArrayList<Helper<Agent>>();
            for (int s = 0; s < builds.size(); s++) helpers.addAll(builds.get(s).helpers(s));
            for (var agent : calls(sites, helpers, free)) for (var build : builds) build.call(agent);
        }
        for (var offer : offers(sites, free, idle)) offers.computeIfAbsent(offer.who(), who -> new ArrayList<>()).add(builds.get(offer.site()));
        return offers;
    }
}
