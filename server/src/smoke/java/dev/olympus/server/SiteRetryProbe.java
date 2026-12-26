package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Two real failures on an artificial, open-topped brick landing. No permission to mine a way out. */
public final class SiteRetryProbe implements SiteLab {
    private static final Agent MINER = new Agent("Ares", "Ares");
    private static final BlockPos START = new BlockPos(120, 84, 90), YARD = START.offset(-31, 23, -125);
    private AgentManager manager;
    private Initiative brain;
    private Tasks tasks;
    private List<CraftPlan.Stack> pack;
    private Tasks.Completion result;
    private int ticks, staged, launched, failures, failedAt, checks;

    @Override public int limit() { return 2_400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("spawn Ares");
            return false;
        }
        var p = SiteStage.player(server, MINER);
        if (tasks == null) {
            if (p == null || !p.onGround()) return false;
            command.accept("combat Ares false");
            manager = TwinSitesProbe.field(Olympus.class, null, "manager");
            brain = TwinSitesProbe.field(AgentManager.class, manager, "initiative");
            tasks = StockProbe.tasks();
            manager.stop(MINER);
            brain.mode(MINER, "civilization", server.getTickCount());
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            stage(p);
            staged = ticks;
            return false;
        }
        check(p != null && p.isAlive() && Survival.allowed(MINER, p), "Lost miner");
        check(START.equals(p.blockPosition()) && pack.equals(MenuActions.inventory(p)),
                "Left the landing or changed cargo at " + p.position() + " " + tasks.report(MINER));
        if (ticks - staged < 20) return false;
        int now = server.getTickCount();
        if (result != null) {
            check(result.status().equals("failed") && result.detail().contains("no safe site haul landing at")
                    && tasks.report(MINER).startsWith("failed "), "Unexpected haul receipt " + result);
            Olympus.LOG.info("SITE_RETRY failure={} tick={} detail={}", ++failures, failedAt, result.detail());
            result = null;
            if (failures == 3) {
                check(checks == 3, "Missed a retry check");
                Olympus.LOG.info("LAB_RESULT site-retry failures=3 delivered=0 watchdog=Relocate retry=600 rock=283 iron=1 torches=8");
                return true;
            }
        }
        if (tasks.busy(MINER)) return false;
        if (failures == 0) {
            // The unsuccessful assigned approach precedes the voluntary rally, as on the live site.
            manager.resume(MINER);
            launch(server, p, LoadedReturn.forSite(tasks, p, YARD.above(), 4));
        } else if (failures == 1 && brain.due(MINER, now)) {
            launched = now;
            launch(server, p, choose(p));
        } else if (failures == 2) {
            int age = now - failedAt;
            if (age == 81 || age == 599) {
                check(LoadedReturn.forSite(tasks, p, YARD, 8) != null, "Assigned return was suppressed");
                var deferred = choose(p);
                check(deferred == null, "Expected optional refusal at +" + age + ", got " + deferred);
                checks++;
                manager.stop(MINER);
            } else if (age == 410) {
                // Inspect the watchdog decision without starting a separate expedition during the timer check.
                var other = choose(p);
                var goal = brain.goal(MINER, "idle");
                check(other instanceof Relocate && goal != null && goal.objective().equals("Leave the blocked route"),
                        "No change of approach at +" + age + " since rally=" + (now - launched) + " skill=" + other + " goal=" + goal);
                checks++;
                manager.stop(MINER);
            } else if (age == 600) {
                check(checks == 3, "Missing refusal or watchdog decision");
                launch(server, p, choose(p));
            }
        }
        return false;
    }

    private Skill choose(EntityPlayerMPFake p) {
        manager.resume(MINER);
        return brain.choose(MINER, p, tasks, tasks.settlement, false, false);
    }

    private void launch(MinecraftServer server, EntityPlayerMPFake p, Skill job) {
        check(job instanceof LoadedReturn && (failures == 0 || "Bring mining supplies to the crew".equals(
                brain.goal(MINER, "idle").objective())), "Expected a haul after " + failures + " failures, got " + job);
        tasks.start(MINER, p, UUID.randomUUID(), job, receipt -> {
            failedAt = server.getTickCount();
            result = receipt;
            brain.outcome(receipt, failedAt);
            // Keep unrelated idle jobs out of the interval. Never pause an active walk.
            manager.stop(MINER);
        });
    }

    private void stage(EntityPlayerMPFake p) {
        var level = p.level();
        level.getChunkAt(START);
        level.getChunkAt(YARD);
        for (var at : BlockPos.betweenClosed(START.offset(-1, -1, -1), START.offset(1, 9, 1)))
            if (at.getY() < START.getY() || at.getX() != START.getX() || at.getZ() != START.getZ())
                level.setBlock(at, Blocks.BRICKS.defaultBlockState(), 2);
        level.setBlock(YARD.below(), Blocks.BRICKS.defaultBlockState(), 2);
        tasks.claims().reserveYard(new AABB(YARD).inflate(2, 0, 2));
        check(YARD.equals(tasks.claims().meetingPoint()), "Wrong meeting point");
        SiteStage.put(p, START);
        SiteStage.kit(p, Map.of("cobblestone", 211, "cobbled_deepslate", 72, "raw_iron", 1, "torch", 8,
                "stone_pickaxe", 1, "bread", 4));
        var bag = p.getInventory();
        for (int i = 0; i < 35; i++) if (bag.getItem(i).isEmpty())
            bag.setItem(i, new ItemStack(Items.AMETHYST_SHARD, 64));
        check(bag.getFreeSlot() == 35 && Prospect.packHeavy(p) && Prospect.stone(p) == 283, "Wrong load");
        pack = MenuActions.inventory(p);
    }
}
