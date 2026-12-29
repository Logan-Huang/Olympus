package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** Same order and total stock twice. Only the second crew has another equipped scout without spruce. */
public final class SeedCustodyProbe implements SiteLab {
    private static final Agent HOLDER = new Agent("Atlas", "Atlas"), PEER = new Agent("Athena", "Athena");
    private static final List<Agent> CREW = List.of(HOLDER, PEER, new Agent("Apollo", "Apollo"));
    private static final String LOG = "spruce_log", PANE = "glass_pane";
    private static final int RADIUS = 33, SIDE = 2 * RADIUS + 1;
    private final Skill[] workers = new Skill[CREW.size()];
    private Tasks tasks;
    private SchematicBuild site;
    private BlockPos center;
    private int staged, start, dispatch, travel, paid;
    private boolean joined, alternate, grid;

    @Override public int limit() { return 2400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            return false;
        }
        // AgentManager ticks in admission order. Let the holder consider the unclaimed trip first.
        if (!joined) {
            if (player(server, HOLDER) == null) return false;
            joined = true;
            for (var a : CREW.subList(1, CREW.size())) command.accept("spawn " + a.alias());
            return false;
        }
        int now = server.getTickCount();
        if (center == null) {
            if (!SiteStage.here(server, CREW)) return false;
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 120));
            for (var a : CREW) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            SiteStage.kit(player(server, HOLDER), Map.of("spruce_sapling", 1, "glass", 6, "iron_axe", 1));
            stage(server, now);
            return false;
        }
        if (site == null) {
            if (now - staged < 40) return false;
            begin(server, now);
            return false;
        }
        if (!observe(server, now)) return false;
        site.pause();
        for (var a : CREW) tasks.cancel(a, player(server, a));
        if (alternate) return true;
        // Independent second yard. The holder keeps the original six glass and the original seed.
        alternate = true;
        stage(server, now);
        return false;
    }

    private BlockPos feet(int i) { return i == 0 ? center : i == 1 ? center.east(6) : center.west(6); }

    private void stage(MinecraftServer server, int now) {
        center = new BlockPos(alternate ? 260 : 120, SiteStage.FLOOR, 90);
        for (int i = 0; i < CREW.size(); i++) {
            var p = player(server, CREW.get(i));
            SiteStage.put(p, feet(i));
            if (i > 0) {
                SiteStage.kit(p, Map.of("iron_axe", 1));
                if (!alternate || i == 2) SiteStage.give(p, LOG, alternate ? 2 : 1);
            }
        }
        server.overworld().setBlockAndUpdate(center.north().east(), Blocks.CRAFTING_TABLE.defaultBlockState());
        site = null;
        staged = now;
        dispatch = travel = paid = 0;
        grid = false;
    }

    private void begin(MinecraftServer server, int now) {
        // Two scan ticks initialize all bodies before dispatch. Every flat planting candidate (±32)
        // is inside the actual yard reservation. The existing table occupies an unspecified cell.
        var cells = new short[SIDE * SIDE * 2];
        Arrays.fill(cells, (short) -1);
        var model = new SchematicFile.Model("schem", SIDE, 2, SIDE,
                List.of("minecraft:spruce_log[axis=y]", "minecraft:glass_pane"), cells, 10, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        for (int i = 0; i < 6; i++) cells[model.index(RADIUS - 3 + i, 0, RADIUS - 7)] = 0;
        for (int i = 0; i < 4; i++) cells[model.index(RADIUS - 3 + 2 * i, 0, RADIUS + 4)] = 1;
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Seed-custody.schem", model, recipes, Map.of());
        site = new SchematicBuild(plan, center.offset(-RADIUS, 0, -RADIUS), CREW.subList(1, CREW.size()), tasks,
                new SchematicArchive(Path.of("seed-custody-" + alternate + ".json")), recipes, null);
        SiteStage.looked(site, "spruce_log");
        tasks.claims().reserveYard(site, site.area());
        var holder = player(server, HOLDER);
        check(site.due().equals(Map.of(LOG, 6, PANE, 4)) && holder.getInventory().countItem(Items.GLASS) == 6
                && center.north().east().equals(Workshop.withinReach(holder, Blocks.CRAFTING_TABLE, pos -> true))
                && SchematicSupply.readyCraft(PANE, SchematicSupply.held(holder)), "Missing payment or bench " + site.due());
        for (int i = 0; i < CREW.size(); i++) {
            var a = CREW.get(i);
            var p = player(server, a);
            int logs = i == 0 || alternate && i == 1 ? 0 : alternate ? 2 : 1;
            check(p.onGround() && p.blockPosition().equals(feet(i)) && p.getInventory().countItem(Items.SPRUCE_LOG) == logs
                    && SchematicSupply.fieldReady(p) && Combat.readyForArrows(p) && !CaveAscent.underBank(p),
                    "Bad setup for " + a.alias());
            workers[i] = i == 0 ? site.volunteer(a, p) : site.member(a);
            check(workers[i] != null, "Could not assign " + a.alias());
            tasks.start(a, p, UUID.randomUUID(), workers[i], site::finished);
        }
        start = now;
    }

    private boolean observe(MinecraftServer server, int now) {
        int age = now - start;
        for (int i = 0; i < CREW.size(); i++) {
            var a = CREW.get(i);
            var p = player(server, a);
            check(p != null && Survival.allowed(a, p) && tasks.assigned(a, workers[i])
                    && p.getInventory().countItem(Items.SPRUCE_SAPLING) == (i == 0 ? 1 : 0)
                    && p.getStats().getValue(Stats.ITEM_USED, Items.SPRUCE_SAPLING) == 0
                    && p.getStats().getValue(Stats.ITEM_DROPPED, Items.SPRUCE_SAPLING) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_SAPLING) == 0,
                    "Lost assignment or seed custody " + a.alias() + " " + site.actions());
        }
        var holder = player(server, HOLDER);
        var scout = alternate ? 1 : 0;
        var child = read(workers[scout], "child");
        boolean scouting = child instanceof MaterialTrip trip && trip.item().equals(LOG) && !trip.homebound()
                && child == read(workers[scout], "expedition");
        if (dispatch == 0 && scouting) {
            var custody = read(workers[0], "seedCustody");
            int tried = (int) read(workers[0], "lastSpruceOffer");
            var job = read(workers[0], "child");
            boolean local = job instanceof SiteErrand run && run.load().work() == SupplyPlan.Work.CRAFT
                    && run.load().item().equals(PANE) && run.load().count() == 16;
            String facts = "alternate=" + alternate + " age=" + age + " tried=" + tried + " retry=" + read(workers[0], "nextPlant")
                    + " checked=" + read(custody, "checked") + " started=" + read(custody, "started") + " " + site.actions();
            Olympus.LOG.info("SEED_CUSTODY dispatch {}", facts);
            check(tried >= start && (int) read(workers[0], "nextPlant") == tried + 240
                    && (int) read(custody, "checked") == tried && (int) read(custody, "started") == (alternate ? tried : -1)
                    && local == alternate && site.scouting().equals(List.of(LOG)), "Wrong post-search choice " + facts);
            dispatch = age;
        }
        var at = player(server, CREW.get(scout)).blockPosition();
        if (scouting && travel == 0 && feet(scout).atY(at.getY()).distSqr(at) >= 16) travel = age;
        if (holder.containerMenu instanceof CraftingMenu bench && bench.getInputGridSlots().stream()
                .filter(s -> s.getItem().is(Items.GLASS)).mapToInt(s -> s.getItem().getCount()).sum() == 6) grid = true;
        int made = holder.getStats().getValue(Stats.ITEM_CRAFTED, Items.GLASS_PANE);
        int glass = holder.getInventory().countItem(Items.GLASS);
        if (!alternate) check(glass == 6 && !grid && made == 0, "Control spent the glass");
        if (alternate && paid == 0) {
            check(!(read(workers[0], "child") instanceof MaterialTrip), "Holder left before payment " + site.actions());
            if (made > 0) {
                check(dispatch > 0 && grid && glass == 0 && made == 16 && holder.getInventory().countItem(Items.GLASS_PANE) == 16,
                        "Unpaid batch grid=" + grid + " glass=" + glass + " made=" + made);
                paid = age;
            }
        }
        if (age >= 400) {
            var custody = read(workers[0], "seedCustody");
            throw new AssertionError("Custody timeout alternate=" + alternate + " dispatch=" + dispatch + " paid=" + paid
                    + " travel=" + travel + " grid=" + grid + " glass=" + glass + " made=" + made
                    + " tried=" + read(workers[0], "lastSpruceOffer") + " retry=" + read(workers[0], "nextPlant")
                    + " checked=" + read(custody, "checked") + " started=" + read(custody, "started")
                    + " open=" + site.due() + " actions=" + site.actions());
        }
        if (dispatch == 0 || travel == 0 || alternate && paid == 0) return false;
        Olympus.LOG.info("SEED_CUSTODY alternate={} scout={} dispatch={} travel={} paid={} glass={} made={} seed=1",
                alternate, CREW.get(scout).alias(), dispatch, travel, paid, glass, made);
        return true;
    }

    /** Observe the private retry and dispatch receipts without invoking or modifying the selector. */
    private static Object read(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(name, e);
        }
    }
}
