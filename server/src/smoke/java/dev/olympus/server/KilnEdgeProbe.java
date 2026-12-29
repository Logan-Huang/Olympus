package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * What goes wrong at a furnace that nobody watches: two workers who want the same one, a load smaller than planned, a
 * worker called away or walled off half way, a full pack, another player's hand in the slots, a restart, and a furnace
 * that was last used from the far side of a wall, three times from different places.
 * After every tick all sand and glass must be in a pack or in the furnace, and every smelted piece must have had its heat.
 */
public final class KilnEdgeProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final BlockPos SITE = new BlockPos(120, -51, 40), OVEN = new BlockPos(100, -51, 40);

    private final List<Agent> crew = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"));
    private final List<String> passed = new ArrayList<>();
    private Tasks tasks;
    private KilnLoads loads;
    private EntityPlayerMPFake a, b;
    private Skill first, second;
    private Skill.Outcome one, two;
    private int ticks, stage, since, sand, filled, round;
    /** Where somebody sets out for the furnace in the wall, seen from it, and the ticks that such a visit may take. */
    private static final List<BlockPos> STARTS = List.of(new BlockPos(13, 0, 4), new BlockPos(9, 0, -7), new BlockPos(16, 0, 0));
    private static final int FAR_SIDE = 200;
    /** What went wrong at that furnace. All three rounds are played to the end. */
    private final List<String> wrong = new ArrayList<>();

    @Override public int limit() { return 12_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        if (crew.stream().anyMatch(agent -> server.getPlayerList().getPlayer(agent.id()) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        a = (EntityPlayerMPFake) server.getPlayerList().getPlayer(crew.get(0).id());
        b = (EntityPlayerMPFake) server.getPlayerList().getPlayer(crew.get(1).id());
        if (ticks == 60) {
            loads = tasks.claims().loads;
            for (var p : List.of(a, b)) {
                p.getInventory().clearContent();
                give(p, "sand", 40);
                give(p, "coal", 12);
            }
            put(a, OVEN.offset(2, 0, 1));
            put(b, OVEN.offset(2, 0, -1));
            a.level().setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
            tasks.claims().kilns.placed(a, OVEN);
            sand = 80;
            return false;
        }
        if (ticks < 80) return false;
        a.getFoodData().setFoodLevel(20);
        b.getFoodData().setFoodLevel(20);
        if (first != null && one == Skill.Outcome.RUNNING && (one = Solo.tick(first, a)) != Skill.Outcome.RUNNING) first.stop(a);
        if (second != null && two == Skill.Outcome.RUNNING && (two = Solo.tick(second, b)) != Skill.Outcome.RUNNING) second.stop(b);
        ledger();
        since++;
        check(since < 5000, "Stage " + stage + " hangs: " + one + " " + two + " " + (first == null ? "" : first.detail()));
        if (run(server)) {
            LOG.info("LAB_RESULT case=edges passed={} ticks={}", passed, ticks);
            return true;
        }
        return false;
    }

    private boolean run(MinecraftServer server) {
        int now = server.getTickCount();
        var home = SiteKiln.cell(SITE);
        switch (stage) {
            case 0 -> {
                // Four stones make bricks and no stairs.
                give(b, "stone", 4);
                check(craft("stone_bricks") == null, "Smelts for bricks with four stones in hand");
                check(craft("stone_brick_stairs") != null, "Takes four stones for enough to make stairs");
                give(b, "stone", 2);
                check(craft("stone_brick_stairs") == null, "Smelts for stairs with six stones in hand");
                b.getInventory().removeItem(slot(b, "stone"), 6);
                pass("recipes");
                // Both want the one furnace in the same tick.
                var mine = step(a, 82, 0, 0);
                check(mine.skill() instanceof KilnVisit && mine.due() == 16, "First worker got " + mine);
                var kiln = loads.free(home, SiteKiln.cell(OVEN), now);
                check(kiln == null, "The furnace is offered twice");
                var theirs = step(b, 82, mine.due(), 0);
                check(!(theirs.skill() instanceof KilnVisit), "Second worker got " + theirs.skill());
                start(mine.skill(), null);
                next();
            }
            case 1 -> {
                if (one == Skill.Outcome.RUNNING) return false;
                check(one == Skill.Outcome.SUCCESS, "Fill failed: " + first.detail());
                check(count(a, "sand") == 24 && count(a, "coal") == 10, "Paid " + count(a, "sand") + " sand and " + count(a, "coal") + " coal");
                check(loads.smelting(home, "glass", now) == 16, "Register has " + loads.smelting(home, "glass", now));
                unclaimed();
                pass("compete");
                filled = now;
                next();
            }
            case 2 -> {
                // Eight are done and the pack of the second worker is full.
                if (loads.ripe(home, "glass", SiteKiln.cell(OVEN), now) == null) {
                    check(now - filled < 1700, "Eight pieces are not ready");
                    return false;
                }
                for (int i = 0; i < 36; i++) if (b.getInventory().getItem(i).isEmpty()) b.getInventory().setItem(i, stack("dirt", 64));
                check(step(b, 82, 0, 8) == SiteKiln.Step.LATER, "A full pack is sent to the furnace");
                var kiln = loads.ripe(home, "glass", SiteKiln.cell(OVEN), now);
                start(null, new KilnVisit(tasks, kiln, KilnMenu.empty(loads, kiln)));
                next();
            }
            case 3 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.FAILED && second.detail().contains("no room"), "Full pack: " + two + " " + second.detail());
                // The furnace is fine, so the next worker gets it at once.
                var visit = step(a, 82, 0, 8);
                check(visit.skill() instanceof KilnVisit, "Nobody comes for the glass: " + visit);
                for (int i = 0; i < 36; i++) if (b.getInventory().getItem(i).getItem() == stack("dirt", 1).getItem()) b.getInventory().setItem(i, ItemStack.EMPTY);
                start(visit.skill(), null);
                next();
            }
            case 4 -> {
                if (one == Skill.Outcome.RUNNING) return false;
                check(one == Skill.Outcome.SUCCESS && count(a, "glass") >= 8, "Collected " + count(a, "glass") + " " + first.detail());
                pass("full-pack");
                next();
            }
            case 5 -> {
                // The rest of the load, by the other worker.
                if (loads.ripe(home, "glass", SiteKiln.cell(OVEN), now) == null) return false;
                start(null, step(b, 82, 0, 0).skill());
                next();
            }
            case 6 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.SUCCESS && count(a, "glass") + count(b, "glass") == 16, "All of it: " + count(a, "glass") + "+" + count(b, "glass"));
                check(oven().isEmpty() && !loads.loaded(SiteKiln.cell(OVEN)), "Something is left");
                // Less sand than the batch: a smaller load, not none and not one by one.
                keep(b, "sand", 3);
                var partial = step(b, 82, 0, 0, 0);
                check("sand".equals(partial.gather()) && partial.count() == 64, "First a trip: " + partial);
                start(null, step(b, 82, 0, 0, 3).skill());
                next();
            }
            case 7 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.SUCCESS && oven().getItem(0).getCount() == 3 && count(b, "sand") == 0, "Partial: " + second.detail());
                pass("partial");
                // Nobody leaves for sand that teammates carry, and a trip for the rest does not stand for the glass.
                check(step(b, 40, 0, 3, 0, 37) == SiteKiln.Step.LATER, "Leaves for sand the crew has");
                var trip = step(b, 40, 0, 3, 0, 17);
                check("sand".equals(trip.gather()) && trip.count() == 20 && trip.due() == 0, "Fetches the missing sand: " + trip);
                pass("raw-share");
                next();
            }
            case 8 -> {
                if (loads.ripe(home, "glass", SiteKiln.cell(OVEN), now) == null) return false;
                start(null, step(b, 82, 0, 0, 0).skill());
                next();
            }
            case 9 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.SUCCESS && count(b, "glass") >= 3 && oven().isEmpty(), "Three pieces: " + second.detail());
                start(step(a, 82, 0, 0).skill(), null);
                next();
            }
            case 10 -> {
                // Called away with the menu open and the first eight in.
                if (!(a.containerMenu instanceof FurnaceMenu) || oven().getItem(0).isEmpty()) {
                    check(one == Skill.Outcome.RUNNING, "Fill ended early: " + first.detail());
                    return false;
                }
                int before = count(a, "sand") + oven().getItem(0).getCount();
                first.stop(a);
                one = Skill.Outcome.FAILED;
                check(a.containerMenu == a.inventoryMenu && oven().isEmpty() && count(a, "sand") == before, "Left behind " + oven().getItem(0));
                unclaimed();
                check(loads.free(home, SiteKiln.cell(OVEN), now) != null, "The furnace is still reserved");
                pass("interrupted");
                start(step(a, 82, 0, 0).skill(), null);
                next();
            }
            case 11 -> {
                // A wall between the worker and the furnace, half way through.
                if (!(a.containerMenu instanceof FurnaceMenu) || oven().getItem(0).isEmpty()) {
                    check(one == Skill.Outcome.RUNNING, "Fill ended early: " + first.detail());
                    return false;
                }
                wall(Blocks.DIRT);
                next();
            }
            case 12 -> {
                if (one == Skill.Outcome.RUNNING) return false;
                check(one == Skill.Outcome.FAILED && a.containerMenu == a.inventoryMenu, "Lost access: " + first.detail());
                int inside = oven().getItem(0).getCount();
                check(inside > 0 && loads.loaded(SiteKiln.cell(OVEN)), "The register lost " + inside);
                unclaimed();
                wall(Blocks.AIR);
                next();
            }
            case 13 -> {
                // It had no fuel, only what was left of the last fire. The next visitor takes the glass and the raw sand back, or puts coal under it.
                if (loads.ripe(home, "glass", SiteKiln.cell(OVEN), now) == null && loads.dark(home, "coal"::equals, SiteKiln.cell(OVEN), now) == null) return false;
                start(null, step(b, 82, 0, 0).skill());
                next();
            }
            case 14 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.SUCCESS, "Sand back: " + second.detail());
                if (!oven().isEmpty()) {
                    check(loads.cold(home, "glass") == 0, "Still without wood: " + loads.cold(home, "glass"));
                    if (loads.ripe(home, "glass", SiteKiln.cell(OVEN), now) != null) start(null, step(b, 82, 0, 0).skill());
                    return false;
                }
                pass("lost-access");
                start(step(a, 8, 0, 0).skill(), null);
                next();
            }
            case 15 -> {
                if (one == Skill.Outcome.RUNNING) return false;
                check(one == Skill.Outcome.SUCCESS && oven().getItem(0).getCount() >= 7, "Load before the restart: " + first.detail());
                next();
            }
            case 16 -> {
                // The crew forgets everything and the furnace goes through a save, as in a restart with three pieces done.
                if (since < 700) return false;
                var level = a.level();
                var saved = oven().saveWithFullMetadata(level.registryAccess());
                level.setBlockEntity(BlockEntity.loadStatic(OVEN, level.getBlockState(OVEN), saved, level.registryAccess()));
                loads.forget(loads.ripe(home, "glass", SiteKiln.cell(OVEN), now + 100_000));
                check(!loads.known(SiteKiln.cell(OVEN)) && FieldKilns.left(level, OVEN), "The mark did not survive");
                start(null, step(b, 82, 0, 0).skill());
                check(second instanceof KilnVisit, "Nobody looks into it");
                next();
            }
            case 17 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.SUCCESS, "After the restart: " + second.detail());
                check(loads.smelting(home, "glass", now) == oven().getItem(0).getCount(), "Counts " + loads.smelting(home, "glass", now));
                pass("restart");
                next();
            }
            case 18 -> {
                // Another player puts a piece of their own in. From then on the crew keeps its hands off.
                if (loads.ripe(home, "glass", SiteKiln.cell(OVEN), now) == null) return false;
                var kiln = loads.ripe(home, "glass", SiteKiln.cell(OVEN), now);
                check(UseBlock.open(a, OVEN, Blocks.FURNACE) && MenuActions.placeOne(a, slot(a, "coal"), a.containerMenu.getSlot(1),
                        MenuActions.inventory(a)), "The other player cannot use the furnace");
                a.closeContainer();
                start(null, new KilnVisit(tasks, kiln, KilnMenu.empty(loads, kiln)));
                next();
            }
            case 19 -> {
                if (two == Skill.Outcome.RUNNING) return false;
                check(two == Skill.Outcome.FAILED && !oven().getItem(2).isEmpty(), "Touched another player's furnace: " + second.detail());
                check(loads.free(home, SiteKiln.cell(OVEN), now) == null && loads.smelting(home, "glass", now) == 0, "Still counted");
                pass("foreign-hand");
                // A furnace in a wall sixty blocks long, and whoever used it last stood behind it. At two lodges of the 25th it was a row of
                // furnaces at the water, and people two blocks from one walked on round it until their time was up.
                // What still lies in the old one would fall out and end in a pack.
                for (int i = 0; i < 3; i++) oven().setItem(i, ItemStack.EMPTY);
                for (int z = -30; z <= 30; z++) for (int y = 0; y < 4; y++) a.level().setBlockAndUpdate(OVEN.offset(0, y, z), Blocks.STONE_BRICKS.defaultBlockState());
                put(b, OVEN.offset(20, 0, -20));
                behind(now);
                next();
            }
            case 20 -> {
                if (since < 20) return false;
                start(step(a, 8, 0, 0).skill(), null);
                check(first instanceof KilnVisit, "Nobody goes to the furnace in the wall");
                next();
            }
            case 21 -> {
                if (one == Skill.Outcome.RUNNING) return false;
                LOG.info("LAB_PROGRESS far side round={} {} after {} at {}: {}", round, one, since, a.blockPosition().toShortString(), first.detail());
                if (one != Skill.Outcome.SUCCESS || since > FAR_SIDE) wrong.add("round " + round + " " + one + " after " + since);
                if (++round < STARTS.size()) {
                    behind(now);
                    stage = 20;
                    since = 0;
                    return false;
                }
                check(wrong.isEmpty(), "A furnace within reach that was last used from behind: " + String.join(", ", wrong));
                pass("far-side");
                twoFurnaces(now);
                next();
            }
            case 22 -> {
                // One is through with its stones and one burns sand. The next sand goes into the first one and not on top of the other.
                var step = third(8);
                check(step.skill() instanceof KilnVisit, "Nobody takes the sand to a furnace: " + step);
                start(step.skill(), null);
                next();
            }
            case 23 -> {
                if (one == Skill.Outcome.RUNNING) return false;
                check(one == Skill.Outcome.SUCCESS, "The third load: " + first.detail());
                int inside = beside().getItem(0).getCount();
                check(inside <= SmeltPlan.LEAST, "Sixteen on top of each other beside a furnace that was done: " + inside);
                if (count(a, "sand") > 0) {
                    stage = 22;
                    return false;
                }
                check(is(oven().getItem(0), "sand") && count(a, "stone") == 8, "Sand " + oven().getItem(0) + " and " + count(a, "stone") + " stones");
                pass("room-first");
                return true;
            }
            default -> throw new AssertionError("No stage " + stage);
        }
        return false;
    }

    private SiteKiln.Step step(EntityPlayerMPFake p, int outstanding, int held, int smelting) { return step(p, outstanding, held, smelting, 9); }

    /** Without an agent there is no storage to ask. Nine attempts: this worker sets down no furnace of its own. */
    private SiteKiln.Step step(EntityPlayerMPFake p, int outstanding, int held, int smelting, int attempts) {
        return step(p, outstanding, held, smelting, attempts, 0);
    }

    private SiteKiln.Step step(EntityPlayerMPFake p, int outstanding, int held, int smelting, int attempts, int others) {
        return SiteKiln.step(tasks, null, p, SITE, "glass", outstanding, held, smelting, attempts,
                raw -> raw.equals("sand") ? others : 0, id -> false, new SiteKiln.Row(SmeltPlan.KILNS, SmeltPlan.KILNS));
    }

    /** For somebody at a site that has its two furnaces and waits for glass. */
    private SiteKiln.Step third(int burning) {
        return SiteKiln.step(tasks, null, a, SITE, "glass", 60, 0, burning, 9, raw -> 0, id -> false, new SiteKiln.Row(2, 2));
    }

    private FurnaceBlockEntity beside() { return (FurnaceBlockEntity) a.level().getBlockEntity(OVEN.offset(0, 0, 1)); }

    /** Eight stones are done in the furnace in the wall, and eight pieces of sand burn in one beside it. */
    private void twoFurnaces(int now) {
        round = 0;
        behind(now);
        put(a, OVEN.offset(2, 0, 0));
        a.level().setBlockAndUpdate(OVEN.offset(0, 0, 1), Blocks.FURNACE.defaultBlockState());
        tasks.claims().kilns.placed(a, OVEN.offset(0, 0, 1));
        var stand = SiteKiln.cell(OVEN.offset(1, 0, 0));
        oven().setItem(2, stack("stone", 8));
        loads.closed(loads.learn(SiteKiln.cell(OVEN), SiteKiln.cell(SITE), stand, false, now), "stone", 8, 0, stand, now);
        beside().setItem(0, stack("sand", 8));
        sand += 8;
        beside().setItem(1, stack("coal", 1));
        loads.closed(loads.learn(SiteKiln.cell(OVEN.offset(0, 0, 1)), SiteKiln.cell(SITE), stand, false, now), "glass", 0, 8, stand, now);
        // Filled by this scene and not by a menu. Without the crew's mark on it the load is somebody else's.
        for (var pos : List.of(OVEN, OVEN.offset(0, 0, 1))) FieldKilns.leave(a.level(), pos, true);
        loads.hurry(SiteKiln.cell(SITE), java.util.Map.of("glass", 8), java.util.Map.of("glass", 8), java.util.Set.of());
    }

    private SiteKiln.Step craft(String item) {
        return SiteKiln.step(tasks, null, b, SITE, item, 4, 0, 0, 9, raw -> 0, id -> false, new SiteKiln.Row(SmeltPlan.KILNS, SmeltPlan.KILNS));
    }

    private void start(Skill mine, Skill theirs) {
        first = mine;
        second = theirs;
        one = mine == null ? null : Skill.Outcome.RUNNING;
        two = theirs == null ? null : Skill.Outcome.RUNNING;
    }

    /** An empty furnace in the wall that somebody last used from behind, and one with a load for it in front. */
    private void behind(int now) {
        if (a.level().getBlockState(OVEN).is(Blocks.FURNACE)) for (int i = 0; i < 3; i++) oven().setItem(i, ItemStack.EMPTY);
        a.level().setBlockAndUpdate(OVEN, Blocks.AIR.defaultBlockState());
        a.level().setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
        tasks.claims().kilns.placed(a, OVEN);
        // Whoever found another player's hand in the old one, or missed it, leaves it alone for a while. This is a new one.
        if (loads.at(SiteKiln.cell(OVEN)) instanceof KilnLoads.Kiln old) loads.forget(old);
        loads.learn(SiteKiln.cell(OVEN), SiteKiln.cell(SITE), SiteKiln.cell(OVEN.offset(-1, 0, 0)), false, now);
        for (var p : List.of(a, b)) p.getInventory().clearContent();
        give(a, "sand", 8);
        give(a, "coal", 2);
        sand = 8;
        put(a, OVEN.offset(STARTS.get(round)));
    }

    /** The other worker can have the furnace. */
    private void unclaimed() {
        var hand = new Walk(OVEN, 1);
        check(tasks.claims().acquire(b, OVEN, hand), "The furnace is still claimed");
        tasks.claims().release(hand);
    }

    private void next() { stage++; since = 0; }
    private void pass(String name) { passed.add(name); LOG.info("LAB_PROGRESS passed {} at {}", name, ticks); }

    /** Sand and glass never appear or vanish, whoever holds them. */
    private void ledger() {
        int n = 0;
        for (var p : List.of(a, b)) n += count(p, "sand") + count(p, "glass");
        for (int i = 0; i < 3; i++) if (is(oven().getItem(i), "sand") || is(oven().getItem(i), "glass")) n += oven().getItem(i).getCount();
        if (stage > 21) for (int i = 0; i < 3; i += 2) n += beside().getItem(i).getCount();
        for (var p : List.of(a, b)) if (is(p.containerMenu.getCarried(), "sand")) n += p.containerMenu.getCarried().getCount();
        check(n == sand, "Sand and glass " + sand + " became " + n + " in stage " + stage);
    }

    private void wall(net.minecraft.world.level.block.Block block) {
        for (int z = -2; z <= 2; z++) for (int y = 0; y < 4; y++)
            a.level().setBlockAndUpdate(OVEN.offset(1, y, z), block.defaultBlockState());
        for (int x = -1; x <= 0; x++) for (int z = -2; z <= 2; z++)
            if (x != 0 || z != 0) for (int y = 0; y < 4; y++) a.level().setBlockAndUpdate(OVEN.offset(x, y, z), block.defaultBlockState());
        for (int y = 1; y < 4; y++) a.level().setBlockAndUpdate(OVEN.above(y), block.defaultBlockState());
    }

    private FurnaceBlockEntity oven() { return (FurnaceBlockEntity) a.level().getBlockEntity(OVEN); }
    private static boolean is(ItemStack stack, String id) { return !stack.isEmpty() && stack.is(stack(id, 1).getItem()); }
    private static int count(EntityPlayerMPFake p, String id) { return p.getInventory().countItem(stack(id, 1).getItem()); }

    private static int slot(EntityPlayerMPFake p, String id) {
        for (int i = 0; i < 36; i++) if (is(p.getInventory().getItem(i), id)) return i;
        throw new AssertionError("Kiln no " + id);
    }

    /** Hands the rest to the other worker, so that the ledger still holds. */
    private void keep(EntityPlayerMPFake p, String id, int wanted) {
        int extra = count(p, id) - wanted;
        check(extra >= 0, "Only " + count(p, id) + " " + id);
        for (int left = extra; left > 0; ) left -= p.getInventory().removeItem(slot(p, id), left).getCount();
        give(p == a ? b : a, id, extra);
    }

    private static ItemStack stack(String id, int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count);
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        check(count == 0 || p.getInventory().add(stack(id, count)), "Cannot carry " + id);
    }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void check(boolean valid, String message) { if (!valid) throw new AssertionError("Kiln edge: " + message); }
}
