package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Keeps the crew's access to materials current. Every few seconds the server thread copies what everybody carries, what the
 * opened crew chests hold and which ways are open. One background thread judges the copy, so a lit portal or a fresh
 * Silk Touch pickaxe shows up in the next design without a restart.
 */
final class MaterialDesk implements AutoCloseable {
    private static final int PERIOD = 100, MOST = 1_000_000;
    /** A house is supplied from storage that its crew walks to in passing. */
    private static final int WALK = 48;

    /** For the desktop: one row for every item the civilization knows. */
    record Row(String item, String state, int stock, String reason, Boolean limited) {}

    private final MinecraftServer server;
    private final Supplier<Set<String>> known;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("Olympus materials").factory());
    private PortalBook portals;
    private ForageMap forage;
    private MaterialAccess.Skills skills;
    private CompletableFuture<MaterialAccess> judging;
    private MaterialAccess current;
    private List<Row> rows = List.of();
    private int next;

    MaterialDesk(MinecraftServer server, Supplier<Set<String>> known) {
        this.server = server;
        this.known = known;
    }

    /** The crew's own notes tell where a lit portal stands and where somebody saw something rare. */
    void notes(PortalBook portals, ForageMap forage) {
        this.portals = portals;
        this.forage = forage;
    }

    /** The order of work for the project on show. */
    record Review(String project, MaterialOrder order) {}
    private record Question(String project, Map<String, Integer> bill, MaterialAccess access) {}
    private Question asked;
    private CompletableFuture<Review> reviewing;
    private Review review;

    /** What the selected project still takes, by today's stock and access. Null while it is being worked out. */
    Review review(LiveSnapshot.Project project) {
        if (reviewing != null && reviewing.isDone()) {
            review = reviewing.isCompletedExceptionally() ? null : reviewing.join();
            reviewing = null;
        }
        if (project == null || project.schematic() == null || current == null) return null;
        String name = project.schematic().fingerprint();
        if (reviewing == null) {
            var question = new Question(name, due(project), current);
            if (!question.equals(asked)) {
                asked = question;
                reviewing = CompletableFuture.supplyAsync(() -> new Review(name, MaterialOrder.of(question.bill(), question.access())), worker);
            }
        }
        return review != null && review.project().equals(name) ? review : null;
    }

    /** A preview takes the whole bill. A running site takes what is left of it. */
    private static Map<String, Integer> due(LiveSnapshot.Project project) {
        if (!project.status().startsWith("preview")) return project.materials();
        var bill = new HashMap<String, Integer>();
        for (var line : project.schematic().materials()) bill.merge(line.item().equals("grass_block") ? "dirt" : line.item(), line.count(), Integer::sum);
        return bill;
    }

    /** Null until the first judgement, a moment after the start. */
    MaterialAccess current() { return current; }
    List<Row> rows() { return rows; }

    void tick(EntityPlayerMPFake[] players, List<StorageLedger.Chest> storage) {
        if (judging != null) {
            if (!judging.isDone()) return;
            var done = judging;
            judging = null;
            if (done.isCompletedExceptionally()) {
                Olympus.LOG.warn("event=material_access_failed type={}", done.exceptionNow().getClass().getSimpleName());
            } else adopt(done.join());
        }
        if (server.getTickCount() < next) return;
        next = server.getTickCount() + PERIOD;
        if (skills == null) skills = MaterialGates.skills(SchematicRecipes.capture(server));
        var crew = Arrays.stream(players).filter(Objects::nonNull).toList();
        var facts = facts(crew, storage);
        var last = current;
        if (last != null && facts.equals(last.facts)) return;
        var book = skills;
        judging = CompletableFuture.supplyAsync(() -> last != null && last.facts.sameWays(facts)
                ? last.stocked(facts.stock()) : MaterialAccess.of(facts, book), worker);
    }

    private void adopt(MaterialAccess fresh) {
        var before = current;
        current = fresh;
        rows = fresh.entries().stream().map(e -> new Row(e.item(), e.state().id(), e.stock(), e.reason(),
                e.open() || e.state() == MaterialAccess.State.DISCOVERED ? null : true)).toList();
        if (before != null && before.facts.sameWays(fresh.facts)) return;
        var opened = new java.util.TreeSet<String>();
        long open = 0;
        for (var entry : fresh.entries()) if (entry.open()) {
            open++;
            if (before == null || before.get(entry.item()) == null || !before.get(entry.item()).open())
                opened.add(BlockFamilies.ofItem(entry.item()));
        }
        Olympus.LOG.info("event=material_access known={} open={} era={} opened={}", fresh.entries().size(), open, fresh.era(),
                before == null ? "start" : opened);
    }

    private MaterialAccess.Facts facts(List<EntityPlayerMPFake> crew, List<StorageLedger.Chest> storage) {
        var stock = new HashMap<String, Integer>();
        var tools = new HashSet<String>();
        boolean silk = false, nether = portals != null && portals.lit();
        for (var p : crew) {
            pack(p, stock);
            for (int slot = 0; slot < 36; slot++) {
                var stack = p.getInventory().getItem(slot);
                if (!stack.isEmpty() && stack.isDamageableItem() && FieldTools.usable(stack)) tools.add(LiveSnapshot.item(stack));
            }
            silk |= StudioHarvest.silk(p) >= 0;
            nether |= p.level().dimension() == Level.NETHER;
        }
        for (var chest : storage) chest.available().forEach((item, count) -> add(stock, item, count));
        tools.addAll(stock.keySet());
        tools.retainAll(MaterialGates.TOOLS.values());
        var seen = known.get();
        return new MaterialAccess.Facts(seen, stock, tools, MaterialGates.shut(seen, silk, nether, item -> promising(item, crew)));
    }

    /** An empty Nether trip is not repeated for a while. Rare things take a place within the distance that such a trip goes. */
    private boolean promising(String item, List<EntityPlayerMPFake> crew) {
        if (HaulPlan.known(item)) return portals == null || !portals.notes().resting(item, server.overworld().getGameTime());
        return forage != null && crew.stream().anyMatch(p -> p.level().dimension() == Level.OVERWORLD
                && forage.sighted(item, p.getBlockX(), p.getBlockZ(), MaterialTrip.KNOWN, server.getTickCount()));
    }

    /** The crew of one site with its own packs and the shared chests around it. */
    MaterialAccess at(BlockPos center, List<EntityPlayerMPFake> crew, List<StorageLedger.Chest> storage) {
        if (current == null) return null;
        var stock = new HashMap<String, Integer>();
        for (var p : crew) pack(p, stock);
        for (var chest : storage) if (chest.dimension().equals(PortalBook.OVERWORLD)
                && center.distSqr(new BlockPos(chest.x(), chest.y(), chest.z())) <= WALK * WALK)
            chest.available().forEach((item, count) -> add(stock, item, count));
        return current.stocked(stock);
    }

    /**
     * What there is to draw a house at this place with: the boxes from which a site fetches its material, and what those have to spare who come when it calls.
     * Everybody keeps some logs for tools, and of twenty-five people that alone is more than half a lodge.
     */
    static Map<String, Integer> gathered(BlockPos center, List<EntityPlayerMPFake> crew, List<StorageLedger.Chest> storage) {
        var goods = new HashMap<String, Integer>();
        for (var p : crew) if (near(center, p.blockPosition(), MinerCall.NEAR)) {
            var pack = new HashMap<String, Integer>();
            pack(p, pack);
            Stockpile.spare(pack, goods);
        }
        for (var chest : storage) if (HomeStores.fetched(center, chest)) chest.available().forEach((item, count) -> add(goods, item, count));
        return goods;
    }

    /** Blocks round a site within which the crew fells the trees for it. The next load of that wood is a walk of half a minute. */
    static final int TREES = 64;

    /**
     * The wood to draw a house in at this place, see {@link Stockpile#drawn}. Everybody counts who comes when the site calls, not only the one who was asked.
     * The furthest ring looks at 9,409 chunks, once for each question to the architect.
     */
    String wood(BlockPos center, List<StorageLedger.Chest> storage, GroveChart chart) {
        var crew = server.overworld().players().stream().filter(EntityPlayerMPFake.class::isInstance).map(EntityPlayerMPFake.class::cast).toList();
        var goods = gathered(center, crew, storage);
        var rings = new java.util.TreeMap<Integer, Map<String, Integer>>();
        String wood = Stockpile.drawn(goods, ring -> {
            Map<String, Integer> trees = forage == null ? Map.of() : forage.woods.logs(center.getX(), center.getZ(), ring, chart::leaves);
            rings.put(ring, trees);
            return trees;
        });
        Olympus.LOG.info("event=house_wood at={} wood={} ready={} trees={}", center.toShortString(), wood, goods, rings);
        return wood;
    }

    static boolean near(BlockPos center, BlockPos at, int blocks) { return Math.hypot(center.getX() - at.getX(), center.getZ() - at.getZ()) <= blocks; }

    private static void pack(EntityPlayerMPFake p, Map<String, Integer> stock) {
        for (var stack : MenuActions.inventory(p)) if (stack.count() > 0 && !stack.id().contains(":")) add(stock, stack.id(), stack.count());
    }

    private static void add(Map<String, Integer> stock, String item, int count) {
        if (count > 0) stock.merge(item, count, (a, b) -> Math.min(MOST, a + b));
    }

    @Override public void close() { worker.shutdownNow(); }
}
