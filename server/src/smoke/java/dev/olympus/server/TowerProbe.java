package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Up on something in the open air with a deep fall on every side, and the errands of the production job table. {@code post}: on four blocks of earth with a
 * full pack, where one was once lifted 27 blocks. {@code tower}, {@code idle}, {@code swapped}: on twelve blocks that this body has laid itself, with an empty
 * pack, on an errand, without one, and with one block changed for somebody else's, where the way down ends. {@code called}: the same without an errand in the yard of a crew
 * that this body no longer belongs to. {@code shaft}: eight blocks down between walls that nobody can cut, where
 * the floor has to be raised as before.
 * {@code :server:smokeSiteLab -PsiteLab=TowerProbe}
 */
public final class TowerProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "post,tower,idle,swapped,called,shaft").split(","));
    private static final List<String> NAMES = List.of("Atlas", "Hermes", "Apollo", "Athena", "Hades", "Iris");
    private static final int F = SiteStage.FLOOR, HIGH = 12, LIMIT = 4000;
    /** From here anybody can step off unhurt. */
    private static final int STEP = 3;

    private static final class Run {
        final String name;
        final Agent agent;
        final BlockPos origin;
        final ArrayDeque<Supplier<Skill>> before = new ArrayDeque<>();
        final Map<Integer, Integer> heights = new TreeMap<>();
        Vec3 goal;
        boolean busy, set;
        int age = -1, top = Integer.MIN_VALUE, orders, down = -1, done = -1;
        float health = 20;
        String detail = "";

        Run(String name, Agent agent, BlockPos origin) {
            this.name = name;
            this.agent = agent;
            this.origin = origin;
        }
    }

    private final List<Run> runs = new ArrayList<>();
    private final Set<BlockPos> listed = new HashSet<>();
    private Tasks tasks;
    private int ticks;

    @Override public int limit() { return LIMIT + 6000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            for (int i = 0; i < CASES.size(); i++) {
                command.accept("spawn " + NAMES.get(i));
                runs.add(new Run(CASES.get(i), new Agent(NAMES.get(i), NAMES.get(i)), new BlockPos(i * 120 - 300, F, 0)));
            }
        }
        if (!SiteStage.here(server, runs.stream().map(run -> run.agent).toList()) && ticks == 0) return false;
        var level = server.overworld();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME, false, server);
            for (var run : runs) {
                command.accept("mode " + run.agent.alias() + " manual");
                command.accept("combat " + run.agent.alias() + " false");
                stage(level, run, SiteStage.player(server, run.agent));
            }
            return false;
        }
        if (ticks < 40) return false;
        boolean over = true;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
            if (run.done < 0) step(level, run, p);
            over &= run.done >= 0;
        }
        if (!over) return false;
        var wrong = new ArrayList<String>();
        for (var run : runs) judge(level, run, SiteStage.player(server, run.agent), wrong);
        LOG.info("LAB_RESULT done wrong={}", wrong);
        SiteStage.check(wrong.isEmpty() || Boolean.getBoolean("olympus.test.labReport"), wrong.toString());
        return true;
    }

    private static void set(ServerLevel level, BlockPos pos, Block block) { level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_ALL); }

    private void stage(ServerLevel level, Run run, EntityPlayerMPFake p) {
        var at = run.origin;
        for (int x = -48; x <= 48; x += 16) for (int z = -16; z <= 32; z += 16) level.getChunk(at.offset(x, 0, z));
        run.goal = Vec3.atBottomCenterOf(at.offset(20, 0, 4));
        switch (run.name) {
            case "post" -> {
                for (int y = 0; y < 4; y++) set(level, at.above(y), Blocks.DIRT);
                SiteStage.kit(p, Map.of("dirt", 64));
                SiteStage.put(p, at.above(4));
            }
            case "tower", "idle", "swapped", "called" -> {
                SiteStage.kit(p, Map.of("dirt", 4, "cobblestone", 4, "oak_planks", 4));
                SiteStage.put(p, at);
                for (int i = 0; i < HIGH; i += 4) {
                    int up = i;
                    run.before.add(() -> Pillar.plain(at.above(up), 4, stack -> true));
                }
            }
            case "shaft" -> {
                for (int y = 1; y <= 8; y++) {
                    set(level, at.below(y), Blocks.AIR);
                    for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) set(level, at.below(y).relative(side), Blocks.OBSIDIAN);
                }
                SiteStage.kit(p, Map.of("cobblestone", 12));
                SiteStage.put(p, at.below(8));
            }
            default -> throw new AssertionError(run.name);
        }
    }

    /** A crew at work that has the pillar on its list. */
    private void site(Run run) {
        for (int y = 0; y < HIGH; y++) listed.add(run.origin.above(y));
        var job = new YardHole(null, run.origin.offset(-3, 0, -3)) {
            @Override boolean laid(BlockPos pos) { return listed.contains(pos); }
            @Override void takenOut(BlockPos pos) { listed.remove(pos); }
        };
        tasks.claims().reserveYard(job, job.area().expandTowards(0, HIGH, 0));
    }

    private void step(ServerLevel level, Run run, EntityPlayerMPFake p) {
        if (run.busy && run.age < 0) return;
        if (run.age < 0) {
            if (!run.before.isEmpty()) {
                give(run, p, run.before.remove().get());
                return;
            }
            if (!p.onGround()) return;
            if (!run.set) {
                run.set = true;
                if (HIGH == p.getBlockY() - F) p.getInventory().clearContent();
                if (run.name.equals("swapped")) set(level, run.origin.above(HIGH - 4), Blocks.STONE_BRICKS);
                if (run.name.equals("called")) site(run);
                LOG.info("LAB_STAGE {} {} at={} pack={}", run.name, run.agent.alias(), p.blockPosition().toShortString(), p.getInventory().getNonEquipmentItems().stream().filter(s -> !s.isEmpty()).toList());
                HoleWatch.clear();
                return;
            }
            run.age = 0;
        }
        run.age++;
        run.top = Math.max(run.top, p.getBlockY());
        run.health = Math.min(run.health, p.getHealth());
        int high = p.getBlockY() - F;
        if (run.age % 20 == 0) run.heights.put(run.age, high);
        if (run.down < 0 && p.onGround() && high <= 0 && (!run.name.equals("shaft") || high == 0)) run.down = run.age;
        boolean errand = !run.name.matches("idle|called");
        boolean there = errand ? p.position().distanceTo(run.goal) <= 2 : p.onGround() && high <= STEP;
        if (there || run.age >= LIMIT) {
            run.done = run.age;
            return;
        }
        // As the crew's planner does: an errand that failed is given again two seconds later.
        if (errand && !run.busy && run.age % 40 == 1) {
            run.orders++;
            give(run, p, new Walk(BlockPos.containing(run.goal), 1));
        }
    }

    private void give(Run run, EntityPlayerMPFake p, Skill skill) {
        run.busy = true;
        try {
            tasks.start(run.agent, p, UUID.randomUUID(), skill, result -> {
                run.busy = false;
                run.detail = result.status() + " " + result.detail();
                if (run.age < 0) SiteStage.check(result.status().equals("succeeded"), run.name + " could not be set up: " + run.detail);
            });
        } catch (IllegalStateException refused) {
            run.busy = false;
            run.detail = refused.getMessage();
        }
    }

    private void judge(ServerLevel level, Run run, EntityPlayerMPFake p, List<String> wrong) {
        int left = 0;
        for (int y = 0; y < 60; y++) if (!level.getBlockState(run.origin.above(y)).isAir()) left++;
        int held = p.getInventory().getNonEquipmentItems().stream().filter(s -> s.getItem() instanceof net.minecraft.world.item.BlockItem).mapToInt(net.minecraft.world.item.ItemStack::getCount).sum();
        boolean there = run.age < LIMIT;
        LOG.info("LAB_RESULT {} {} there={} ticks={} ground={} orders={} top={} health={} column={} blocks_held={} at={} last=\"{}\" heights={}", run.name, run.agent.alias(), there, run.age,
                run.down, run.orders, run.top - F, run.health, left, held, p.blockPosition().toShortString(), run.detail, run.heights.entrySet().stream().limit(80).map(e -> e.getKey() + ":" + e.getValue()).toList());
        // One block over somebody else's it ends: that one is not theirs to take, and what stands on it has lost the floor that was known. Without an errand
        // it ends where anybody can step off.
        int high = p.getBlockY() - F;
        boolean right = switch (run.name) {
            case "swapped" -> !there && high == HIGH - 2;
            case "idle", "called" -> high <= STEP;
            default -> there;
        };
        if (!right) wrong.add(run.name + " ended at " + high);
        int most = switch (run.name) {
            case "post" -> 4;
            case "tower", "idle", "swapped", "called" -> HIGH;
            default -> 1;
        };
        if (run.top - F > most) wrong.add(run.name + " went up to " + (run.top - F));
        if (run.name.matches("tower|idle|called") && run.health < 20) wrong.add(run.name + " was hurt");
        if (run.name.equals("swapped") && !state(level, run).is(Blocks.STONE_BRICKS)) wrong.add("somebody else's block is gone");
        if (run.name.equals("called") && listed.size() != left) wrong.add("the crew still looks for " + listed.size() + " blocks and " + left + " stand");
    }

    private static BlockState state(ServerLevel level, Run run) { return level.getBlockState(run.origin.above(HIGH - 4)); }
}
