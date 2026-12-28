package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who takes what out of the crew's houses on the way to a new site. Whoever was asked first took a stack of each kind, and at the order those are asked first who stand
 * nearest to the site. At three lodges of the 26th all 202 bricks went within ten ticks to three people 41 to 51 blocks from the store on its far side. They laid the first
 * one 661 to 741 ticks after the order, while somebody who stood in front of the boxes left with 64 boards after 89. Now all who are on the way are looked at together, and
 * whoever has the shortest way round takes the first load. Pure, unit tested.
 */
final class StoreShares {
    /** Blocks more by way of the store than straight to the site with which somebody passes by there. */
    static final int ROUND = 16;
    /** With more pieces of a kind than this two people carry it. One with 158 bricks laid them alone while cells were free for all the others. */
    static final int SPLIT = 64;
    /**
     * Stacks in one pack, in that of somebody near the store, and in that of somebody who comes from farther off for what those leave. With five for those near the store all
     * of it was in five packs at s09-dealnew and s09-dealnew2, and nobody else was sent. Boards were missing two to three times as long as with nine carriers. Without
     * anybody else to take them they still go with five.
     */
    static final int EACH = 5, NEAR = 3, FAR = 2;
    /** Stacks of one kind in a pack, with what was in it before, while somebody near the store has none of it. */
    static final int KIND = 2;
    /**
     * Kinds in a load that a crew waits for, next to boards, logs and what goes {@link #along}. At s04-trip1 the stairs, the glass, the furnaces and 64 bricks came in one
     * pack, eleven times somebody was asked for some of it, and six of those times in vain.
     */
    static final int KINDS = 2;
    /**
     * Logs in a share of those that are laid as they are. In six houses four people had all of them, up to 64 each, for three quarters of the house, and nearly all cells with
     * others behind them waited for a log while people stood there with nothing for them. And boards in a share: at s09-deal5 one had 186 of 409 at tick 1,000 and 133 of
     * 256 at tick 2,000, and boards were what the last people without work lacked.
     */
    static final int LOGS = 16, BOARDS = 32;
    /** Ticks after an order in which nothing is handed out yet: until the call has begun, at most, and without anybody new. */
    static final int CALL = 4, HEAR = 24, STILL = 3;
    /** Ticks for those with a load to set out, before the others go on. Until then it looks as if nobody brings it. */
    static final int LEAVE = 12;
    /** Ticks after which a load goes to the next one, when the one it is for has not set out or comes no nearer to the store, and for how long that one is not asked again. */
    static final int WAIT = 100, OVER = 600;

    /** Blocks to a house that somebody stands in front of. */
    static final int DOOR = 16;

    private StoreShares() {}

    /**
     * Whether more people are about to come, so that it is not known who has the shortest way round. They are called one a tick, those who are near the site first, and whoever
     * stands in the store is often the last of them. With 12 ticks for everybody three people of s09-full111 took all of it, and up to twelve others waited at the wall for logs
     * and stairs in those packs. @param joined the tick of the site in which the last one came
     */
    static boolean hears(int ticks, int joined) { return ticks < HEAR && (ticks < CALL || ticks - joined < STILL); }

    /**
     * Whether somebody on the way to a site takes part. Whoever has pieces for the wall in the pack does where the way round is short: at the lodge s09-idle-stockall two
     * stood in the Depot at the order with a dozen logs and a few stones, walked past 361 logs, and others came back for those 2,000 ticks later.
     * @param house blocks to the nearest one that holds something for the site, @param fire has stones and wood that a furnace waits for
     */
    static boolean calls(double round, double house, boolean unladen, boolean fire) { return round < Double.POSITIVE_INFINITY && (unladen || round <= ROUND) && (!fire || house <= DOOR); }

    /** How many may go to the store. One of the crew goes straight, unless it is alone. @param out those who are on their way there already */
    static int most(int crew, int out) { return crew == 1 ? 1 : crew - out - 1; }

    /** @param round blocks more by way of the store, see {@link #round}, @param room stacks that the pack takes, @param pack what is in it already */
    record Person<K>(K who, double round, int room, Map<String, Integer> pack) {
        boolean passes() { return round <= ROUND; }

        private Person<K> with(java.util.Set<String> kinds) {
            var some = new java.util.HashMap<>(pack);
            some.keySet().retainAll(kinds);
            return new Person<>(who, round, room, some);
        }
    }

    /** @param spread for somebody who goes anyway: the second half of some pieces, and most shares of the logs */
    private record Lot(String item, int count, boolean spread) {
        int stacks() { return Math.ceilDiv(count, HouseStock.STACK); }
        boolean few() { return count < HouseStock.FEW; }
    }

    static double round(double store, double between, double site) { return store + between - site; }

    /**
     * What each of them takes, the same piece for nobody twice. Everybody who passes by takes a stack before anybody takes two, since at s09-full111 a third of the crew had
     * nothing in their hands for the 50 to 95 open cells while three packs held it all, and a gift takes 140 ticks. A few doors or chests go along with a stack. What
     * those near the store have no room for goes in twos to others at once: in full lodges with eight to ten carriers boards were missing a third as long as with two. People
     * times stacks.
     * @param goods what lies there and nobody has or is out for, the most urgent first, @param most that may go. Somebody has to look at the ground,
     * @param near somebody near the store takes part or has done, @param wall what is still to be laid, by kind
     */
    static <K> Map<K, LinkedHashMap<String, Integer>> deal(List<Person<K>> people, Map<String, Integer> goods, int most, boolean near, Map<String, Integer> wall) {
        var loads = new LinkedHashMap<K, LinkedHashMap<String, Integer>>();
        var able = people.stream().filter(person -> person.room() > 0).sorted(Comparator.comparingDouble(Person::round)).limit(Math.max(0, most))
                .map(person -> person.with(goods.keySet())).toList();
        var lots = lots(goods, wall);
        if (able.isEmpty() || lots.isEmpty()) return loads;
        int stacks = goods.values().stream().filter(count -> count >= HouseStock.FEW).mapToInt(StoreShares::whole).sum();
        int least = goods.values().stream().anyMatch(count -> count > SPLIT) ? 2 : 1;
        int group = Math.min(able.size(), Math.max(least, Math.min(stacks, (int) able.stream().filter(Person::passes).count())));
        int beside = able.stream().allMatch(Person::passes) ? EACH : NEAR, kinds = able.size() == 1 ? Integer.MAX_VALUE : KINDS;
        var later = new ArrayList<Lot>();
        for (var lot : lots) while (lot.spread() || near && lot.few() || !give(loads, able, lot, group, near, beside, kinds)) {
            // Nobody goes a long way round for three doors. Those who go anyway are known at the end.
            if (lot.spread() || near && lot.few()) later.add(lot);
            else if (group < able.size()) {
                group++;
                continue;
            }
            // Nobody else takes it, and those near the store have room.
            else give(loads, able, lot, group, near, EACH, Integer.MAX_VALUE);
            break;
        }
        for (var lot : later) if (!give(loads, able, lot, able.size(), near, EACH, kinds)) give(loads, able, lot, able.size(), near, EACH, Integer.MAX_VALUE);
        return loads;
    }

    /**
     * Wood goes out in whole stacks as long as there is some: the same slot and the same click. At s09-dealnew the crew took just the logs that it lacked, 19 of them in the last
     * pack, sawed 17 others before the boards came, and somebody had to go again for 16 logs near the end. Only wood is sawn, burned and stood on. People times kinds.
     * @param there what lies there and nobody is out for
     */
    static <K> void fill(Map<K, LinkedHashMap<String, Integer>> loads, Map<String, Integer> there) {
        var spare = new java.util.HashMap<>(there);
        for (var load : loads.values()) load.forEach((item, count) -> spare.computeIfPresent(item, (id, all) -> all - count));
        for (var load : loads.values()) load.replaceAll((item, count) -> {
            int more = ToolWood.worth(item) == 0 ? 0 : Math.max(0, Math.min(spare.getOrDefault(item, 0), Math.ceilDiv(count, HouseStock.STACK) * HouseStock.STACK - count));
            if (more > 0) spare.merge(item, -more, Integer::sum);
            return count + more;
        });
    }

    /** Whether one of the first ones has room for it. People times the kinds in their loads. @param beside stacks for one near the store, @param kinds see {@link #KINDS} */
    private static <K> boolean give(Map<K, LinkedHashMap<String, Integer>> loads, List<Person<K>> able, Lot lot, int group, boolean near, int beside, int kinds) {
        int best = -1;
        boolean lacks = able.stream().anyMatch(person -> person.passes() && stacks(loads, person, lot.item(), 0) == 0);
        for (int i = 0; i < group; i++) {
            var person = able.get(i);
            boolean goes = loads.containsKey(person.who());
            if (!goes && (lot.spread() || near && lot.few() && !person.passes())) continue;
            int most = !near ? EACH : person.passes() ? beside : FAR;
            // Three doors go along with a full load. They only need room.
            if (slots(loads, person, false) + lot.stacks() > person.room() || !lot.few() && !lot.spread() && slots(loads, person, true) + lot.stacks() > most
                    || lacks && stacks(loads, person, lot.item(), lot.count()) > KIND || near && kinds(loads, person, lot) > kinds || kinds == KINDS && late(loads.get(person.who()), lot.item())
                    || near && kinds == KINDS && !lot.spread() && share(lot) && count(loads, person, lot.item()) + lot.count() > HouseStock.STACK) continue;
            if (best < 0 || first(loads, person, able.get(best), lot)) best = i;
        }
        if (best < 0) return false;
        loads.computeIfAbsent(able.get(best).who(), who -> new LinkedHashMap<>()).merge(lot.item(), lot.count(), Integer::sum);
        return true;
    }

    /**
     * The one with the least of the kind, then the one with the smaller share, and the nearer one of two. Of glass, stairs and the like whoever has fewer other kinds of
     * them. What was in the pack before counts as well: at s09-full113 somebody with 60 boards got 128 more, and half of all boards were with that one for most of the house.
     * A handful goes to somebody with a load.
     */
    private static <K> boolean first(Map<K, LinkedHashMap<String, Integer>> loads, Person<K> one, Person<K> other, Lot lot) {
        if (lot.few() && loads.containsKey(one.who()) != loads.containsKey(other.who())) return loads.containsKey(one.who());
        int has = stacks(loads, one, lot.item(), 0), had = stacks(loads, other, lot.item(), 0);
        if (has != had) return has < had;
        if (lot.spread() && count(loads, one, lot.item()) != count(loads, other, lot.item())) return count(loads, one, lot.item()) < count(loads, other, lot.item());
        int with = kinds(loads, one, lot), without = kinds(loads, other, lot);
        return with != without ? with < without : slots(loads, one, false) + before(one) < slots(loads, other, false) + before(other);
    }

    private static <K> int count(Map<K, LinkedHashMap<String, Integer>> loads, Person<K> person, String item) {
        var load = loads.get(person.who());
        return person.pack().getOrDefault(item, 0) + (load == null ? 0 : load.getOrDefault(item, 0));
    }

    /** What nobody waits for at several places at once, and boards and logs, which are with several people anyway. */
    private static boolean along(String item) { return ToolWood.worth(item) > 0 || item.endsWith("_door") || item.equals("chest") || item.equals("crafting_table"); }

    /**
     * Finished pieces of which there are few and that are wanted in many places. At s09-dealnew one had all 36 stairs for 1,246 ticks and one all 8 slabs for 1,542, and for half
     * of the time and more in which cells of those were free they were with that one.
     */
    private static boolean pieces(String item) {
        return item.endsWith("_stairs") || item.endsWith("_slab") || item.endsWith("_fence") || item.endsWith("_wall") || item.endsWith("_pane");
    }

    /**
     * Doors and stairs in one pack. The stairs of the eave are among the last blocks, and whoever has the doors as well goes to the frames only after those: in fifteen houses the
     * last door was laid 100 ticks after the last other block, and 51 without stairs in that pack.
     */
    private static boolean late(Map<String, Integer> load, String item) {
        String other = item.endsWith("_door") ? "_stairs" : item.endsWith("_stairs") ? "_door" : null;
        return load != null && other != null && load.keySet().stream().anyMatch(kind -> kind.endsWith(other));
    }

    /** Logs or boards for the wall. Nobody gets a second stack of those while somebody else can go for them, or else five people have the boards for all. */
    private static boolean share(Lot lot) { return ToolWood.worth(lot.item()) > 0 && lot.count() < HouseStock.STACK; }

    /** How many kinds are in the load with this one that a crew waits for, and none for what goes along. */
    private static <K> int kinds(Map<K, LinkedHashMap<String, Integer>> loads, Person<K> person, Lot lot) {
        if (along(lot.item())) return 0;
        var load = loads.get(person.who());
        return 1 + (load == null ? 0 : (int) load.keySet().stream().filter(item -> !along(item) && !item.equals(lot.item())).count());
    }

    /** Places in the pack that a load takes. @param whole without the handfuls */
    private static <K> int slots(Map<K, LinkedHashMap<String, Integer>> loads, Person<K> person, boolean whole) {
        var load = loads.get(person.who());
        return load == null ? 0 : load.values().stream().filter(count -> !whole || count >= HouseStock.FEW).mapToInt(count -> Math.ceilDiv(count, HouseStock.STACK)).sum();
    }

    /** Stacks of a kind in the pack and in the load, and with so many more. A handful is none. */
    private static <K> int stacks(Map<K, LinkedHashMap<String, Integer>> loads, Person<K> person, String item, int more) {
        return stacks(count(loads, person, item) + more);
    }

    private static int stacks(int count) { return (count + HouseStock.STACK - HouseStock.FEW) / HouseStock.STACK; }

    private static int before(Person<?> person) { return person.pack().values().stream().mapToInt(StoreShares::stacks).sum(); }

    /** Lots of a stack, and a handful goes along with the last one. */
    private static int whole(int count) { return Math.max(1, (count + HouseStock.STACK - HouseStock.FEW) / HouseStock.STACK); }

    /** Stacks, and a handful goes along with the last one. Pieces in two halves, and logs and boards for the wall in shares, of which one for each stack is a reason to go. */
    private static List<Lot> lots(Map<String, Integer> goods, Map<String, Integer> wall) {
        var lots = new ArrayList<Lot>();
        goods.forEach((item, count) -> {
            int wood = ToolWood.worth(item) == 0 ? 0 : Math.min(count, wall.getOrDefault(item, 0)), share = CraftPlan.logFamily(item) == null ? BOARDS : LOGS;
            for (int left = wood; left > 0; ) {
                int take = left - share < HouseStock.FEW ? left : share;
                lots.add(new Lot(item, take, (wood - left) / share % (HouseStock.STACK / share) > 0));
                left -= take;
            }
            for (int left = count - wood; left > 0; ) {
                int take = left - HouseStock.STACK < HouseStock.FEW ? left : HouseStock.STACK;
                if (take == count && take > 1 && pieces(item)) take = Math.ceilDiv(take, 2);
                lots.add(new Lot(item, take, left < count && pieces(item) && count <= HouseStock.STACK));
                left -= take;
            }
        });
        return lots;
    }
}
