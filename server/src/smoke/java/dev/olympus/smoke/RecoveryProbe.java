package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable fixture only. Set a known nearby world spawn. The server chooses Atlas's respawn. */
final class RecoveryProbe {
    private final boolean distant = Boolean.getBoolean("olympus.test.distantRecovery");
    private final boolean forest = Boolean.getBoolean("olympus.test.forestRecovery");
    private boolean placed;
    private ServerPlayer original;
    private LevelData.RespawnData spawn;
    private int radius;
    private int ticks;
    private int collected;
    private Vec3 death;
    private Vec3 previous;
    private Vec3 momentum;
    private boolean grounded;
    private double walked;
    private boolean interrupted;
    private boolean returned;
    private java.util.List<ItemEntity> observed;

    /** The generated stand where a timber carrier kept getting trapped on the way back to her gear. */
    boolean forest(ServerPlayer player, java.util.function.Consumer<String> command) throws IOException {
        if (player == null) return false;
        if (!placed) {
            var start = new BlockPos(42,103,42);
            var world = player.level();
            world.getServer().tickRateManager().setTickRate(100);
            world.getChunkAt(start);
            var landing = BlockPos.betweenClosedStream(start.offset(-4,-5,-4),start.offset(4,5,4))
                    .map(BlockPos::immutable).filter(at -> world.getBlockState(at.below()).isSolidRender()
                            && world.getBlockState(at).isAir() && world.getBlockState(at.above()).isAir())
                    .min(java.util.Comparator.comparingDouble(start::distSqr)).orElseThrow();
            player.snapTo(Vec3.atBottomCenterOf(landing));
            player.connection.resetPosition();
            placed = true;
            return false;
        }
        if (original == null && player.onGround() && ticks >= 9) command.accept("mode Atlas civilization");
        return tick(player);
    }

    boolean tick(ServerPlayer atlas) throws IOException {
        check(++ticks < (forest ? 5000 : distant ? 900 : 300), "Recovery timeout, walked " + walked
                + " at " + previous + " to " + death);
        if (atlas == null) return false;
        var level = atlas.level();
        var rules = level.getGameRules();
        var inventory = atlas.getInventory();
        if (original == null) {
            if (!atlas.onGround() || ticks < 10) return false;
            original = atlas;
            death = atlas.position();
            spawn = level.getRespawnData();
            radius = rules.get(GameRules.RESPAWN_RADIUS);
            rules.set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
            var origin = forest ? new BlockPos(1,100,2) : atlas.blockPosition().east(distant ? 64 : 9);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), origin, 0, 0));
            inventory.clearContent();
            inventory.setItem(2, new ItemStack(Items.COPPER_INGOT, 3));
            inventory.setItem(19, new ItemStack(Items.STRING, 2));
            if (forest) {
                // Repeat a failure with the same vanilla tosses. Only the disposable
                // fixture's player random source is seeded, just before death.
                long seed = Long.getLong("olympus.test.scatterSeed", atlas.getRandom().nextLong());
                LoggerFactory.getLogger("olympus-test").info("FOREST_SCATTER seed={}", seed);
                atlas.getRandom().setSeed(seed);
            }
            check(atlas.hurtServer(level, atlas.damageSources().genericKill(), 1000), "Death rejected");
            var drops = level.getEntitiesOfClass(ItemEntity.class, atlas.getBoundingBox().inflate(2),
                    item -> item.getItem().is(Items.COPPER_INGOT) || item.getItem().is(Items.STRING));
            check(drops.size() == 2 && inventory.isEmpty(), "Death did not scatter both stacks");
            observed = drops;
            return false;
        }
        if (atlas == original) return false;
        if (previous == null) {
            rules.set(GameRules.RESPAWN_RADIUS, radius, level.getServer());
            level.setRespawnData(spawn);
            check(original.getUUID().equals(atlas.getUUID()) && atlas.isAlive() && inventory.isEmpty(),
                    "Respawn identity or items restored");
            check(atlas.position().distanceTo(death) > (forest ? 47 : distant ? 62 : 7), "Respawn too close to drops " + death + " to " + atlas.position());
            if (forest) LoggerFactory.getLogger("olympus-test").info("FOREST_RECOVERY start={} target={}", atlas.position(), death);
        } else {
            var delta = atlas.position().subtract(previous);
            // Launch adds a sprint impulse (0.20) and running input (0.13)
            // to the horizontal velocity retained from the previous tick.
            boolean launch = grounded && !atlas.onGround() && Math.abs(delta.y - 0.42) < 0.001
                    && delta.subtract(momentum).horizontalDistance() < 0.335;
            boolean descent = forest && delta.y < 0 && delta.y > -1.2 && delta.horizontalDistance() < 0.55;
            check(delta.length() < 0.55 || launch || descent, "Recovery moved the player non-physically " + delta + " from " + previous);
            walked += delta.horizontalDistance();
        }
        previous = atlas.position();
        momentum = atlas.getDeltaMovement();
        grounded = atlas.onGround();
        if (forest) {
            if (ticks == 850) {
                // Fixture observation only. The returning worker has to find these without our help.
                for (var item : observed) {
                    LoggerFactory.getLogger("olympus-test").info("FOREST_SCATTER item={} at={}",
                            item.getItem().getItem(), item.position());
                }
            }
            var distance = previous.distanceTo(death);
            if (distance <= 6) returned = true;
            check(!returned || distance <= 24, "Left the scatter to do unrelated work at " + previous);
        }
        if (distant && Boolean.getBoolean("olympus.test.recoveryMeal")) {
            if (!interrupted && walked > 16) {
                interrupted = true;
                atlas.setHealth(5);
                atlas.getFoodData().setFoodLevel(17);
                atlas.getFoodData().setSaturation(0);
                inventory.setItem(6, new ItemStack(Items.BREAD));
            }
            if (walked > 24) check(interrupted && inventory.countItem(Items.BREAD) == 0 && atlas.getHealth() > 6,
                    "Recovery did not yield for a real meal");
        }
        if (inventory.countItem(Items.COPPER_INGOT) != 3 || inventory.countItem(Items.STRING) != 2) return false;
        if (++collected < 3) return false;
        if (forest) {
            // Inventory alone also passes when an unrelated walk scoops up
            // the last item while the recovery job still reports 3/5.
            var events = Files.readString(Path.of("logs", "latest.log"));
            var start = Pattern.compile("event=task_start id=([0-9a-f-]+) agent=Atlas task=recover 0/5").matcher(events);
            if (!start.find() || !events.contains("event=task_end agent=Atlas id=" + start.group(1)
                    + " status=succeeded detail=recover 5/5")) {
                check(collected < 20, "The original recovery job did not confirm both stacks");
                return false;
            }
        }
        check(walked > (forest ? 44 : distant ? 57 : 2), "No physical walk to pickups");
        LoggerFactory.getLogger("olympus-test").info("RECOVERY stacks=2 items=5 walked={} ticks={}", walked, ticks);
        return true;
    }
}
