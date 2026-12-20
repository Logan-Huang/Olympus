package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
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
 * Disposable flat world only. Elytra trials through the production {@code travel} order and the owner's stop.
 * The fixture builds terrain, places the flyer and hands it an elytra, rockets and a chestplate; that setup and the
 * mid-flight wear are test-only. Everything between the order and the touchdown is the agent's own inputs.
 */
public final class FlightProbe {
    private static final int FEET = -60;
    private static final int GROUND = FEET - 1;
    private static final String WHO = "Atlas";

    private enum Kind { FLAT, RIDGE, BLOCKED, STOP, TOWER, WORN }

    private record Trial(Kind kind, Vec3 start, BlockPos goal, int rockets, Consumer<ServerLevel> build) {}

    private final List<Trial> trials;
    private final List<String> lines = new ArrayList<>();
    private int index = -1, wait, ticks, still, flightTicks, takeoff = -1, touchdown = -1, rocketsBefore, hurts, stopAt = -1;
    private Trial trial;
    private Vec3 takeoffAt, touchdownAt;
    private float lowest;
    private double maxFall, lowFall, maxY, sink, elytraLeftAtTouchdown = -1;
    private boolean fenced, worn, wasHurt;

    public FlightProbe(int phase) {
        var list = new ArrayList<Trial>();
        if (phase == 151) {
            list.add(new Trial(Kind.FLAT, at(100, FEET, 0), new BlockPos(100, FEET, 330), 64, level -> pad(level, 100, 330)));
            // A long ridge across the return path, higher than the cruise.
            list.add(new Trial(Kind.RIDGE, at(100, FEET, 330), new BlockPos(100, FEET, 0), 64, level -> {
                fill(level, 40, FEET, 160, 160, FEET + 33, 163, Blocks.STONE.defaultBlockState());
                pad(level, 100, 0);
            }));
            list.add(new Trial(Kind.BLOCKED, at(100, FEET, 0), new BlockPos(330, FEET, 0), 64, level -> pad(level, 330, 0)));
            // The stop trial takes off beside the closed pad, never among its fences.
            list.add(new Trial(Kind.STOP, at(336, FEET, 0), new BlockPos(336, FEET, 420), 64, level -> {}));
        } else {
            list.add(new Trial(Kind.TOWER, at(500, FEET + 60, 0), new BlockPos(500, FEET, 170), 0, level -> {
                fill(level, 499, FEET, -1, 501, FEET + 59, 1, Blocks.STONE.defaultBlockState());
                pad(level, 500, 170);
            }));
            list.add(new Trial(Kind.WORN, at(700, FEET, 0), new BlockPos(700, FEET, 520), 64, level -> {}));
        }
        var only = java.util.Arrays.stream(System.getProperty("olympus.test.flightTrials", "").split(","))
                .filter(n -> !n.isBlank()).toList();
        trials = list.stream().filter(t -> only.isEmpty() || only.contains(t.kind.name())).toList();
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var player = server.getPlayerList().getPlayerByName("AI." + WHO);
        if (!(player instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        if (trial == null) {
            if (++index >= trials.size()) return finish();
            trial = trials.get(index);
            trial.build.accept(level);
            var delta = Vec3.atBottomCenterOf(trial.goal).subtract(trial.start);
            p.snapTo(trial.start, (float) Math.toDegrees(Math.atan2(-delta.x, delta.z)), 0);
            p.connection.resetPosition();
            p.setDeltaMovement(Vec3.ZERO);
            equip(p, trial.rockets);
            reset();
            wait = 40;
            return false;
        }
        if (wait > 0) {
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            p.getFoodData().setSaturation(5);
            if (--wait > 0) return false;
            if (!p.onGround()) {
                wait = 1;
                if (++ticks > 400) throw new AssertionError(trial.kind + " start never settled");
                return false;
            }
            ticks = 0;
            lowest = p.getHealth();
            rocketsBefore = Wings.rockets(p);
            command.accept("travel " + WHO + " " + trial.goal.getX() + " " + trial.goal.getY() + " " + trial.goal.getZ());
            return false;
        }
        ticks++;
        observe(p, level, command);
        if (ticks > 2400) throw new AssertionError(trial.kind + " did not finish: " + p.position() + " flying=" + p.isFallFlying());
        boolean arrival = trial.kind == Kind.FLAT || trial.kind == Kind.RIDGE || trial.kind == Kind.TOWER;
        if (touchdown < 0 || !p.onGround() || p.isFallFlying()
                || arrival && p.getDeltaMovement().horizontalDistance() > 0.02) {
            still = 0;
            return false;
        }
        double toGoal = Vec3.atBottomCenterOf(trial.goal).subtract(p.position()).horizontalDistance();
        // An arrival walks the last blocks and stands still. Other trials end on the ground after a short rollout.
        if (arrival && toGoal > 3 && ticks - touchdown < 900 || ++still < 40) return false;
        report(p, toGoal);
        // Cancel whatever walk remains, then hand the agent back.
        if (trial.kind != Kind.STOP) command.accept("stop " + WHO);
        command.accept("resume " + WHO);
        trial = null;
        return false;
    }

    private void observe(EntityPlayerMPFake p, ServerLevel level, Consumer<String> command) {
        if (p.hurtTime > 0 && !wasHurt) hurts++;
        wasHurt = p.hurtTime > 0;
        lowest = Math.min(lowest, p.getHealth());
        maxFall = Math.max(maxFall, p.fallDistance);
        // Within a few blocks of the ground a fall counter that has built up can no longer be flared away safely.
        if (p.getY() < FEET + 8) lowFall = Math.max(lowFall, p.fallDistance);
        if (p.isFallFlying()) {
            if (takeoff < 0) {
                takeoff = ticks;
                takeoffAt = p.position();
            }
            flightTicks++;
            maxY = Math.max(maxY, p.getY());
            double toGoal = Vec3.atBottomCenterOf(trial.goal).subtract(p.position()).horizontalDistance();
            if (trial.kind == Kind.BLOCKED && !fenced && toGoal < 36) {
                // The pad and the ring around it close after the flyer has chosen it.
                fill(level, trial.goal.getX() - 2, FEET, trial.goal.getZ() - 2, trial.goal.getX() + 2, FEET,
                        trial.goal.getZ() + 2, Blocks.OAK_FENCE.defaultBlockState());
                fenced = true;
                LoggerFactory.getLogger("olympus-test").info("FLIGHT fence placed at distance {}", String.format(Locale.ROOT, "%.1f", toGoal));
            }
            if (trial.kind == Kind.STOP && stopAt < 0 && flightTicks == 100) {
                stopAt = ticks;
                command.accept("stop " + WHO);
            }
            if (trial.kind == Kind.WORN && !worn && flightTicks == 60) {
                // Test-only wear: twenty points left, about four hundred ticks of gliding.
                var wings = p.getItemBySlot(EquipmentSlot.CHEST);
                wings.setDamageValue(wings.getMaxDamage() - 21);
                worn = true;
            }
        } else if (takeoff >= 0 && touchdown < 0 && (p.onGround() || p.isInWater())) {
            touchdown = ticks;
            touchdownAt = p.position();
            sink = p.getDeltaMovement().y;
            var chest = p.getItemBySlot(EquipmentSlot.CHEST);
            elytraLeftAtTouchdown = chest.is(Items.ELYTRA) ? chest.getMaxDamage() - chest.getDamageValue() : -1;
        }
    }

    private void report(EntityPlayerMPFake p, double finalMiss) {
        if (takeoff < 0) throw new AssertionError(trial.kind + " never took off: " + p.position());
        double miss = Vec3.atBottomCenterOf(trial.goal).subtract(touchdownAt).horizontalDistance();
        double flown = touchdownAt.subtract(takeoffAt).horizontalDistance();
        int used = rocketsBefore - Wings.rockets(p);
        double damage = p.getMaxHealth() - lowest;
        var chest = p.getItemBySlot(EquipmentSlot.CHEST);
        var line = String.format(Locale.ROOT,
                "FLIGHT trial=%s flightTicks=%d flown=%.0f speed=%.2f rockets=%d landingMiss=%.1f finalMiss=%.1f damage=%.1f"
                        + " hurts=%d maxFall=%.2f lowFall=%.2f maxY=%.1f touchdownSink=%.2f elytraLeft=%.0f chest=%s stopToGround=%d touchdown=%.2f,%.2f,%.2f at=%s",
                trial.kind, flightTicks, flown, flightTicks == 0 ? 0 : flown / flightTicks, used, miss, finalMiss, damage,
                hurts, maxFall, lowFall, maxY, sink, elytraLeftAtTouchdown, chest.getItem(), stopAt < 0 ? -1 : touchdown - stopAt,
                touchdownAt.x, touchdownAt.y, touchdownAt.z, p.blockPosition().toShortString());
        lines.add(line);
        LoggerFactory.getLogger("olympus-test").info(line);
        if (damage > 0 || hurts > 0) throw new AssertionError(trial.kind + " hurt the flyer: " + line);
        if (lowFall >= 3) throw new AssertionError(trial.kind + " came in falling: " + line);
        switch (trial.kind) {
            case FLAT, RIDGE, TOWER -> {
                if (miss > 4) throw new AssertionError(trial.kind + " landed off the pad: " + line);
                if (finalMiss > 3) throw new AssertionError(trial.kind + " did not reach the pad: " + line);
                if (trial.kind != Kind.TOWER && !chest.is(Items.IRON_CHESTPLATE))
                    throw new AssertionError(trial.kind + " did not put the chestplate back: " + line);
                if (trial.kind == Kind.TOWER && used != 0) throw new AssertionError("tower glide used rockets: " + line);
                if (trial.kind == Kind.FLAT && used > 7) throw new AssertionError("too many rockets: " + line);
            }
            case BLOCKED -> {
                if (!fenced) throw new AssertionError("landing closed too late to test: " + line);
                var cell = BlockPos.containing(touchdownAt);
                if (Math.abs(cell.getX() - trial.goal.getX()) <= 2 && Math.abs(cell.getZ() - trial.goal.getZ()) <= 2)
                    throw new AssertionError("landed in the closed pad: " + line);
                if (miss > 14) throw new AssertionError("go-around landed too far away: " + line);
            }
            case STOP -> {
                if (stopAt < 0) throw new AssertionError("stop never sent: " + line);
                if (touchdown - stopAt > 600) throw new AssertionError("stop landing too slow: " + line);
            }
            case WORN -> {
                if (!worn) throw new AssertionError("wear never applied: " + line);
                if (elytraLeftAtTouchdown < 2) throw new AssertionError("elytra broke before landing: " + line);
                if (miss < 30) throw new AssertionError("worn elytra flight did not divert: " + line);
            }
        }
    }

    private boolean finish() {
        LoggerFactory.getLogger("olympus-test").info("FLIGHT_SUMMARY trials={}", lines.size());
        return true;
    }

    private void reset() {
        ticks = still = flightTicks = hurts = 0;
        takeoff = touchdown = stopAt = -1;
        takeoffAt = touchdownAt = null;
        maxFall = lowFall = sink = 0;
        maxY = Double.NEGATIVE_INFINITY;
        elytraLeftAtTouchdown = -1;
        fenced = worn = wasHurt = false;
    }

    /** Test-only kit: an elytra in the pack, plain rockets and an iron chestplate worn. */
    private static void equip(EntityPlayerMPFake p, int rockets) {
        var inventory = p.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (stack.is(Items.ELYTRA) || stack.is(Items.FIREWORK_ROCKET) || stack.is(Items.IRON_CHESTPLATE))
                inventory.setItem(slot, ItemStack.EMPTY);
        }
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        inventory.setItem(12, new ItemStack(Items.ELYTRA));
        if (rockets > 0) inventory.setItem(13, new ItemStack(Items.FIREWORK_ROCKET, rockets));
    }

    private static void pad(ServerLevel level, int x, int z) {
        fill(level, x - 1, GROUND, z - 1, x + 1, GROUND, z + 1, Blocks.SMOOTH_STONE.defaultBlockState());
    }

    private static Vec3 at(int x, int y, int z) { return Vec3.atBottomCenterOf(new BlockPos(x, y, z)); }

    private static void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
        for (var pos : BlockPos.betweenClosed(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2))) level.setBlock(pos, state, 2);
    }
}
