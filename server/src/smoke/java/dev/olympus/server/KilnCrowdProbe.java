package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A finished load in a furnace where a mate or a block is in the way. On seed 1 of the ordinary order 35 visits to a furnace
 * failed while 15 loads came out, and the crew stood 2,269 ticks with the stones for the wall ready in the fire. In every
 * case here another side of the furnace is open. One worker has 400 ticks to fetch eight panes, the mate never moves.
 */
public final class KilnCrowdProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final BlockPos SITE = new BlockPos(120, -51, 40);
    private static final int TIME = 400, LOAD = 8;

    /** @param mate where the mate stands, seen from the furnace, or null @param from where the worker sets out
     * @param also furnaces of the crew beside this one @param built the place in front is built over by now */
    private record Case(String name, BlockPos mate, BlockPos from, List<BlockPos> also, boolean built) {}

    private static final List<Case> CASES = List.of(
            new Case("mate on the spot", new BlockPos(1, 0, 0), new BlockPos(10, 0, 0), List.of(), false),
            new Case("spot built over", null, new BlockPos(10, 0, 1), List.of(), true),
            new Case("mate in the line of sight", new BlockPos(1, 0, 0), new BlockPos(3, 0, 0), List.of(), false),
            new Case("row of furnaces", new BlockPos(1, 0, 0), new BlockPos(9, 0, 0),
                    List.of(new BlockPos(0, 0, -1), new BlockPos(0, 0, 1)), false),
            new Case("furnace under a furnace", new BlockPos(1, 0, 0), new BlockPos(3, 0, 0), List.of(new BlockPos(0, 1, 0)), false));

    private final List<Agent> crew = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"));
    private final List<String> results = new ArrayList<>();
    private Tasks tasks;
    private KilnLoads loads;
    private Skill work;
    private int ticks, index, since, filled = -1, failed;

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
        var a = (EntityPlayerMPFake) server.getPlayerList().getPlayer(crew.get(0).id());
        var b = (EntityPlayerMPFake) server.getPlayerList().getPlayer(crew.get(1).id());
        int now = server.getTickCount();
        if (ticks == 60) {
            loads = tasks.claims().loads;
            for (var p : List.of(a, b)) p.getInventory().clearContent();
            give(a, "sand", LOAD * CASES.size());
            give(a, "coal", CASES.size());
            put(b, oven(0).offset(20, 0, 20));
            for (int i = 0; i < CASES.size(); i++) {
                block(a, oven(i), Blocks.FURNACE);
                tasks.claims().kilns.placed(a, oven(i));
                loads.learn(SiteKiln.cell(oven(i)), SiteKiln.cell(SITE), SiteKiln.cell(oven(i).east()), false, now);
            }
            put(a, oven(0).east());
            return false;
        }
        if (ticks < 80) return false;
        for (var p : List.of(a, b)) p.getFoodData().setFoodLevel(20);
        since++;
        if (filled < 0) return fill(a, now);
        // The last fire needs its 1,600 ticks.
        if (now - filled < LOAD * SmeltPlan.COOK_TICKS + 100) return false;
        return fetch(a, b);
    }

    /** The worker lights them one after the other, each from the place in front. */
    private boolean fill(EntityPlayerMPFake a, int now) {
        var kiln = loads.at(SiteKiln.cell(oven(index)));
        if (work == null) work = new KilnVisit(tasks, kiln, KilnMenu.fill(loads, kiln, "glass", "sand", LOAD, new SmeltPlan.Fuel("coal", 1)));
        var outcome = Solo.tick(work, a);
        check(since < TIME && outcome != Skill.Outcome.FAILED, "Cannot light furnace " + index + ": " + work.detail());
        if (outcome == Skill.Outcome.RUNNING) return false;
        work.stop(a);
        work = null;
        since = 0;
        if (++index < CASES.size()) {
            put(a, oven(index).east());
            return false;
        }
        index = 0;
        filled = now;
        return false;
    }

    private boolean fetch(EntityPlayerMPFake a, EntityPlayerMPFake b) {
        var scene = CASES.get(index);
        var at = oven(index);
        if (work == null) {
            put(a, at.offset(scene.from));
            put(b, scene.mate == null ? at.offset(20, 0, 8) : at.offset(scene.mate));
            if (scene.built) for (int y = 0; y < 2; y++) block(a, at.east().above(y), Blocks.DIRT);
            // They came after the fire was lit. From right in front a click at one below another furnace hits the upper one.
            for (var other : scene.also) {
                block(a, at.offset(other), Blocks.FURNACE);
                tasks.claims().kilns.placed(a, at.offset(other));
            }
            var kiln = loads.at(SiteKiln.cell(at));
            work = new KilnVisit(tasks, kiln, KilnMenu.empty(loads, kiln));
            since = 0;
            return false;
        }
        // Everybody finds their feet first.
        if (since < 10) return false;
        var outcome = Solo.tick(work, a);
        if (outcome == Skill.Outcome.RUNNING && since < TIME) return false;
        work.stop(a);
        boolean out = outcome == Skill.Outcome.SUCCESS && a.getInventory().countItem(stack("glass", 1).getItem()) == LOAD;
        int inside = 0;
        for (int i = 0; i < 3; i++) inside += ((FurnaceBlockEntity) a.level().getBlockEntity(at)).getItem(i).getCount();
        check(out == (inside == 0), scene.name + ": " + outcome + " with " + inside + " pieces left inside");
        if (!out) failed++;
        results.add(scene.name + "=" + (out ? "fetched" : "failed") + " ticks=" + since + (out ? "" : " \"" + work.detail() + "\""));
        LOG.info("LAB_PROGRESS {}", results.getLast());
        a.getInventory().clearContent();
        work = null;
        if (++index < CASES.size()) return false;
        LOG.info("LAB_RESULT case=crowd fetched={}/{} {}", CASES.size() - failed, CASES.size(), results);
        check(failed == 0, failed + " of " + CASES.size() + " loads stayed in the fire: " + results);
        return true;
    }

    private static BlockPos oven(int i) { return new BlockPos(100, -51, 40 + 24 * i); }

    private static void block(EntityPlayerMPFake p, BlockPos at, Block block) { p.level().setBlockAndUpdate(at, block.defaultBlockState()); }

    private static ItemStack stack(String id, int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count);
    }

    private static void give(EntityPlayerMPFake p, String id, int count) { check(p.getInventory().add(stack(id, count)), "Cannot carry " + id); }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void check(boolean valid, String message) { if (!valid) throw new AssertionError("Kiln crowd: " + message); }
}
