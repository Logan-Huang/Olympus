package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** The stone pits that the crews have dug, and the ground where there was no stone for them since the start of the server. */
final class StonePits {
    /** When there are more, the oldest one that is covered is forgotten. Without a covered one nobody begins another. */
    static final int MOST = 32;
    /** Ticks that a look around for bare rock is good for, in the sixteen blocks where it was made. */
    private static final int BARE = 6000;
    private final List<StonePit> pits = new ArrayList<>();
    /** The site that each pit was dug for. */
    private final Map<StonePit, BlockPos> sites = new HashMap<>();
    private boolean restored;
    private final List<BlockPos> refused = new ArrayList<>(), wet = new ArrayList<>();
    private final Map<String, Integer> bare = new LinkedHashMap<>();
    /** Ground that somebody is on the way to, and the tick until which it is kept. */
    private record Booked(StonePit pit, int until) {}
    private final Map<UUID, Booked> booked = new HashMap<>();
    /** Longer than the longest walk to a place and the look round there. After that the ground is free again, whatever became of whoever wanted it. */
    private static final int KEPT = 700;
    /** So far around a stair that has met rock there will be rock again. */
    private static final int NEAR = 24;

    /** The nearest pit that this worker may dig in too. One with two in it only when there is no other. */
    StonePit near(UUID who, BlockPos from, Predicate<BlockPos> free, int now) { return near(who, from, free, false, now); }

    /** @param bare without a pickaxe. Then it is one whose stair is still in the earth */
    StonePit near(UUID who, BlockPos from, Predicate<BlockPos> free, boolean bare, int now) {
        pits.forEach(pit -> pit.prune(now));
        return pits.stream().filter(pit -> pit.joins(who) && (!bare || pit.soft()) && StonePit.flat(from, pit.mouth()) <= StonePit.FAR && free.test(pit.mouth()))
                .min(Comparator.<StonePit>comparingInt(pit -> pit.mates(who) > 1 ? 1 : 0).thenComparingDouble(pit -> StonePit.flat(from, pit.mouth()))).orElse(null);
    }

    /**
     * Pits that a crew begins at the same time, at least and at most, and the stones that are worth each of them. The next one can begin when a stair is
     * down. A second one finds room in a pit after some twenty stones, so the pits decide how many bring stones at once. At a lodge of the 25th five
     * brought sixty each and were home 2,350 ticks after they had set out. The stair is a third of that, and thirty stones are half of the rest.
     */
    static final int BEGUN = 2, MANY = 8, EACH = 32;

    /**
     * How many can dig for a site at the same time: those who fit into the pits around it, and those who begin another, {@link #BEGUN}
     * at once, or up to {@link #MANY} for a house that still needs so many {@code stones}. No limit before somebody has seen that there is no bare rock here. Looks at 25 chunks and at {@link #MOST} pits.
     */
    int places(BlockPos site, int stones, int now) {
        boolean covered = false;
        for (int i = 0; i < 25 && !covered; i++) covered = isBare(site.offset(16 * (i % 5 - 2), 0, 16 * (i / 5 - 2)), now);
        if (!covered) return Integer.MAX_VALUE;
        int places = 0, begun = 0;
        for (var pit : pits) if (pit.places() > 0 && StonePit.flat(site, pit.mouth()) <= StonePit.FAR) {
            places += pit.places();
            if (!pit.ready()) begun++;
        }
        return places + Math.max(0, Math.clamp(stones / EACH, BEGUN, MANY) - begun);
    }

    /**
     * A hole left in the ground within reach, with nobody in it. Whoever did not get it closed leaves it to somebody else.
     * @param over whether the work at the site that it was dug for is over
     */
    StonePit left(UUID who, BlockPos site, Predicate<BlockPos> over, int now) {
        pits.forEach(pit -> pit.prune(now));
        return pits.stream().filter(pit -> pit.users() == 0 && !pit.isLost(who) && !pit.rests(now) && !pit.lid().isEmpty() && StonePit.flat(site, pit.mouth()) <= 2 * StonePit.FAR && over.test(sites.get(pit))).findFirst().orElse(null);
    }

    void add(StonePit pit, BlockPos site) {
        pits.add(pit);
        sites.put(pit, site.immutable());
        if (pits.size() <= MOST) return;
        var old = covered(pit);
        pits.remove(old);
        sites.remove(old);
    }

    /** The oldest pit with no open hole and nobody in it, other than this one, or null. */
    private StonePit covered(StonePit fresh) {
        return pits.stream().filter(one -> one != fresh && one.lid().isEmpty() && one.users() == 0).findFirst().orElse(null);
    }

    /** Pits with a hole in the ground that nobody has closed yet. */
    int open() { return (int) pits.stream().filter(pit -> !pit.lid().isEmpty()).count(); }

    /** All that somebody has begun to dig, for the save of the world. */
    List<PitArchive.Hole> holes() {
        return pits.stream().filter(StonePit::dug).map(pit -> new PitArchive.Hole(pit.mouth(), pit.ahead(), sites.get(pit), pit.foot(), pit.lid())).toList();
    }

    /** Pits from before the last start of the server. Once, before anybody digs or looks for caves. */
    void restore(List<PitArchive.Hole> holes) {
        if (restored) return;
        restored = true;
        for (var hole : holes) {
            var pit = new StonePit(hole.mouth(), hole.ahead());
            pit.reopen(hole.open(), hole.foot());
            add(pit, hole.site());
        }
    }

    /**
     * Blocks that grow or lie in the land by themselves do not tell of anybody. These do: walls, fences, lights, beds of wheat,
     * paths. Stone that somebody has cut counts as well, and so does a village. The benches and furnaces that every worker sets up in
     * the field for a minute do not.
     */
    static boolean made(String block) { return field(block) || house(block); }

    /** Of a field or a way. What lies under it is nobody's. */
    static boolean field(String block) { return FIELD.contains(block) || FIELD_OF.stream().anyMatch(block::endsWith); }

    /** Of a building. It may have a cellar that nobody of the crew knows of. */
    static boolean house(String block) {
        return !field(block) && (HOUSE.contains(block) || CUT.stream().anyMatch(block::startsWith) && !block.equals("smooth_basalt")
                || !block.startsWith("infested_") && HOUSE_OF.stream().anyMatch(block::endsWith));
    }
    private static final java.util.Set<String> FIELD = java.util.Set.of("farmland", "dirt_path", "wheat", "carrots", "potatoes", "beetroots", "hay_block", "rail");
    private static final List<String> FIELD_OF = List.of("_fence", "_fence_gate", "torch", "_sign", "_rail");
    private static final java.util.Set<String> HOUSE = java.util.Set.of("cobblestone", "chest", "barrel", "blast_furnace", "smoker", "ladder", "bell", "campfire",
            "composter", "bricks", "scaffolding", "loom", "stonecutter", "beacon", "lodestone", "bookshelf");
    private static final List<String> HOUSE_OF = List.of("_planks", "_stairs", "_slab", "_door", "_trapdoor", "_wall", "_bricks", "lantern", "glass", "glass_pane",
            "_bed", "_wool", "_concrete", "_button", "_pressure_plate");
    private static final List<String> CUT = List.of("smooth_", "cut_", "chiseled_", "polished_", "stripped_", "waxed_");

    /** No pit runs into another one, open or closed. */
    boolean apart(StonePit fresh) { return pits.stream().allMatch(fresh::apart); }

    /** The same, and clear of the ground that somebody else is on the way to. Three at once walked to the best place and two of them on, from one to the next. */
    boolean apart(StonePit fresh, UUID who, int now) {
        return apart(fresh) && booked.entrySet().stream().allMatch(e -> e.getKey().equals(who) || e.getValue().until <= now || fresh.apart(e.getValue().pit));
    }

    /** One place for each worker, so there are never more of them than workers. */
    void book(UUID who, StonePit fresh, int now) {
        booked.values().removeIf(one -> one.until <= now);
        booked.put(who, new Booked(fresh, now + KEPT));
    }
    void unbook(UUID who) { booked.remove(who); }

    /**
     * How doubtful it is that a stair here meets rock: not at all where one close by has, twice as much where one has ended in the soil. At a lodge
     * of the 25th two of nine stairs went down twelve steps through nothing but earth, for 2,000 ticks, and there was rock under seven others.
     */
    int doubt(BlockPos mouth) {
        int doubt = 1;
        for (var pit : pits) if (StonePit.flat(pit.mouth(), mouth) <= NEAR) {
            if (pit.foot() > 0) return 0;
            if (pit.closed() != null) doubt = 2;
        }
        return doubt;
    }

    /** The open pit that somebody with the feet here stands in, or null. At most {@link #MOST} pits. */
    StonePit holding(BlockPos feet) { return pits.stream().filter(pit -> !pit.lid().isEmpty() && pit.holds(feet)).findFirst().orElse(null); }

    /** Part of a pit or right beside it. The rock there holds the stair, and only its own diggers take any. */
    boolean owns(BlockPos pos) { return pits.stream().anyMatch(pit -> pit.covers(pos)); }

    /** Nobody cuts away what others walk on down there. Somebody who comes up from under it may have no other way. */
    boolean carries(BlockPos pos, int feet) { return feet > pos.getY() && pits.stream().anyMatch(pit -> pit.walked() && pit.carries(pos)); }

    /**
     * Where this worker looks for ground, as near as it can. Not where another pit takes all the room, and not before a hole is closed when
     * there are too many.
     * @param fits whether a whole pit has room there in one of the four directions
     */
    BlockPos place(BlockPos from, Predicate<BlockPos> free, Predicate<BlockPos> fits) {
        if (pits.size() >= MOST && covered(null) == null) return null;
        var dug = pits.stream().map(pit -> pit.ground(2 - StonePit.LEFT)).toList();
        var found = StonePit.outside(from, pos -> free.test(pos) && dug.stream().noneMatch(area -> area.minX <= pos.getX() && pos.getX() < area.maxX
                && area.minZ <= pos.getZ() && pos.getZ() < area.maxZ), fits, refused);
        return found.isEmpty() ? null : found.getFirst();
    }

    /** Somebody has tried around here in vain. */
    boolean isRefused(BlockPos place) { return refused.stream().anyMatch(no -> StonePit.flat(no, place) < StonePit.APART); }

    /** No ground for a stair here, or no stone under it, or water. */
    void refuse(BlockPos place) {
        refused.add(place.immutable());
        if (refused.size() > 4 * MOST) refused.removeFirst();
    }

    /** Water or lava that somebody has met in the ground. It is there from every side, whoever comes. */
    void water(BlockPos at) {
        wet.add(at.immutable());
        if (wet.size() > 4 * MOST) wet.removeFirst();
    }
    boolean isWet(StonePit fresh) { return wet.stream().anyMatch(fresh::reaches); }

    /** Somebody has looked around here and seen no rock. */
    void bare(BlockPos at, int now) {
        bare.put(EmptyTrips.near("", at), now + BARE);
        if (bare.size() > 4 * MOST) bare.remove(bare.keySet().iterator().next());
    }
    boolean isBare(BlockPos at, int now) { return bare.getOrDefault(EmptyTrips.near("", at), 0) > now; }
}
