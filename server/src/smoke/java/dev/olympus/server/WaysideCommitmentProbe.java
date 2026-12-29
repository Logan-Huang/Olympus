package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** Disposable snapshots of the real second scout's quote. No test of travel, mining or expedition selection. */
public final class WaysideCommitmentProbe implements SiteLab {
    private static final BlockPos SITE = new BlockPos(100, SiteStage.FLOOR, 100);
    private static final String CLAY = "clay_ball", MAIN = "spruce_log";
    private static final Agent A = new Agent("Atlas", "Atlas"), B = new Agent("Athena", "Athena");
    private static final List<Agent> CREW = List.of(A, B, new Agent("Hermes", "Hermes"));
    // Before the cap, count only the uncollected part of the first eight. After it, count only real stock.
    // Five brick blocks cost 20 balls. With four in the pack and four still promised, B should see 12.
    private record Trial(int bricks, int picked, int atSeven, int atEight) {}
    private static final List<Trial> CASES = List.of(new Trial(2, 0, 0, 8), new Trial(2, 4, 0, 4),
            new Trial(5, 4, 12, 16), new Trial(2, 8, 0, 0), new Trial(5, 8, 12, 12));
    private final List<String> differences = new ArrayList<>();
    private int joined, trial, stops;
    private record Control(Tasks tasks, Skill scout, MaterialTrip trip) {}
    private Control control;
    private Skill other;
    private Wayside first;
    private Wayside.Stop pending;
    private int before, receipts, wait;

    @Override public int limit() { return 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (joined < CREW.size()) {
            if (server.getPlayerList().getPlayerCount() != joined) return false;
            if (joined > 0) command.accept("mode " + CREW.get(joined - 1).alias() + " manual");
            command.accept("spawn " + CREW.get(joined++).alias());
            return false;
        }
        if (!SiteStage.here(server, CREW)) return false;
        var a = player(server, A);
        var b = player(server, B);
        var test = CASES.get(trial);
        try {
            if (first == null) {
                if (trial == 0) command.accept("mode " + CREW.getLast().alias() + " manual");
                SiteStage.kit(a, Map.of());
                SiteStage.kit(b, Map.of());
                // An unsurveyed site admits volunteers within 16 blocks of the yard.
                SiteStage.put(a, SITE.north(8));
                SiteStage.put(b, SITE.south(10));
                start(server, a, b, test);
                stage(a);
                return false;
            }
            if (control != null) {
                // SiteStage.here has seen both players grounded on a later tick at the first bank.
                ownership(control.tasks(), control.scout(), a, b);
                active(control.scout(), control.trip());
                control = null;
                return false;
            }
            // Each independent bank is beyond the miss radius. Let the actual sight and stop counter
            // admit the stop. The returned stack at the seventh stop is fixture input, never a mined receipt.
            if (pending == null) {
                pending = first.look(a, 0);
                check(pending != null && pending.item().equals(CLAY) && pending.find().pos().equals(bed(a))
                        && pending.count() == (stops < 7 ? 8 : 8 - test.picked()), "Unexpected stop " + stops + " " + pending);
                before = a.getInventory().countItem(Items.CLAY_BALL);
                if (++stops == 7 && test.picked() > 0) {
                    receipts = a.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CLAY_BALL);
                    wait = 0;
                    check(server.overworld().addFreshEntity(new ItemEntity(a.level(), a.getX(), a.getY() + .1,
                            a.getZ(), new ItemStack(Items.CLAY_BALL, test.picked()), 0, 0, 0)), "Failed to stage drop");
                    return false;
                }
            }
            int held = a.getInventory().countItem(Items.CLAY_BALL);
            if (stops == 7 && test.picked() > 0) {
                if (held == before && ++wait <= 40) return false;
                check(a.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CLAY_BALL) - receipts == test.picked(),
                        "Missing pickup receipt");
            }
            first.left(pending, held - before, a.blockPosition());
            pending = null;
            if (stops >= 7) {
                check(held == test.picked() && b.getInventory().countItem(Items.CLAY_BALL) == 0, "Pack changed");
                int expected = stops == 7 ? test.atSeven() : test.atEight();
                var next = quote(other, b);
                int actual = offered(next, b);
                String row = "balls=" + test.bricks() * 4 + " stops=" + stops + " held=" + held
                        + " expected=" + expected + " offered=" + actual;
                Olympus.LOG.info("WAYSIDE_COMMITMENT {}", row);
                if (actual != expected) differences.add(row);
                if (stops == 8 || held == 8) {
                    first = null;
                    stops = 0;
                    if (++trial == CASES.size()) {
                        check(differences.isEmpty(), "Wrong second-scout offers " + differences);
                        return true;
                    }
                    return false;
                }
            }
            stage(a);
            return false;
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private void start(MinecraftServer server, EntityPlayerMPFake a, EntityPlayerMPFake b, Trial test)
            throws ReflectiveOperationException {
        var cells = new HashMap<BlockPos, String>();
        for (int x = 0; x < 24; x++) cells.put(new BlockPos(x, 0, 0), "minecraft:spruce_log");
        for (int x = 0; x < test.bricks(); x++) cells.put(new BlockPos(x, 0, 1), "minecraft:bricks");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("WaysideCommitment", 24, 1, 2, cells));
        var tasks = StockProbe.tasks();
        var site = new SchematicBuild(plan, SITE, List.of(CREW.getLast()), tasks,
                new SchematicArchive(Path.of("wayside-commitment.json")), SchematicRecipes.capture(server), null);
        check(site.due().equals(Map.of(MAIN, 24, "bricks", test.bricks())), "Wrong drawing bill");
        var scout = site.volunteer(A, a);
        other = site.volunteer(B, b);
        check(scout != null && other != null, "Missing scout");
        first = quote(scout, a);
        check(offered(first, a) == 8, "Wrong initial promise");
        var trip = MaterialTrip.expedition(tasks.claims(), a, MAIN, 24, SITE, SITE.offset(23, 0, 1), 0).also(first);
        if (trial == 0) control = new Control(tasks, scout, trip);
        else active(scout, trip);
    }

    /** Only stage the active child. Never write reservations, recall flags or inventory counts. */
    private static void active(Skill owner, Skill step) throws ReflectiveOperationException {
        var child = owner.getClass().getDeclaredField("child");
        child.setAccessible(true);
        child.set(owner, step);
    }

    private static int offered(Wayside offer, EntityPlayerMPFake p) {
        return offer == null ? 0 : offer.wanted(CLAY, p.blockPosition());
    }

    private void expect(String phase, EntityPlayerMPFake b, int expected) throws ReflectiveOperationException {
        int actual = offered(quote(other, b), b);
        Olympus.LOG.info("WAYSIDE_OWNER phase={} expected={} offered={}", phase, expected, actual);
        if (actual != expected) differences.add(phase + " expected=" + expected + " offered=" + actual);
    }

    /** Two bricks. No clay in either pack. The original eight stop-count quotes run separately. */
    private void ownership(Tasks tasks, Skill scout, EntityPlayerMPFake a, EntityPlayerMPFake b)
            throws ReflectiveOperationException {
        var to = SITE.offset(23, 0, 1);
        var side = quote(scout, a);
        var direct = new MaterialTrip(tasks.claims(), a, MAIN, 24, SITE, to).also(side);
        active(scout, direct);
        expect("direct", b, 0);
        direct.also(null);
        expect("direct-cleared", b, 8);
        direct.also(side).recall();
        expect("direct-recalled", b, 8);
        direct.stop(a);

        var main = new SupplyPlan.Load(SupplyPlan.Work.GATHER, MAIN, 24);
        var errand = new SiteErrand(tasks, A, main, List.of(), SITE, to, null);
        var nested = new MaterialTrip(tasks.claims(), a, MAIN, 24, SITE, to).also(side);
        active(scout, errand);
        active(errand, nested);
        expect("nested", b, 0);
        nested.also(null);
        expect("nested-cleared", b, 8);
        nested.also(side);
        expect("nested-restored", b, 0);
        errand.stop(a);
        expect("child-ended", b, 8);
        active(errand, new MaterialTrip(tasks.claims(), a, MAIN, 24, SITE, to).also(side));
        expect("replacement", b, 0);
        var cut = side.look(a, 0);
        check(cut != null && cut.item().equals(CLAY) && cut.find().pos().equals(bed(a)), "Missing recall bank");
        errand.recall();
        expect("recalled-pending", b, 0);
        side.left(cut, 0, a.blockPosition());
        expect("nested-recalled", b, 8);
        errand.stop(a);

        var load = new SupplyPlan.Load(SupplyPlan.Work.GATHER, CLAY, 4);
        var dedicated = new SiteErrand(tasks, A, load, List.of(), SITE, to, null);
        active(scout, dedicated);
        expect("dedicated", b, 4);
        dedicated.recall();
        expect("dedicated-recalled", b, 8);
    }

    private static Wayside quote(Skill worker, EntityPlayerMPFake p) throws ReflectiveOperationException {
        var method = worker.getClass().getDeclaredMethod("wayside", EntityPlayerMPFake.class, String.class);
        method.setAccessible(true);
        return (Wayside) method.invoke(worker, p, MAIN);
    }

    private BlockPos bed(EntityPlayerMPFake a) {
        return a.blockPosition().relative(Direction.from2DDataValue(stops % 4)).below(2);
    }

    private void stage(EntityPlayerMPFake a) {
        SiteStage.put(a, SITE.north(80 + 24 * stops));
        var clay = bed(a);
        a.level().setBlock(clay, Blocks.CLAY.defaultBlockState(), 2);
        a.level().setBlock(clay.above(), Blocks.AIR.defaultBlockState(), 2);
    }
}
