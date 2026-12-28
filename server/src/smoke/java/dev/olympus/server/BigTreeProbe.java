package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A house takes six logs, and the only tree near it is an oak with branches, grown by the generator, with {@link #LARGE} logs or more. How long
 * until the six are laid? At the cottage r2-fin1 Apollo had twelve logs in the pack and cut on for 2,900 ticks, up to twenty-six, while
 * the wall waited for one. Afterwards the builder is free, and what it left has to come down as well: nothing may hang in the air for good.
 * {@code -PlabCase} takes a list, one turn each: {@code only} is that tree alone, {@code near} has an ordinary oak with exactly six logs seven
 * blocks farther away, and {@code far} has it 22 blocks farther. The lines say which was cut, and what lies in the pack for nothing. Without it there are three turns of {@code only}.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class BigTreeProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int NEED = 6, LARGE = 18, AWAY = 34, BESIDE = 16, BUDGET = 5000, REST = 6000, SOON = 2000, REACH = 9, TALL = 24;

    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "").isBlank() ? new String[]{"only", "only", "only"}
            : System.getProperty("olympus.test.labCase").split(","));

    private final Agent agent = new Agent("Atlas", "Atlas");
    private final List<String> faults = new ArrayList<>();
    private SchematicBuild build;
    private Gather rest;
    private Tasks tasks;
    private int ticks, turn, age, settle, laid, left, grown, idle, unused;
    private boolean clearing;

    @Override public int limit() { return CASES.size() * (BUDGET + REST + 100) + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks == 0 && tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
        }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
        if (p == null) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) command.accept("mode Atlas manual");
        if (ticks < 60) return false;
        p.getFoodData().setFoodLevel(20);
        var level = server.overworld();
        if (clearing) return clear(level, p);
        if (build == null) {
            if (settle++ == 0) stage(level, p);
            if (settle < 20) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(row(recipes), origin(), List.of(agent), tasks, new SchematicArchive(Path.of("big-tree-" + turn + ".json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            tasks.start(agent, p, UUID.randomUUID(), build.member(agent), build::finished);
            age = 0;
            return false;
        }
        age++;
        if (age % 400 == 0) LOG.info("LAB_PROGRESS turn={} age={} done={}/{} standing={} {}", turn, age, build.verified(), build.total(), standing(level), tasks.state(agent));
        if (build.verified() < NEED && age < BUDGET) return false;
        laid = build.verified() < NEED ? -1 : age;
        left = standing(level) == grown ? 0 : standing(level);
        unused = p.getInventory().countItem(net.minecraft.world.item.Items.OAK_LOG);
        tasks.cancel(agent, p);
        tasks.claims().releaseYard(build);
        clearing = true;
        age = idle = 0;
        return false;
    }

    /** The builder goes back to what it left, as it does with nothing else to do. */
    private boolean clear(ServerLevel level, EntityPlayerMPFake p) {
        age++;
        if (rest == null && p.onGround()) {
            rest = tasks.claims().treetops.resume(p, tasks.claims());
            if (rest == null) idle++;
        } else if (rest != null && rest.tick(p) != Skill.Outcome.RUNNING) {
            rest.stop(p);
            rest = null;
        }
        int now = left == 0 ? 0 : age % 20 == 0 ? standing(level) : left;
        if (now > 0 && age < REST) return false;
        if (rest != null) rest.stop(p);
        rest = null;
        int hanging = left == 0 ? 0 : standing(level);
        LOG.info("LAB_RESULT big-tree turn={} case={} logs={} laid={} touched={} left={} small={} unused={} hanging={} after={}", turn, CASES.get(turn), grown, laid,
                standing(level) != grown, left, trunk(level), unused, hanging, age);
        if (laid < 0 || laid > SOON) faults.add(turn + " laid at " + laid);
        if (hanging > 0) faults.add(turn + " left " + hanging + " logs hanging");
        build = null;
        clearing = false;
        settle = 0;
        if (++turn < CASES.size()) return false;
        if (!REPORT && !faults.isEmpty()) throw new AssertionError("Big tree: " + faults);
        return true;
    }

    private BlockPos origin() { return new BlockPos(40 + 90 * turn, -51, 40); }
    private boolean small() { return !CASES.get(turn).equals("only"); }
    /** The ordinary oak, seven or 22 blocks farther from the house than the large one, and clear of its branches. */
    private BlockPos little() { return origin().offset(2 + BESIDE, 0, CASES.get(turn).equals("far") ? -AWAY - 20 : -AWAY - 4); }
    private BlockPos foot() { return origin().offset(2, 0, -AWAY); }

    private void stage(ServerLevel level, EntityPlayerMPFake p) {
        p.getInventory().clearContent();
        var feet = origin().offset(-3, 0, 2);
        level.getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
        level.getChunk(foot().getX() >> 4, foot().getZ() >> 4);
        level.setBlockAndUpdate(foot().below(), Blocks.DIRT.defaultBlockState());
        var oak = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(TreeFeatures.FANCY_OAK).value();
        // The first of each hundred seeds that grows a large one.
        for (int seed = 100 * turn; seed < 100 * turn + 100; seed++) {
            oak.place(level, level.getChunkSource().getGenerator(), RandomSource.create(seed), foot());
            grown = standing(level);
            if (grown >= LARGE) {
                if (small()) plant(level);
                return;
            }
            for (var cell : box()) level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(foot().below(), Blocks.DIRT.defaultBlockState());
        }
        throw new AssertionError("Big tree: no large oak grew");
    }

    /** An ordinary oak has four to six logs. The first that has six. */
    private void plant(ServerLevel level) {
        level.getChunk(little().getX() >> 4, little().getZ() >> 4);
        var oak = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(TreeFeatures.OAK).value();
        for (int seed = 0; seed < 100; seed++) {
            level.setBlockAndUpdate(little().below(), Blocks.DIRT.defaultBlockState());
            oak.place(level, level.getChunkSource().getGenerator(), RandomSource.create(seed), little());
            if (trunk(level) == NEED) return;
            for (var cell : BlockPos.betweenClosed(little().offset(-3, 0, -3), little().offset(3, 9, 3))) level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
        }
        throw new AssertionError("Big tree: no small oak grew");
    }

    /** Logs of the ordinary oak that stand, or -1 when there is none. */
    private int trunk(ServerLevel level) {
        if (!small()) return -1;
        int logs = 0;
        for (int y = 0; y < 9; y++) if (level.getBlockState(little().above(y)).is(Blocks.OAK_LOG)) logs++;
        return logs;
    }

    private Iterable<BlockPos> box() { return BlockPos.betweenClosed(foot().offset(-REACH, 0, -REACH), foot().offset(REACH, TALL, REACH)); }

    private int standing(ServerLevel level) {
        int logs = 0;
        for (var cell : box()) if (level.getBlockState(cell).is(Blocks.OAK_LOG)) logs++;
        return logs;
    }

    private static SchematicPlan row(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[NEED];
        java.util.Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", NEED, 1, 1, List.of("minecraft:air", "minecraft:oak_log"), cells, NEED, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("big-tree", model, recipes, Map.of());
    }
}
