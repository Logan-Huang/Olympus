package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/** Live AI and normal fuses. The test places a wall, log, initial gear and two hostiles. */
final class CreeperProbe {
    private Creeper enemy;
    private BlockPos log;
    private BlockPos wall;
    private int ticks, hits, lastHit, escaped;
    private double retreat;
    private boolean primed;
    private int wear;

    boolean tick(ServerPlayer p, Consumer<String> command) throws IOException {
        var level = p.level();
        check(++ticks < 950 && p.isAlive(), "Creeper stalled at " + p.position() + " hits=" + hits);
        if (ticks == 1) {
            command.accept("stop");
            level.getServer().tickRateManager().setTickRate(80);
            command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 20) return false;
        if (ticks == 20) {
            check(p.onGround(), "Unstable feet");
            enemy = spawn(p, 2.5);
        }
        if (escaped == 0) {
            check(enemy.isAlive() && enemy.getHealth() == enemy.getMaxHealth(), "Unarmed worker did not disengage");
            primed |= enemy.getSwelling(1) > 0;
            check(ticks < 115 && p.getHealth() == p.getMaxHealth(), "Caught in the first blast");
            if (p.distanceTo(enemy) < 7 || enemy.getSwelling(1) > 0) return false;
            check(primed, "First creeper did not light its fuse");
            enemy.discard();
            enemy = null;
            escaped = ticks;
            p.getInventory().setItem(0, new ItemStack(Items.IRON_AXE));
        }
        if (ticks < escaped + 35) return false;
        if (ticks == escaped + 35) {
            wall = p.blockPosition().west(2);
            for (int x = -2; x <= 2; x++) for (int y = 0; y <= 2; y++)
                level.setBlockAndUpdate(wall.offset(0, y, x), Blocks.OAK_PLANKS.defaultBlockState());
            log = p.blockPosition().east(6);
            level.setBlockAndUpdate(log, Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(log.above(), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1));
            command.accept("gather Atlas 1");
            enemy = spawn(p, 7);
        }
        if (enemy != null) {
            if (p.getMainHandItem().getDamageValue() > wear && p.getMainHandItem().is(Items.IRON_AXE)) {
                var hit = enemy.getLastDamageSource(1);
                check(hit != null && hit.getDirectEntity() == p, "Lost melee attribution");
                wear = p.getMainHandItem().getDamageValue();
                if (hits != 0) check(ticks - lastHit >= 17, "Uncharged flailing");
                hits++;
                lastHit = ticks;
            }
            if (hits != 0 && enemy.isAlive()) retreat = Math.max(retreat, p.distanceTo(enemy));
            if (enemy.isAlive()) return false;
            check(hits >= 3 && retreat > 6 && enemy.getHealth() == 0 && !enemy.isRemoved(), "Creeper detonated or no retreat");
            enemy = null;
        }
        if (p.getInventory().countItem(Items.OAK_LOG) != 1) return false;
        var events = Files.readString(Path.of("logs/latest.log"));
        var match = Pattern.compile("event=task_yield agent=Atlas id=([a-f0-9-]+)").matcher(events);
        check(match.find() && events.contains("event=task_resume agent=Atlas id=" + match.group(1))
                && level.getBlockState(log).isAir(), "Interrupted task did not resume");
        if (!events.contains("event=task_end agent=Atlas id=" + match.group(1) + " status=succeeded")) return false;
        check(level.getBlockState(wall).is(Blocks.OAK_PLANKS) && p.getHealth() == p.getMaxHealth(), "Blast hit the wall or builder");
        LoggerFactory.getLogger("olympus-test").info(
                "CREEPER_OK escapedPrimed={} hits={} wear={} retreat={} resumed=true ticks={}", primed,hits,wear,retreat,ticks);
        return true;
    }

    private Creeper spawn(ServerPlayer p, double distance) {
        var c = EntityTypes.CREEPER.create(p.level(), EntitySpawnReason.EVENT);
        check(c != null, "Missing creeper");
        c.snapTo(p.position().add(0, 0, distance),180,0);
        check(p.level().addFreshEntity(c) && p.hasLineOfSight(c), "Hidden target");
        c.setTarget(p);
        return c;
    }
}
