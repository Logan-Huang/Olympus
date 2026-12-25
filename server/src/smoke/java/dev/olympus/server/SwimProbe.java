package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Disposable flat world only. Swimming trials: a forty-block lake on a {@code travel} order, a pool whose only exits
 * are one-block ledges, a breath-limited dive to a block on a tank floor, and a crossing of a flowing channel to a
 * one-wide gap. The fixture builds the water and places the swimmer; the swimming is the agent's own inputs.
 */
public final class SwimProbe {
    private static final int FEET = -60;
    private static final int GROUND = FEET - 1;
    private static final String WHO = "Atlas";

    private enum Kind { LAKE, LEDGE, DIVE, CURRENT, TIMBER, GROVE }

    private record Trial(Kind kind, Vec3 start, BlockPos goal, Consumer<ServerLevel> build) {}

    private static final List<String> ONLY = java.util.Arrays.stream(System.getProperty("olympus.test.swimTrials", "")
            .split(",")).filter(n -> !n.isBlank()).toList();
    private final List<Trial> trials = java.util.stream.Stream.of(
            new Trial(Kind.LAKE, at(200, FEET, 4), new BlockPos(200, FEET, 56), level -> {
                // Forty blocks across, eighty wide, three deep. The banks are flush with the water. Both ends run into a wall,
                // since a resident who runs would rather go round, and this case is about the crossing.
                fill(level, 160, GROUND - 2, 10, 240, GROUND, 49, Blocks.WATER.defaultBlockState());
                for (int x : new int[]{159, 241}) fill(level, x, GROUND - 2, -8, x, FEET + 3, 64, Blocks.STONE.defaultBlockState());
                fill(level, 160, FEET, -8, 240, FEET + 3, -8, Blocks.STONE.defaultBlockState());
            }),
            new Trial(Kind.LEDGE, at(300, FEET, -10), null, level -> {
                fill(level, 295, GROUND - 2, -5, 305, GROUND, 5, Blocks.WATER.defaultBlockState());
                // A lip one layer above the water all round, too high to climb from the water, with one flush notch.
                for (int x = 294; x <= 306; x++) for (int z = -6; z <= 6; z++)
                    if (x <= 294 || x >= 306 || z <= -6 || z >= 6) {
                        fill(level, x, GROUND - 2, z, x, FEET, z, Blocks.STONE.defaultBlockState());
                    }
                level.setBlock(new BlockPos(300, FEET, 6), Blocks.AIR.defaultBlockState(), 3);
            }),
            new Trial(Kind.DIVE, at(400, FEET + 8, -8), new BlockPos(402, FEET, 2), level -> {
                // An eight-deep tank on the plain, with a deck on its south side.
                fill(level, 393, FEET, -10, 407, FEET + 7, 7, Blocks.STONE.defaultBlockState());
                fill(level, 396, FEET, -4, 404, FEET + 7, 4, Blocks.WATER.defaultBlockState());
                level.setBlock(new BlockPos(402, FEET, 2), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            }),
            new Trial(Kind.CURRENT, at(503, FEET, -4), new BlockPos(503, FEET, 9), level -> {
                // A stream fed from its west end, running east across the line to the gap. Java keeps running water
                // one layer deep: a flowing layer over still water would pour down instead of spreading.
                fill(level, 499, GROUND, 0, 506, GROUND, 5, Blocks.AIR.defaultBlockState());
                fill(level, 498, GROUND - 1, -7, 498, FEET + 2, 6, Blocks.STONE.defaultBlockState());
                fill(level, 507, GROUND - 1, -7, 507, FEET + 2, 6, Blocks.STONE.defaultBlockState());
                // A walled pen on the near side: the only way on is across the water.
                fill(level, 498, FEET, -7, 507, FEET + 2, -7, Blocks.STONE.defaultBlockState());
                fill(level, 499, GROUND, 0, 499, GROUND, 5, Blocks.WATER.defaultBlockState());
                // The far bank is a wall with a single gap opposite the start.
                fill(level, 498, FEET, 6, 507, FEET + 1, 6, Blocks.STONE.defaultBlockState());
                fill(level, 503, FEET, 6, 503, FEET + 1, 6, Blocks.AIR.defaultBlockState());
            }),
            timberTrial(Kind.TIMBER, 600, 8),
            timberTrial(Kind.GROVE, 720, 24)).filter(t -> ONLY.isEmpty() || ONLY.contains(t.kind.name())).toList();

    /** A nearby claimed trunk or a distant sighting beyond the local cutting radius. */
    private static Trial timberTrial(Kind kind, int x, int width) {
        int z = width + 3;
        return new Trial(kind, at(x, FEET, kind == Kind.TIMBER ? -4 : -2), new BlockPos(x, FEET, z), level -> {
            fill(level, x - 32, GROUND - 2, 0, x + 32, GROUND, width - 1, Blocks.WATER.defaultBlockState());
            if (kind == Kind.GROVE)
                fill(level, x - 5, GROUND, width, x + 5, GROUND, width + 1, Blocks.PACKED_ICE.defaultBlockState());
            fill(level, x - 2, FEET + 3, z - 2, x + 2, FEET + 4, z + 2, Blocks.SPRUCE_LEAVES.defaultBlockState());
            fill(level, x, FEET, z, x, FEET + 4, z, Blocks.SPRUCE_LOG.defaultBlockState());
        });
    }

    private final List<String> lines = new ArrayList<>();
    private int index = -1, wait, ticks, inWater, lowestAir, hurts, peakDrift;
    private Trial trial;
    private Swim dive;
    private Gather timber;
    private float lowest;
    private double peakY, lipPeak = Double.NEGATIVE_INFINITY, westmost, eastmost;
    private boolean wasHurt, swam;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var player = server.getPlayerList().getPlayerByName("AI." + WHO);
        if (!(player instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        if (trial == null) {
            if (++index >= trials.size()) {
                LoggerFactory.getLogger("olympus-test").info("SWIM_SUMMARY trials={}", lines.size());
                return true;
            }
            trial = trials.get(index);
            trial.build.accept(level);
            var facing = trial.goal == null ? Vec3.ZERO : Vec3.atBottomCenterOf(trial.goal).subtract(trial.start);
            p.snapTo(trial.start, facing.lengthSqr() < 1e-6 ? 0 : (float) Math.toDegrees(Math.atan2(-facing.x, facing.z)), 0);
            p.connection.resetPosition();
            p.setDeltaMovement(Vec3.ZERO);
            ticks = inWater = hurts = peakDrift = 0;
            lowestAir = p.getMaxAirSupply();
            peakY = Double.NEGATIVE_INFINITY;
            lipPeak = Double.NEGATIVE_INFINITY;
            westmost = Double.POSITIVE_INFINITY;
            eastmost = Double.NEGATIVE_INFINITY;
            wasHurt = swam = false;
            dive = null;
            wait = 60;
            return false;
        }
        if (wait > 0) {
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            p.getFoodData().setSaturation(5);
            p.setAirSupply(p.getMaxAirSupply());
            if (--wait > 0) return false;
            if (!p.onGround()) {
                wait = 1;
                if (++ticks > 400) throw new AssertionError(trial.kind + " start never settled");
                return false;
            }
            ticks = 0;
            lowest = p.getHealth();
            switch (trial.kind) {
                case LAKE, CURRENT -> command.accept("travel " + WHO + " " + trial.goal.getX() + " " + trial.goal.getY() + " " + trial.goal.getZ());
                // A swimmer dropped in the pool is the reflexes' job, exactly as after a fall.
                case LEDGE -> {
                    p.snapTo(at(300, GROUND - 1, 0), 0, 0);
                    p.connection.resetPosition();
                    p.setDeltaMovement(Vec3.ZERO);
                }
                case DIVE -> dive = Swim.dive(trial.goal, new BlockPos(400, FEET + 8, -6));
                case TIMBER, GROVE -> {
                    p.getInventory().clearContent();
                    timber = trial.kind == Kind.GROVE ? new Gather(StockProbe.tasks().claims(), 3, null).search(0)
                            : new Gather(StockProbe.tasks().claims(), 3, null, 24);
                }
            }
            return false;
        }
        ticks++;
        if (p.hurtTime > 0 && !wasHurt) hurts++;
        wasHurt = p.hurtTime > 0;
        lowest = Math.min(lowest, p.getHealth());
        lowestAir = Math.min(lowestAir, p.getAirSupply());
        peakY = Math.max(peakY, p.getY());
        if (!p.onGround() && p.horizontalCollision && p.getY() < FEET + 0.5) lipPeak = Math.max(lipPeak, p.getY());
        if (p.isInWater()) {
            inWater++;
            swam = true;
            westmost = Math.min(westmost, p.getX());
            eastmost = Math.max(eastmost, p.getX());
        }
        if (p.isInLava()) throw new AssertionError("swimmer in lava");
        if (ticks > 2400) throw new AssertionError(trial.kind + " did not finish at " + p.position() + " water=" + p.isInWater());
        return switch (trial.kind) {
            case LAKE, CURRENT -> arrival(p, command);
            case LEDGE -> ledge(p);
            case DIVE -> dive(p);
            case TIMBER, GROVE -> timber(p);
        };
    }

    private boolean timber(EntityPlayerMPFake p) {
        var outcome = timber.tick(p);
        int logs = p.getInventory().countItem(Items.SPRUCE_LOG);
        if (logs < 3 && outcome == Skill.Outcome.RUNNING) return false;
        timber.stop(p);
        if (logs < 3 || !swam || p.isInWater() || p.getZ() < trial.goal.getZ() - 3 || lowestAir < SwimPlan.SAFE_FLOOR)
            throw new AssertionError("Failed timber crossing at " + p.position() + " logs=" + logs + " " + timber.detail());
        report(p, "spruce=" + logs);
        return next();
    }

    private boolean arrival(EntityPlayerMPFake p, Consumer<String> command) {
        double toGoal = Vec3.atBottomCenterOf(trial.goal).subtract(p.position()).horizontalDistance();
        if (p.isInWater() || !p.onGround() || toGoal > 2.5 || p.getDeltaMovement().horizontalDistance() > 0.02) return false;
        if (!swam) throw new AssertionError(trial.kind + " arrived without swimming");
        report(p, String.format(Locale.ROOT, "miss=%.1f waterX=%.1f..%.1f", toGoal, westmost, eastmost));
        command.accept("stop " + WHO);
        command.accept("resume " + WHO);
        return next();
    }

    private boolean ledge(EntityPlayerMPFake p) {
        if (p.isInWater() || !p.onGround() || ticks < 10) return false;
        if (p.getZ() < 5.6) throw new AssertionError("left the pool away from the notch, at " + p.position());
        report(p, String.format(Locale.ROOT, "lipPeak=%.2f lipAboveSurface=%.2f", lipPeak, lipPeak - (GROUND + 8 / 9.0)));
        return next();
    }

    private boolean dive(EntityPlayerMPFake p) {
        var outcome = dive.tick(p);
        if (outcome == Skill.Outcome.RUNNING) return false;
        dive.stop(p);
        if (outcome != Skill.Outcome.SUCCESS || !dive.reached())
            throw new AssertionError("dive failed: " + dive.detail() + " at " + p.position());
        if (p.isInWater()) throw new AssertionError("dive ended in the water");
        report(p, String.format(Locale.ROOT, "touched=%b swimAir=%d", dive.reached(), dive.lowestAir()));
        if (lowestAir < SwimPlan.SAFE_FLOOR - 30) throw new AssertionError("air fell below the safe floor: " + lowestAir);
        return next();
    }

    private void report(EntityPlayerMPFake p, String extra) {
        double damage = p.getMaxHealth() - lowest;
        var line = String.format(Locale.ROOT, "SWIM trial=%s ticks=%d waterTicks=%d lowestAir=%d damage=%.1f hurts=%d at=%s %s",
                trial.kind, ticks, inWater, lowestAir, damage, hurts, p.blockPosition().toShortString(), extra);
        lines.add(line);
        LoggerFactory.getLogger("olympus-test").info(line);
        if (damage > 0 || hurts > 0) throw new AssertionError(trial.kind + " hurt the swimmer: " + line);
    }

    private boolean next() {
        trial = null;
        return false;
    }

    private static Vec3 at(int x, int y, int z) { return Vec3.atBottomCenterOf(new BlockPos(x, y, z)); }

    private static void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
        for (var pos : BlockPos.betweenClosed(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2))) level.setBlock(pos, state, 3);
    }
}
