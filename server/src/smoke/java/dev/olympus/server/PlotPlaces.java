package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where a lodge would go if the owner stood somewhere else, {@code -PhouseBoot=plots}: after the ten minutes of play before the order it asks the
 * plot search once from every sixth block within 48 of the owner's place, looking all four ways, and orders nothing. Each time with the map as
 * it was, which knows nothing of the ground under crowns, and with what the crew has seen there. Hundreds of cases from one start, but of one
 * world and one ten minutes. The real ground is read for the log only. At the end the world is saved as with {@code houseBoot=order}, for houses
 * that begin there with and without the ground under crowns. {@code -PhouseBoot=ordered -PhousePlots=true} asks once more from such a world.
 */
final class PlotPlaces {
    private static final int FAR = 48, STEP = 6;
    private static final Set<String> GROUND = Set.of("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "moss_block", "mud", "stone", "andesite",
            "diorite", "granite", "gravel", "sand", "sandstone", "snow_block");

    private record Answer(String kind, StudioSite.Place place, int away) {}

    private final Logger log;
    private final ServerLevel world;
    private final AgentManager manager;
    private final LiveSnapshot live;
    private final int w, l, stones;
    private final BlockPos owner;
    private final List<BlockPos> stands = new ArrayList<>();
    private final Map<String, DistrictLayout.Under> maps = new LinkedHashMap<>();
    private final Map<String, List<Answer>> answers = new LinkedHashMap<>();
    /** Nanoseconds of each turn, for each map. */
    private final Map<String, List<Long>> times = new HashMap<>();
    private final List<HousePlace> asked = new ArrayList<>();
    private final Map<Long, Integer> ground = new HashMap<>();
    private int next;

    PlotPlaces(Logger log, ServerLevel world, AgentManager manager, LiveSnapshot live, LandMap land, BlockPos owner, int w, int l, int stones) {
        this.log = log;
        this.world = world;
        this.manager = manager;
        this.live = live;
        this.owner = owner;
        this.w = w;
        this.l = l;
        this.stones = stones;
        maps.put("today", (x, z, crown) -> DistrictLayout.UNKNOWN);
        maps.put("seen", land::under);
        maps.keySet().forEach(name -> {
            answers.put(name, new ArrayList<>());
            times.put(name, new ArrayList<>());
        });
        for (int dx = -FAR; dx <= FAR; dx += STEP) for (int dz = -FAR; dz <= FAR; dz += STEP) {
            if (dx * dx + dz * dz > FAR * FAR) continue;
            int x = owner.getX() + dx, z = owner.getZ() + dz, y = ground(x, z);
            var under = world.getBlockState(new BlockPos(x, y - 1, z));
            if (world.getFluidState(new BlockPos(x, y - 1, z)).isEmpty() && GROUND.contains(BuiltInRegistries.BLOCK.getKey(under.getBlock()).getPath())) stands.add(new BlockPos(x, y, z));
        }
        stands.addFirst(owner);
    }

    private int ground(int x, int z) {
        return ground.computeIfAbsent((long) x << 32 | z & 0xffffffffL, ignored -> {
            world.getChunk(x >> 4, z >> 4);
            return PlotMap.ground(world, x, z);
        });
    }

    /** One place a tick. True at the end. */
    boolean tick() {
        if (next < stands.size()) {
            for (var facing : Direction.Plane.HORIZONTAL) ask(new HousePlace(stands.get(next), facing, false));
            next++;
            return false;
        }
        report();
        return true;
    }

    private void ask(HousePlace place) {
        asked.add(place);
        // The first to ask pays for what both have to load.
        var names = new ArrayList<>(maps.keySet());
        if (asked.size() % 2 == 0) java.util.Collections.reverse(names);
        names.forEach(name -> answers.get(name).add(answer(place, maps.get(name), times.get(name))));
        if (!place.stand().equals(owner)) return;
        maps.keySet().forEach(name -> log.info("PLOTS owner facing={} map={} {}", place.facing(), name, answers.get(name).getLast()));
    }

    private Answer answer(HousePlace place, DistrictLayout.Under map, List<Long> turns) {
        var stand = place.stand();
        var ahead = place.ahead(w, l);
        var chart = live.districtChart(map);
        List<StudioSite.Area> built = call("builtUp");
        StudioSite.Allowed allowed = call("allowed", stand.getY());
        var search = new StudioSite.Search(chart, stand.getX(), stand.getY(), stand.getZ(), ahead.getX(), ahead.getZ(), w, l, stones, built, allowed);
        for (boolean done = false; !done; ) {
            long began = System.nanoTime();
            done = search.within(2_000_000);
            turns.add(System.nanoTime() - began);
        }
        var best = search.place();
        if (best != null) {
            var middle = HousePlace.middle(best.origin(), w, l);
            return new Answer(search.wide() ? "wide" : "near", best, (int) Math.round(Math.hypot(middle.getX() - ahead.getX(), middle.getZ() - ahead.getZ())));
        }
        var spot = StudioSite.here(chart, stand.getY(), ahead.getX(), ahead.getZ(), w, l, built, allowed);
        return new Answer(spot.trouble() == null ? "unmapped" : "refused", null, 0);
    }

    /** Cells to dig off and to fill up on the real ground for a floor whose blocks lie at this height. */
    private int earth(int x0, int y, int z0) {
        int sum = 0;
        for (int x = x0; x < x0 + w; x++) for (int z = z0; z < z0 + l; z++) {
            int feet = ground(x, z);
            sum += feet > y ? feet - y : y - feet;
        }
        return sum;
    }

    private int earth(Answer answer) { return earth(answer.place().origin().x(), answer.place().origin().y(), answer.place().origin().z()); }

    /** The house right in front, its floor level with the ground under the owner's feet: what happens without a plot. */
    private int front(HousePlace place) {
        var corner = HousePlace.corner(place.ahead(w, l).below(), w, l);
        return earth(corner.getX(), corner.getY(), corner.getZ());
    }

    private void report() {
        var before = answers.get("today");
        answers.forEach((name, all) -> {
            var kinds = new LinkedHashMap<String, Integer>(Map.of("near", 0, "wide", 0, "unmapped", 0, "refused", 0));
            all.forEach(a -> kinds.merge(a.kind(), 1, Integer::sum));
            List<Integer> front = new ArrayList<>(), found = new ArrayList<>(), away = new ArrayList<>(), crowns = new ArrayList<>(), was = new ArrayList<>(), is = new ArrayList<>();
            int moved = 0;
            for (int i = 0; i < all.size(); i++) {
                var a = all.get(i);
                var b = before.get(i);
                if (a.place() == null) continue;
                if (b.kind().equals("unmapped")) {
                    front.add(front(asked.get(i)));
                    found.add(earth(a));
                    away.add(a.away());
                    crowns.add(a.place().crowns());
                } else if (b.place() != null) {
                    was.add(earth(b));
                    is.add(earth(a));
                    if (!a.place().origin().equals(b.place().origin())) moved++;
                }
            }
            int none = kinds.get("unmapped") + kinds.get("refused");
            var turns = times.get(name).stream().mapToLong(Long::longValue).sorted().toArray();
            log.info("PLOTS map={} orders={} near={} wide={} unmapped={} refused={} none={}% | new plots={} earth in front={} there={} away={} crowns={} | had one={} moved={} earth before={} now={} | an order={}us turns={} over 10 ms={} in 1,000 orders={} 99 of 100={}us longest={}us",
                    name, all.size(), kinds.get("near"), kinds.get("wide"), kinds.get("unmapped"), kinds.get("refused"), 100 * none / Math.max(1, all.size()),
                    found.size(), quarters(front), quarters(found), quarters(away), quarters(crowns), was.size(), moved, quarters(was), quarters(is),
                    Arrays.stream(turns).sum() / 1000 / Math.max(1, all.size()), turns.length, slow(turns), 1000 * slow(turns) / Math.max(1, all.size()),
                    turns[(turns.length * 99 - 1) / 100] / 1000, turns[turns.length - 1] / 1000);
        });
        var seen = answers.get("seen");
        for (int i = 0; i < asked.size(); i++) if (!before.get(i).equals(seen.get(i)))
            log.info("PLOTS changed stand={} facing={} front={} before={} now={}", asked.get(i).stand().toShortString(), asked.get(i).facing(), front(asked.get(i)),
                    text(before.get(i)), text(seen.get(i)));
    }

    private static long slow(long[] turns) { return Arrays.stream(turns).filter(t -> t > 10_000_000).count(); }

    private String text(Answer a) { return a.place() == null ? a.kind() : a.kind() + " " + a.away() + " away earth=" + earth(a) + " " + a.place(); }

    /** A quarter of them lie below the first, half below the second, three quarters below the third. */
    private static String quarters(List<Integer> values) {
        var v = values.stream().mapToInt(Integer::intValue).sorted().toArray();
        return v.length == 0 ? "-" : Arrays.toString(new int[]{v[v.length / 4], v[v.length / 2], v[v.length * 3 / 4]}).replace(", ", "/");
    }

    @SuppressWarnings("unchecked")
    private <T> T call(String name, int... height) {
        try {
            var method = height.length == 0 ? AgentManager.class.getDeclaredMethod(name) : AgentManager.class.getDeclaredMethod(name, int.class);
            method.setAccessible(true);
            return (T) (height.length == 0 ? method.invoke(manager) : method.invoke(manager, height[0]));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
