package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Three fresh blocked walks from one dry bank. Only the third side pair can see the island. */
public final class ShoreRetryProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(300, SiteStage.FLOOR, 80);
    private static final Vec3 GOAL = Vec3.atBottomCenterOf(START.east(25));
    private final Agent agent = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private Swim swim;
    private Tasks.Completion result;
    private Vec3 previous;
    private int age, attempt, next, wet;
    private boolean midChannel;

    @Override public int limit() { return 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn " + agent.alias());
            return false;
        }
        if (age == 0 && !SiteStage.here(server, List.of(agent))) return false;
        var p = SiteStage.player(server, agent);
        if (++age == 1) {
            server.tickRateManager().setTickRate(100);
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
            SiteStage.put(p, START);
            p.setYRot(-90);
            p.setYHeadRot(-90);
            p.setXRot(0);
            SiteStage.kit(p, Map.of("spruce_log", 12));
        }
        // Disposable setup only. Keep every outer bank beyond the 25-block goal plus overscan.
        if (age <= 28) {
            var level = server.overworld();
            for (int z = -27; z <= 27; z++) {
                var feet = START.offset(age - 1, 0, z);
                if (feet.equals(START) || island(feet)) continue;
                level.getChunk(feet.getX() >> 4, feet.getZ() >> 4);
                // A steep rock at the goal. For a goal in the open water the first look already takes the nearest bank behind it.
                if (rock(feet)) {
                    for (int d = 0; d < 3; d++) level.setBlock(feet.above(d), Blocks.STONE.defaultBlockState(), 2 | 16);
                    continue;
                }
                for (int d = 1; d <= 3; d++) level.setBlock(feet.below(d), Blocks.WATER.defaultBlockState(), 2 | 16);
            }
            return false;
        }
        if (age < 60) return false;
        check(p != null && Survival.allowed(agent, p) && p.isAlive() && p.getHealth() == p.getMaxHealth()
                && p.getAirSupply() > SwimPlan.SAFE_FLOOR && p.getInventory().countItem(Items.SPRUCE_LOG) == 12,
                "Lost health, air reserve or cargo at " + age);
        check(previous == null || p.position().distanceToSqr(previous) < 1, "Discontinuous movement at " + age);
        previous = p.position();
        if (swim == null) {
            search(p, server.getTickCount());
            return false;
        }
        if (p.isInWater()) {
            if (++wet == 1) Olympus.LOG.info("LAB_SHORE_WET tick={} feet={} air={}", age, p.position(), p.getAirSupply());
            if (p.getBlockX() >= START.getX() + 7 && p.getBlockX() <= START.getX() + 10 && Swim.deliberate(p))
                midChannel = true;
        }
        if (result == null) return false;
        check(result.status().equals("succeeded") && midChannel && p.onGround() && !p.isInLiquid()
                && island(p.blockPosition()) && swim.lowestAir() > SwimPlan.SAFE_FLOOR,
                "Expected a physical crossing to the island, got " + result + " at " + p.position() + " wet=" + wet);
        Olympus.LOG.info("LAB_SHORE_PASS tick={} attempts={} feet={} wet={} lowestAir={} logs={}",
                age, attempt, p.position(), wet, swim.lowestAir(), p.getInventory().countItem(Items.SPRUCE_LOG));
        return true;
    }

    private void search(EntityPlayerMPFake p, int tick) {
        check(p.onGround() && !p.isInLiquid() && p.position().equals(Vec3.atBottomCenterOf(START)),
                "Launch moved before retry to " + p.position());
        // A fixed 40-tick cadence preserves the original seed parity across all three fresh searches.
        int parity = (tick / 20 + p.getId()) & 1;
        if (attempt == 0 ? parity != 0 : tick < next) return;
        check(parity == 0 && (attempt == 0 || tick == next), "Missed the retry cadence");
        check(NavigationTerrain.loaded(p.level(), START.north(27), START.east(27).south(27)),
                "Unloaded water could hide a bank");
        var water = SkyView.clip(p, p.getEyePosition(), Vec3.atBottomCenterOf(START.east(3)).add(0, -1.6, 0));
        check(water != null && water.getType() == HitResult.Type.BLOCK
                && p.level().getBlockState(water.getBlockPos()).is(Blocks.WATER), "No visible water ahead");
        var fresh = new WaterCrossing();
        var crossing = fresh.scan(p, GOAL, true, false, null);
        int sweep = field(WaterCrossing.class, fresh, "sweep");
        attempt++;
        Olympus.LOG.info("LAB_SHORE_RETRY tick={} attempt={} sweep={} feet={} water={} exit={}",
                tick, attempt, sweep, p.position(), water.getBlockPos().toShortString(),
                crossing == null ? "none" : crossing.exit().toShortString());
        check(sweep == attempt, "Fresh scan did not advance its side pair at attempt " + attempt);
        if (attempt < 3) {
            check(crossing == null, "Unexpected early crossing " + crossing);
            next = tick + 40;
            return;
        }
        check(crossing != null && island(crossing.exit()) && WaterCrossing.advances(p.position(), GOAL, crossing.exit()),
                "Missing advancing third-pair bank, got " + crossing);
        var bearing = crossing.entry().subtract(p.position());
        double degrees = Math.toDegrees(Math.atan2(-bearing.z, bearing.x));
        check(Math.abs(degrees - 18) < .1, "Wrong entry bearing " + degrees);
        swim = Swim.cross(crossing);
        tasks.start(agent, p, UUID.randomUUID(), swim, done -> result = done);
    }

    private static boolean rock(BlockPos feet) {
        int x = feet.getX() - START.getX(), z = feet.getZ() - START.getZ();
        return x >= 24 && x <= 26 && Math.abs(z) <= 1;
    }

    private static boolean island(BlockPos feet) {
        int x = feet.getX() - START.getX(), z = feet.getZ() - START.getZ();
        return feet.getY() == START.getY() && x >= 16 && x <= 18 && z >= -6 && z <= -4;
    }
}
