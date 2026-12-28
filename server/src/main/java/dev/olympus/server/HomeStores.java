package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.StorageLedger.Entry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Home storage first. The one place that decides where the crew unloads and fetches: the boxes inside its finished
 * buildings, like with like, the nearest building before a farther one. A chest in the open is for a crew without a
 * building that can take the load. The boxes, their contents and credits stay in {@link StorageLedger}, and the rooms of
 * settlement houses keep their own shelves in {@link Furnishings}.
 */
final class HomeStores {
    /** Farthest building a loaded resident walks to, and the ground around a house its walk may use. */
    static final int RANGE = 128, MARGIN = 7;
    /** Blocks from a building site to a house beside which its bricks and panes have burnt. */
    static final int LENT = 96;
    /** Ticks before a resident tries a box again it could not get to, and before anybody tries a house without a way in. */
    private static final int MISS = 1800, AJAR = 400, SHUT = 6000, CROWDED = 24_000;
    private static final int HOUSES = 24, WANTED = 512;
    static final int SURFACE = 48;
    /** Blocks up or down to a house that a site fetches from. */
    private static final int RISE = 48;

    /** A site at this place sends people to that chest, see {@link #lots}. */
    static boolean fetched(BlockPos site, StorageLedger.Chest chest) {
        return chest.crew() && chest.dimension().equals("minecraft:overworld") && chest.y() >= SURFACE && Math.abs(chest.y() - site.getY()) <= RISE
                && MaterialDesk.near(site, new BlockPos(chest.x(), chest.y(), chest.z()), RANGE);
    }
    private static final int SMALL = 32, CLOSE = 32;

    record Building(String name, BlockPos min, BlockPos max) {
        boolean covers(BlockPos p) {
            return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getZ() >= min.getZ() && p.getZ() <= max.getZ()
                    && p.getY() >= min.getY() && p.getY() <= max.getY();
        }
        Cell low() { return new Cell(min.getX() - MARGIN, min.getY() - 4, min.getZ() - MARGIN); }
        Cell high() { return new Cell(max.getX() + MARGIN, max.getY() + 2, max.getZ() + MARGIN); }
        boolean near(BlockPos p) {
            return p.getX() >= min.getX() - MARGIN && p.getX() <= max.getX() + MARGIN && p.getZ() >= min.getZ() - MARGIN
                    && p.getZ() <= max.getZ() + MARGIN && p.getY() >= min.getY() - 4 && p.getY() <= max.getY() + 2;
        }
        /** Distance to the walls, zero inside. */
        double distance(BlockPos p) {
            int dx = Math.max(0, Math.max(min.getX() - p.getX(), p.getX() - max.getX()));
            int dz = Math.max(0, Math.max(min.getZ() - p.getZ(), p.getZ() - max.getZ()));
            return Math.sqrt(dx * dx + dz * dz);
        }
    }

    private final StorageLedger ledger;
    private final Claims claims;
    private final Settlement settlement;
    private Supplier<List<SchematicArchive.Site>> sites = List::of;
    private final LinkedHashMap<Building, SchematicSight> sights = new LinkedHashMap<>();
    private final Map<UUID, Map<BlockPos, Integer>> missed = new HashMap<>();
    private final Map<Building, Integer> shut = new HashMap<>(), failed = new HashMap<>(), crowded = new HashMap<>();
    /** Boxes a building receipt names that nobody has looked into yet, with the name of the building. */
    private final LinkedHashMap<BlockPos, String> wanted = new LinkedHashMap<>();
    private final Map<String, List<BlockPos>> open = new HashMap<>();
    /** Boxes the owner has shared since the server started, until a resident has looked into them. */
    private final java.util.Set<BlockPos> agreed = new java.util.HashSet<>();
    private List<Building> standing;
    private int counted;
    /** Set once the crew has read its list of old furnaces. */
    boolean recalled;
    private long madeAt;

    HomeStores(StorageLedger ledger, Claims claims, Settlement settlement) {
        this.ledger = ledger;
        this.claims = claims;
        this.settlement = settlement;
        ledger.building = this::name;
        ledger.loose = this::loose;
    }

    void sites(Supplier<List<SchematicArchive.Site>> receipts) { sites = receipts; }

    /** A site the crew goes on with, also right after a restart when nobody is at work there yet. */
    boolean running(BlockPos origin) {
        return sites.get().stream().anyMatch(s -> s.running() && s.x() == origin.getX() && s.y() == origin.getY() && s.z() == origin.getZ());
    }

    /** The house beside which the furnaces of this place burn for the next one, see {@link Hearth}, or null. */
    Building hearth(Cell place) { return buildings().stream().filter(house -> Hearth.of(house).equals(place)).findFirst().orElse(null); }

    /** The furnaces beside houses that stood there before the server started, out of the crew's own list. Once, and at most {@link KilnArchive#LIMIT} of them. */
    void recall(ServerLevel level) {
        if (recalled) return;
        recalled = true;
        for (var stand : KilnArchive.of(level).stands()) {
            var home = SiteKiln.cell(stand.site());
            if (hearth(home) != null) claims.loads.recall(SiteKiln.cell(stand.at()), home, SiteKiln.cell(stand.stance()), level.getServer().getTickCount());
        }
    }

    /** What is in the furnaces beside the houses round a building site goes to that site, see {@link KilnLoads#lend}. */
    void lend(ServerLevel level, BlockPos at, Cell site, Map<String, Integer> need, int now) {
        recall(level);
        for (var house : buildings()) if (house.distance(at) <= LENT) claims.loads.lend(Hearth.of(house), site, need, now);
    }

    boolean runningNear(BlockPos pos, int range) {
        return sites.get().stream().anyMatch(s -> s.running() && pos.distSqr(new BlockPos(s.x(), pos.getY(), s.z())) <= (double) range * range);
    }

    // ---- Buildings ----

    /** The list is read for every box, so it is made anew only four times a second, or when a site was added. */
    List<Building> buildings() {
        long now = System.nanoTime();
        int count = sites.get().size();
        if (standing == null || count != counted || now - madeAt > 250_000_000L) {
            standing = List.copyOf(finished());
            counted = count;
            madeAt = now;
        }
        return standing;
    }

    /** The finished buildings of the crew. At most as many as the archives hold: 64 drawings, 512 halls, a settlement. */
    private List<Building> finished() {
        var all = new ArrayList<Building>();
        all.addAll(drawn(sites.get()));
        if (claims.halls() != null) for (var hall : claims.halls().finished()) {
            int top = hall.y();
            while (hall.covers(hall.x(), top + 1, hall.z())) top++;
            all.add(new Building(Character.toUpperCase(hall.style().charAt(0)) + hall.style().substring(1) + " house",
                    new BlockPos(hall.x(), hall.y() - 1, hall.z()),
                    new BlockPos(hall.x() + hall.width() - 1, top, hall.z() + hall.depth() - 1)));
        }
        for (var home : settlement.completed()) all.add(of(home));
        return all;
    }

    /** The houses from drawings that stand. A temporary block left on the roof takes nothing from the chests inside. */
    static List<Building> drawn(List<SchematicArchive.Site> sites) {
        return sites.stream().filter(SchematicArchive.Site::stands).map(site -> new Building(StudioDesigns.title(site.name()),
                new BlockPos(site.x(), site.y(), site.z()),
                new BlockPos(site.x() + site.width() - 1, site.y() + site.height() - 1, site.z() + site.length() - 1))).toList();
    }

    private static Building of(ProjectJournal.Entry home) {
        int top = home.cells().stream().mapToInt(Blueprint.Block::y).max().orElse(4);
        return new Building(home.name(), new BlockPos(home.x(), home.y() - 1, home.z()),
                new BlockPos(home.x() + home.width() - 1, home.y() + top, home.z() + home.depth() - 1));
    }

    Building at(BlockPos pos) {
        for (var b : buildings()) if (b.covers(pos)) return b;
        return null;
    }

    /** A room of the settlement, whose shelves {@link Furnishings} looks after. */
    private boolean room(Entry entry) {
        return entry.home().isEmpty() && settlement.completed().stream()
                .anyMatch(h -> h.covers(entry.at().x(), entry.at().y(), entry.at().z()));
    }

    /** The name of the building a box belongs to. Boxes from before the crew kept names count by the house around them. */
    String name(Entry entry) {
        if (!entry.home().isEmpty() || !entry.crew()) return entry.home();
        if (!entry.at().dimension().equals("minecraft:overworld") || !claims.building(entry.pos())) return "";
        for (var home : settlement.completed())
            if (home.covers(entry.at().x(), entry.at().y(), entry.at().z())) return home.name();
        var building = at(entry.pos());
        return building == null ? "House" : building.name();
    }

    /** One of our own chests left in the open. One with something of a player's in it stays where it is, and so do
     * chests beside a mine stair, which are no place for a tidy-up walk. */
    boolean loose(Entry entry) {
        return entry.crew() && !entry.mixed() && entry.at().y() >= SURFACE && entry.at().dimension().equals("minecraft:overworld")
                && name(entry).isEmpty() && !claims.inYard(entry.pos());
    }

    SchematicSight sight(Building house) {
        var sight = sights.get(house);
        if (sight == null) {
            sight = new SchematicSight(HouseGround.at(house.low()), HouseGround.at(house.high()));
            sights.put(house, sight);
            if (sights.size() > HOUSES) sights.pollFirstEntry();
        }
        return sight;
    }

    // ---- Receipts of buildings from before their boxes were recorded ----

    /** Boxes in a drawing whose placement the receipt confirms. */
    static List<BlockPos> boxes(SchematicPlan plan, BlockPos origin, BitSet done) {
        var boxes = new ArrayList<BlockPos>();
        for (int t = done.nextSetBit(0); t >= 0 && t < plan.targets.size(); t = done.nextSetBit(t + 1)) {
            var target = plan.targets.get(t);
            if (target.mode() != SchematicPlan.Mode.PLACE) continue;
            var state = plan.state(target);
            if (!state.is(Blocks.CHEST) && !state.is(Blocks.BARREL)) continue;
            int w = plan.width(), cell = target.cell();
            boxes.add(origin.offset(cell % w, cell / (w * plan.length()), cell / w % plan.length()));
        }
        return boxes;
    }

    /** Ask the crew to look into boxes that its own building receipt names. They are shared after that look, and what is
     * in them already is never spent. Nothing happens to boxes the ledger knows. */
    void adopt(String home, List<BlockPos> boxes) {
        String name = home.length() > StorageLedger.NAME ? home.substring(0, StorageLedger.NAME) : home;
        if (name.isEmpty()) return;
        for (var pos : boxes) if (wanted.size() < WANTED && !recorded(pos)) wanted.put(pos.immutable(), name);
    }

    static String key(SchematicArchive.Site site) { return key(site.fingerprint(), new BlockPos(site.x(), site.y(), site.z())); }
    static String key(String fingerprint, BlockPos origin) {
        return fingerprint + "@" + origin.getX() + "," + origin.getY() + "," + origin.getZ();
    }

    /** All boxes of a finished building that the receipt names. Those already recorded need nothing more. The building
     * is done with once the crew has looked into the others, so a restart in between only repeats the question. */
    void receipt(String key, String home, List<BlockPos> boxes) {
        adopt(home, boxes);
        if (boxes.stream().noneMatch(wanted::containsKey)) ledger.surveyed(key);
        else open.put(key, List.copyOf(boxes));
    }

    boolean surveyed(String key) { return ledger.surveyed().contains(key) || open.containsKey(key); }

    private boolean recorded(BlockPos pos) {
        var entry = ledger.known(new StorageLedger.Location("minecraft:overworld", pos.getX(), pos.getY(), pos.getZ()));
        return entry != null && entry.crew();
    }

    String wanted(BlockPos pos) { return wanted.get(pos); }
    boolean agreed(BlockPos pos) { return agreed.contains(pos); }

    /** The owner shares the house they stand in: every box in it that the crew left alone because something was inside.
     * A resident opens each one once more. What is in there then is recorded without credit, so it stays unspent. */
    String share(BlockPos owner) {
        var house = at(owner);
        if (house == null || yard(house)) throw new IllegalStateException("Stand inside a finished house of the crew.");
        int boxes = 0;
        for (var box : ledger.left().entrySet()) {
            var pos = new BlockPos(box.getKey().x(), box.getKey().y(), box.getKey().z());
            if (!box.getKey().dimension().equals("minecraft:overworld") || !house.covers(pos)) continue;
            wanted.put(pos, box.getValue());
            agreed.add(pos);
            boxes++;
        }
        if (boxes == 0) return "Nothing left to share in " + house.name() + ". Empty chests and barrels the crew built are shared on their own.";
        return (boxes == 1 ? "1 container" : boxes + " containers") + " in " + house.name()
                + " will be shared as soon as a resident has looked inside. What is in there now stays yours.";
    }

    /** A line for the owner about boxes in our houses that the crew keeps out of. Empty without any. */
    String unshared() {
        if (ledger.left().isEmpty()) return "";
        var homes = new java.util.TreeSet<>(ledger.left().values());
        return ledger.left().size() + (ledger.left().size() == 1 ? " container" : " containers") + " with your things in " + homes.first()
                + (homes.size() > 1 ? " and " + (homes.size() - 1) + " more" : "") + " stayed private. Stand in the house and use /olympus sharehouse to share.";
    }
    void answered(BlockPos pos) {
        wanted.remove(pos);
        agreed.remove(pos);
        open.entrySet().removeIf(site -> {
            if (site.getValue().stream().anyMatch(wanted::containsKey)) return false;
            ledger.surveyed(site.getKey());
            return true;
        });
    }

    /** The next box of this house to look into, nearest first. */
    BlockPos unseen(EntityPlayerMPFake p, Building house) {
        wanted.keySet().removeIf(this::recorded);
        int now = p.level().getServer().getTickCount();
        return wanted.keySet().stream().filter(pos -> house.covers(pos) && !avoids(p, pos, now) && !claims.inYard(pos))
                .min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition()))).orElse(null);
    }

    // ---- The decision ----

    void missed(EntityPlayerMPFake p, BlockPos pos) {
        missed.computeIfAbsent(p.getUUID(), key -> new HashMap<>()).put(pos.immutable(), p.level().getServer().getTickCount() + MISS);
    }

    private boolean avoids(EntityPlayerMPFake p, BlockPos pos, int now) {
        var own = missed.get(p.getUUID());
        if (own == null) return false;
        own.values().removeIf(until -> until <= now);
        return own.containsKey(pos);
    }

    /** Somebody did not get into this house. One may have been held up. After the second in a row the crew leaves it alone. */
    void shut(Building house, int now) { shut.put(house, now + (failed.merge(house, 1, Integer::sum) > 1 ? SHUT : AJAR)); }
    void entered(Building house) {
        failed.remove(house);
        shut.remove(house);
    }
    void crowded(Building house, int now) { crowded.put(house, now + CROWDED); }

    private boolean usable(EntityPlayerMPFake p, Building house, int now) {
        return shut.getOrDefault(house, 0) <= now && house.distance(p.blockPosition()) <= RANGE
                && Math.abs(house.min().getY() - p.getBlockY()) <= 48 && !yard(house);
    }

    /** Whether this place belongs to a site. Its crew goes in and out as the work asks. */
    boolean site(BlockPos pos) { return claims.inYard(pos); }

    /** Still a building site, or one again. */
    private boolean yard(Building house) {
        return claims.inYard(new BlockPos((house.min().getX() + house.max().getX()) / 2, house.min().getY() + 1,
                (house.min().getZ() + house.max().getZ()) / 2));
    }

    /** Free places for this item, or a full stack where nobody knows the slots at the moment. */
    int room(Entry entry, String item) {
        var space = ledger.space(entry);
        return space == null ? 64 : space.capacity(item);
    }

    private boolean ours(EntityPlayerMPFake p, Entry entry, Building house, int now) {
        return entry.crew() && entry.at().dimension().equals("minecraft:overworld") && house.covers(entry.pos())
                && !name(entry).isEmpty() && !room(entry) && !avoids(p, entry.pos(), now) && !Protection.blocked(p.level(), entry.pos());
    }

    /** Where this item goes in this house: to its own kind first, then to the nearest box with room. */
    BlockPos shelf(EntityPlayerMPFake p, Building house, String item) {
        int now = p.level().getServer().getTickCount();
        return ledger.entries().stream().filter(e -> ours(p, e, house, now) && room(e, item) > 0)
                .min(Comparator.comparing((Entry e) -> !e.items().containsKey(item)).thenComparing(e -> ledger.space(e) == null)
                        .thenComparingDouble(e -> e.pos().distSqr(p.blockPosition()))).map(Entry::pos).orElse(null);
    }

    /** The nearest building that can take this item. One that already holds it may be a little farther away. */
    private Building house(EntityPlayerMPFake p, String item) { return house(p, item, p.getInventory().countItem(Items.CHEST) > 0); }

    /** @param chest whether the resident has a chest to set up in there */
    private Building house(EntityPlayerMPFake p, String item, boolean chest) {
        int now = p.level().getServer().getTickCount();
        Building best = null;
        double score = Double.MAX_VALUE;
        for (var house : buildings()) {
            if (!usable(p, house, now)) continue;
            boolean holds = false, room = false;
            for (var entry : ledger.entries()) if (ours(p, entry, house, now) && room(entry, item) > 0) {
                room = true;
                holds |= entry.items().containsKey(item);
            }
            if (!room && unseen(p, house) == null && !(chest && extendable(house, now))) continue;
            double cost = house.distance(p.blockPosition()) - (holds ? 24 : 0) + (room ? 0 : 16);
            if (cost < score) { score = cost; best = house; }
        }
        return best;
    }

    /** Whether there may be a place for another chest in there. */
    private boolean extendable(Building house, int now) {
        // A settlement house has planned places for its chests, and Furnishings fills them.
        return crowded.getOrDefault(house, 0) <= now && settlement.completed().stream().noneMatch(home -> of(home).equals(house));
    }

    /** Whether a building near here can take a load, so that nobody needs a chest in the open. */
    boolean takes(EntityPlayerMPFake p, String item) {
        return p.level() == p.level().getServer().overworld() && house(p, item) != null;
    }

    /** The same for somebody who takes a chest down out here and brings it along. */
    boolean takesWithChest(EntityPlayerMPFake p, String item) {
        return p.level() == p.level().getServer().overworld() && house(p, item, true) != null;
    }

    /** One of our boxes in this house, full or not. It shows the way into the rooms. */
    BlockPos anyBox(EntityPlayerMPFake p, Building house) {
        int now = p.level().getServer().getTickCount();
        return ledger.entries().stream().filter(e -> ours(p, e, house, now)).map(Entry::pos)
                .min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition()))).orElse(null);
    }

    static boolean ready(EntityPlayerMPFake p) {
        return p.onGround() && Farm.ready(p) && p.level() == p.level().getServer().overworld() && p.getBlockY() >= SURFACE;
    }

    /** Carry goods into the best building, one after the other as {@code cargo} names them. Null when no building can take them. */
    HouseTrip unload(Agent agent, EntityPlayerMPFake p, Tasks tasks, Function<EntityPlayerMPFake, HomeChest.Gift> cargo) {
        var first = ready(p) ? cargo.apply(p) : null;
        var house = first == null ? null : house(p, first.item());
        return house == null ? null : HouseTrip.unload(tasks, agent, house, cargo);
    }

    /** One stack. A small gift, like six loaves to spare, is worth a walk to a house close by and no more. */
    HouseTrip put(Agent agent, EntityPlayerMPFake p, Tasks tasks, HomeChest.Gift gift) {
        return gift.count() < SMALL && buildings().stream().noneMatch(house -> house.distance(p.blockPosition()) <= CLOSE) ? null
                : deliver(agent, p, tasks, gift);
    }

    /** One stack, from anywhere in range. */
    HouseTrip deliver(Agent agent, EntityPlayerMPFake p, Tasks tasks, HomeChest.Gift gift) {
        int before = count(p, gift.item());
        return unload(agent, p, tasks, actor -> {
            int left = gift.count() - (before - count(actor, gift.item()));
            return left > 0 && count(actor, gift.item()) >= left ? new HomeChest.Gift(gift.item(), left) : null;
        });
    }

    static int count(EntityPlayerMPFake p, String item) {
        return StorageLedger.totals(MenuActions.inventory(p)).getOrDefault(item, 0);
    }

    /** Fetch what the crew has put by in one of its buildings. */
    Skill fetch(Agent agent, EntityPlayerMPFake p, Tasks tasks, java.util.Set<BlockPos> tried, StockRun.Need need) {
        if (!ready(p)) return null;
        int now = p.level().getServer().getTickCount();
        Entry best = null;
        Building from = null;
        double score = Double.MAX_VALUE;
        var houses = buildings().stream().filter(house -> usable(p, house, now)).toList();
        for (var entry : ledger.entries()) {
            if (entry.credited().isEmpty() || tried.contains(entry.pos()) || need.match(entry) == null) continue;
            for (var house : houses) {
                if (!ours(p, entry, house, now)) continue;
                double cost = Math.sqrt(entry.pos().distSqr(p.blockPosition())) - Math.min(32, need.match(entry).count()) * 0.5;
                if (cost < score) { score = cost; best = entry; from = house; }
            }
        }
        if (best == null) return null;
        tried.add(best.pos());
        return new StockRun(HouseTrip.fetch(tasks, agent, from, best.pos(), need.match(best)), best.pos());
    }

    record Pick(BlockPos box, HomeChest.Gift gift) {}

    /**
     * The nearest box in this house with something of what is due, one that nobody stands at before one in use.
     * @param barred the box that this one could not click last, or null, see {@link #order}
     */
    Pick pick(EntityPlayerMPFake p, Building house, Map<String, Integer> due, BlockPos barred) {
        int now = p.level().getServer().getTickCount();
        return ledger.entries().stream().filter(e -> !e.credited().isEmpty() && ours(p, e, house, now)).flatMap(e -> due.entrySet().stream()
                        .filter(d -> d.getValue() > 0 && e.credited().getOrDefault(d.getKey(), 0) > 0 && TransferPlan.crewCargo(d.getKey()))
                        .map(d -> new Pick(e.pos(), new HomeChest.Gift(d.getKey(), Math.min(64, Math.min(d.getValue(), e.credited().get(d.getKey())))))))
                .min(order(p.blockPosition(), box -> claims.inUse(p, box), barred)).orElse(null);
    }

    /**
     * Which box comes first. One that could not be clicked comes with those in use: at s09-deal5 and s09-deal6 somebody waited for the same box right in the line to it. The one
     * whose turn it was tried it four times and left without the logs in the other boxes.
     */
    static Comparator<Pick> order(BlockPos at, java.util.function.Predicate<BlockPos> used, BlockPos barred) {
        return Comparator.comparing((Pick pick) -> used.test(pick.box()) || pick.box().equals(barred)).thenComparing(pick -> pick.box().distSqr(at)).thenComparing(pick -> -pick.gift().count())
                .thenComparing(pick -> pick.gift().item());
    }

    /** Blocks for a site that lie in one house. @param way from the site to its walls */
    record Lot(Building house, double way, Map<String, Integer> goods) {}

    /** What the crew has of these items in its houses round a place on the surface, no more of each than is due. */
    List<Lot> lots(BlockPos at, Map<String, Integer> due, int now) {
        var lots = new ArrayList<Lot>();
        if (at.getY() + 1 < SURFACE || due.isEmpty()) return lots;
        for (var house : buildings()) {
            double way = house.distance(at);
            if (shut.getOrDefault(house, 0) > now || way > RANGE || Math.abs(house.min().getY() - at.getY()) > RISE || yard(house)) continue;
            var goods = new HashMap<String, Integer>();
            for (var entry : ledger.entries()) {
                if (!entry.crew() || !entry.at().dimension().equals("minecraft:overworld") || !house.covers(entry.pos()) || room(entry)) continue;
                entry.credited().forEach((item, count) -> { if (due.containsKey(item)) goods.merge(item, count, Integer::sum); });
            }
            goods.replaceAll((item, count) -> Math.min(count, due.get(item)));
            if (!goods.isEmpty()) lots.add(new Lot(house, way, goods));
        }
        return lots;
    }

    /**
     * Whether a house of the crew on somebody's way to a site has a load for it, in its boxes or in the furnaces beside it. Asks the books and nothing of the site, which
     * may not have begun. One pass over the boxes for each house, and one over the furnaces.
     * @param uses what the site can use, see {@link HouseStock#uses}
     */
    boolean onWay(EntityPlayerMPFake p, Building site, Map<String, Integer> uses) {
        if (!ready(p) || !SchematicBuild.roomy(p)) return false;
        recall(p.level());
        var here = p.blockPosition();
        double way = site.distance(here);
        for (var lot : lots(site.min(), uses, p.level().getServer().getTickCount())) if (lot.house().distance(here) <= way && HouseStock.stocked(lot.goods())) return true;
        for (var house : buildings()) if (house.distance(site.min()) <= LENT && HearthRun.passes(SiteKiln.cell(here), Hearth.of(house), SiteKiln.cell(site.min()))
                && (claims.loads.unseen(Hearth.of(house), SiteKiln.cell(here), p.level().getServer().getTickCount()) != null
                || claims.loads.holding(Hearth.of(house)).values().stream().mapToInt(Integer::intValue).sum() >= HouseStock.FEW)) return true;
        return false;
    }

    /**
     * What the houses of the settlement close to here hold of these, as the books say, for {@link Furnishings#withdraw}. One pass over the boxes for each.
     */
    Map<String, Integer> rooms(BlockPos at, Map<String, Integer> due) {
        var all = new HashMap<String, Integer>();
        for (var home : settlement.completed()) {
            if (at.distSqr(new BlockPos(home.x(), home.y(), home.z())) > RoomTrip.FAR * RoomTrip.FAR) continue;
            var goods = new HashMap<String, Integer>();
            for (var entry : ledger.entries()) {
                var pos = entry.pos();
                if (!entry.crew() || !entry.home().isEmpty() || !entry.at().dimension().equals("minecraft:overworld") || claims.inYard(pos)
                        || !home.covers(pos.getX(), pos.getY(), pos.getZ()) && !Commons.holds(home, pos)) continue;
                entry.credited().forEach((item, count) -> { if (due.containsKey(item)) goods.merge(item, count, Integer::sum); });
            }
            goods.replaceAll((item, count) -> Math.min(count, due.get(item)));
            HouseStock.visits(goods, RoomTrip.VISITS).forEach((item, count) -> all.merge(item, count, Integer::sum));
        }
        all.replaceAll((item, count) -> Math.min(count, due.get(item)));
        return all;
    }

    /** A house that a loaded resident can walk to from here, the free slots in its boxes, and what of the crew's own lies in them. */
    record Shelves(Building house, int free, Map<String, Integer> goods) {}

    /** The nearest one first. The rooms of the settlement have their own shelves and do not count. */
    List<Shelves> shelves(EntityPlayerMPFake p) {
        int now = p.level().getServer().getTickCount();
        var all = new ArrayList<Shelves>();
        for (var house : buildings()) {
            if (!usable(p, house, now)) continue;
            int free = 0;
            var goods = new HashMap<String, Integer>();
            for (var entry : ledger.entries()) {
                if (!ours(p, entry, house, now)) continue;
                var space = ledger.space(entry);
                // Nobody has looked since the restart. What is known to lie in there takes at least so many slots.
                free += space != null ? space.empty() : Math.max(0, BoxSlots.SIZE - entry.items().values().stream().mapToInt(count -> Math.ceilDiv(count, 64)).sum());
                entry.credited().forEach((item, count) -> goods.merge(item, count, Integer::sum));
            }
            all.add(new Shelves(house, free, goods));
        }
        all.sort(Comparator.comparingDouble(shelves -> shelves.house().distance(p.blockPosition())));
        return all;
    }

    /** A visit for several stacks: to the house with most of what is due, a near one before one far away. */
    HouseTrip fetch(Agent agent, EntityPlayerMPFake p, Tasks tasks, Map<String, Integer> due, List<Lot> lots) {
        if (!ready(p) || due.isEmpty()) return null;
        int now = p.level().getServer().getTickCount();
        Building best = null;
        double most = 0;
        for (var lot : lots) {
            if (!usable(p, lot.house(), now) || pick(p, lot.house(), due, null) == null) continue;
            int pieces = due.entrySet().stream().mapToInt(e -> Math.min(e.getValue(), lot.goods().getOrDefault(e.getKey(), 0))).sum();
            double worth = pieces - lot.house().distance(p.blockPosition());
            if (best == null || worth > most) {
                best = lot.house();
                most = worth;
            }
        }
        if (best == null) return null;
        // What lies in another house is not promised to anybody by this visit.
        var house = best;
        var part = new HashMap<String, Integer>();
        for (var lot : lots) if (lot.house().equals(house)) lot.goods().forEach((item, count) -> { if (due.containsKey(item)) part.put(item, Math.min(count, due.get(item))); });
        return HouseTrip.fetch(tasks, agent, house, part);
    }

    /** A look into boxes that a building receipt names, for somebody with nothing better to do. */
    HouseTrip look(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        if (wanted.isEmpty() || !ready(p)) return null;
        int now = p.level().getServer().getTickCount();
        for (var house : buildings()) if (usable(p, house, now) && unseen(p, house) != null)
            return HouseTrip.unload(tasks, agent, house, actor -> null);
        return null;
    }

    /** Out of a finished house whose door is shut. A plain walk never opens one, so whoever was called off in there
     * would stay for good. */
    Skill leave(EntityPlayerMPFake p) {
        if (!p.onGround() || !Farm.ready(p) || p.level() != p.level().getServer().overworld()) return null;
        var house = at(p.blockPosition());
        return house == null || yard(house) ? null : HouseWalk.out(house, sight(house), claims);
    }

    /** The closest chest of ours in the open that this resident may clear away, if a building stands near enough. */
    Entry astray(EntityPlayerMPFake p, int range) {
        int now = p.level().getServer().getTickCount();
        if (buildings().stream().noneMatch(house -> usable(p, house, now))) return null;
        return ledger.entries().stream().filter(e -> loose(e) && !avoids(p, e.pos(), now)
                        && Math.abs(e.at().y() - p.getBlockY()) <= 16 && e.pos().distSqr(p.blockPosition()) <= (double) range * range)
                .min(Comparator.comparingDouble(e -> e.pos().distSqr(p.blockPosition()))).orElse(null);
    }

    /** Whether the crew has a chest in the open around here already, however full. One a place is enough. */
    boolean dropped(Level level, BlockPos here, int range) {
        String dimension = level.dimension().identifier().toString();
        return ledger.entries().stream().anyMatch(e -> e.crew() && e.at().dimension().equals(dimension)
                && e.pos().distSqr(here) <= (double) range * range && name(e).isEmpty());
    }
}
