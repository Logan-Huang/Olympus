package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab only. Delay the sapling's vanilla random ticks through one young-tree visit. */
public final class SpruceNurseryProbe implements SiteLab {
    private enum Phase { FIND, PLANT, WAIT_YOUNG, INSPECT, GROW, WAIT_GROWN, HARVEST }
    private static final BlockPos START = new BlockPos(120, SiteStage.FLOOR, 40);
    private final Agent worker = new Agent("Atlas", "Atlas");
    private final SpruceNursery nursery = new SpruceNursery();
    private final RandomSource growth = RandomSource.create(1);
    private Phase phase = Phase.FIND;
    private Tasks tasks;
    private Tasks.Completion end;
    private BlockPos root;
    private int age, finished, due, normalSpeed, growthTicks;

    @Override public int limit() { return 12_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
        }
        var p = SiteStage.player(server, worker);
        if (p == null && age == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(worker, p), "Lost the survival worker");
        if (++age == 40) command.accept("mode Atlas manual");
        if (age == 60) {
            // Test-only starting kit and stance. No timber, fertilizer or prepared tree.
            server.tickRateManager().setTickRate(180);
            SiteStage.put(p, START);
            SiteStage.kit(p, Map.of("stone_axe", 1, "spruce_sapling", 1));
        }
        if (age < 90) return false;
        var level = server.overworld();
        var inv = p.getInventory();
        var stats = p.getStats();
        int now = server.getTickCount();
        check(inv.countItem(Items.BONE_MEAL) == 0 && inv.countItem(Items.BONE) == 0
                && stats.getValue(Stats.ITEM_USED, Items.BONE_MEAL) == 0, "Fertilizer in " + phase);
        if (phase != Phase.HARVEST) check(inv.countItem(Items.SPRUCE_LOG) == 0
                && stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG) == 0
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG) == 0, "Premature logs in " + phase);
        if (phase != Phase.FIND) {
            if (end == null) return false;
            check(end.status().equals("succeeded"), phase + " at " + p.blockPosition() + " " + end);
        }
        switch (phase) {
            case FIND -> {
                // Wait for a nearby patch from the worker's real map. Do not inject a sighting.
                check(age < 1500, "No remembered planting ground by " + p.blockPosition());
                if (!p.onGround()) return false;
                var patch = SiteTimber.patch(p.blockPosition(), now + 137 * p.getId(),
                        tasks.claims()::sighted, pos -> true);
                if (patch == null || patch.distSqr(START) != 4) return false;
                root = patch;
                check(inv.countItem(Items.SPRUCE_SAPLING) == 1 && level.getBlockState(root).isAir(),
                        "Expected one spare seed and an empty patch");
                normalSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
                level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
                start(p, Phase.PLANT, SiteTimber.find(tasks.claims(), p, "spruce", now, nursery));
            }
            case PLANT, INSPECT -> {
                check(level.getBlockState(root).is(Blocks.SPRUCE_SAPLING) && Sight.spots(p, root)
                        && inv.countItem(Items.SPRUCE_SAPLING) == 0
                        && stats.getValue(Stats.ITEM_USED, Items.SPRUCE_SAPLING) == 1,
                        "Expected one paid, still-visible sapling at " + root + " after " + phase);
                due = finished + SpruceNursery.PAUSE;
                Olympus.LOG.info("LAB_NURSERY step={} root={} finished={} due={} seeds=0", phase, root, finished, due);
                // Walk away twice so each revisit has to approach the original receipt without another seed.
                var away = START.offset(START.subtract(root).multiply(3));
                start(p, phase == Phase.PLANT ? Phase.WAIT_YOUNG : Phase.GROW,
                        new Walk(away, 1).surfaceTrip(p.blockPosition()));
            }
            case GROW -> {
                // TEST ONLY. Simulate delayed growth with one seeded vanilla random tick per
                // server tick on the paid sapling. No block edits, bone meal or log drops here.
                var state = level.getBlockState(root);
                check(state.is(Blocks.SPRUCE_SAPLING) && ++growthTicks <= 128, "Sapling failed to grow at " + root);
                state.randomTick(level, root, growth);
                if (level.getBlockState(root).is(Blocks.SPRUCE_LOG)) {
                    level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, normalSpeed, server);
                    Olympus.LOG.info("LAB_NURSERY testOnlyGrowth=accelerated_random_ticks count={} root={}", growthTicks, root);
                    phase = Phase.WAIT_GROWN;
                }
            }
            case WAIT_YOUNG, WAIT_GROWN -> {
                if (now < due - 1) return false;
                check(now <= due && !p.isWithinBlockInteractionRange(root, 0), "Missed walk or deadline in " + phase);
                var visit = SiteTimber.revisit(tasks.claims(), p, nursery, now);
                if (now < due) check(visit == null, "Early visit in " + phase);
                else start(p, phase == Phase.WAIT_YOUNG ? Phase.INSPECT : Phase.HARVEST, visit);
            }
            case HARVEST -> {
                int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
                int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
                int logs = inv.countItem(Items.SPRUCE_LOG);
                check(!level.getBlockState(root).is(Blocks.SPRUCE_LOG) && logs > 0 && cut >= logs && picked >= logs,
                        "Missing harvest at " + root + " cut=" + cut + " picked=" + picked + " held=" + logs);
                Olympus.LOG.info("LAB_RESULT spruce-nursery ticks={} root={} testOnlyGrowth=accelerated_random_ticks"
                        + " growthTicks={} cut={} picked={} held={}", age, root, growthTicks, cut, picked, logs);
                return true;
            }
        }
        return false;
    }

    private void start(EntityPlayerMPFake p, Phase next, Skill skill) {
        check(skill != null, "No " + next + " at " + root);
        phase = next;
        end = null;
        tasks.start(worker, p, UUID.randomUUID(), skill, result -> {
            end = result;
            finished = p.level().getServer().getTickCount();
        });
    }
}
