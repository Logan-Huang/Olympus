package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated range. The stationary archer and projectile are fixtures. All movement and hits are vanilla. */
final class PatrolProbe {
    private final CreeperProbe creeper = Boolean.getBoolean("olympus.test.creeper") ? new CreeperProbe() : null;
    private enum Stage { DISABLED, NAMED, QUIET, CHARGING, ARROW, RETURN }
    private Stage stage = Stage.DISABLED;
    private Pillager archer;
    private Vec3 start;
    private BlockPos log;
    private int ticks;
    private int wear;
    private float injury;
    private double advance;
    private Arrow arrow;

    boolean tick(ServerPlayer p, Consumer<String> command) throws IOException {
        if (creeper != null) return creeper.tick(p, command);
        var level = p.level();
        check(++ticks < 650 && p.isAlive(), "Patrol stalled in " + stage + " at " + p.position());
        if (stage == Stage.RETURN) {
            if (p.getInventory().countItem(Items.OAK_LOG) != 1 || ticks < 20) return false;
            var events = Files.readString(Path.of("logs/latest.log"));
            var match = Pattern.compile("event=task_yield agent=Atlas id=([a-f0-9-]+)").matcher(events);
            check(match.find() && events.contains("event=task_resume agent=Atlas id=" + match.group(1))
                    && (events.contains("event=patrol_step agent=AI.Atlas") || events.contains("event=combat_engage agent=Atlas"))
                    && level.getBlockState(log).isAir(), "Interrupted task did not resume");
            command.accept("combat Atlas false");
            LoggerFactory.getLogger("olympus-test").info(
                    "PATROL ignored=2 quietEngaged=true stationary=true arrowDamage={} approach={} wear={} resumed=true",
                    injury, advance, wear);
            return true;
        }
        if (ticks == 1) {
            command.accept("stop");
            if (stage == Stage.DISABLED) {
                level.getServer().tickRateManager().setTickRate(60);
                p.getInventory().setItem(0, new ItemStack(Items.IRON_AXE));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            } else command.accept("combat Atlas true");
            command.accept("resume");
        }
        if (ticks < 20) return false;
        if (ticks == 20) {
            check(p.onGround(), "Feet off the range");
            start = p.position();
            archer = EntityTypes.PILLAGER.create(level, EntitySpawnReason.EVENT);
            check(archer != null, "No pillager");
            archer.setNoAi(true);
            archer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CROSSBOW));
            archer.snapTo(start.add(0, 0, stage == Stage.ARROW ? 3.95 : 2.05), 180, 0);
            if (stage == Stage.NAMED) archer.setCustomName(Component.literal("Fixture"));
            if (stage != Stage.QUIET && stage != Stage.ARROW) archer.setChargingCrossbow(true);
            check(level.addFreshEntity(archer) && p.hasLineOfSight(archer), "Hidden archer");
            if (stage == Stage.ARROW) {
                // A worker with room beside it steps out of this arrow. The wound is what is being measured.
                wall(level, p.blockPosition(), Blocks.STONE);
                log = p.blockPosition().west(6);
                level.setBlockAndUpdate(log, Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(log.above(), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
                command.accept("gather Atlas 1");
                arrow = new Arrow(level, archer, new ItemStack(Items.ARROW), archer.getMainHandItem());
                var line = p.getBoundingBox().getCenter().subtract(arrow.position());
                arrow.shoot(line.x, line.y, line.z, 2.4f, 0);
                check(level.addFreshEntity(arrow), "No projectile");
            }
        }
        // Disabled defense and a named mob are ignored. An unnamed crossbow carrier is always hostile.
        if (stage.ordinal() < Stage.QUIET.ordinal()) {
            check(archer.getHealth() == archer.getMaxHealth() && p.getInventory().getItem(0).getDamageValue() == 0,
                    "Unauthorized attack during " + stage);
            if (ticks < 49) return false;
        } else {
            if (stage == Stage.ARROW && injury == 0) {
                var hit = p.getLastDamageSource(2);
                if (hit != null && hit.getDirectEntity() == arrow && hit.getEntity() == archer)
                    injury = p.getMaxHealth() - p.getHealth();
            }
            if (stage == Stage.ARROW && ticks < 44 && ticks % 3 == 0)
                LoggerFactory.getLogger("olympus-test").info("PATROL_STEP tick={} distance={} aside={} arrow={} grounded={} health={} charged={}",
                        ticks, p.distanceTo(archer), p.getX() - start.x, arrow.position().subtract(start), p.onGround(), p.getHealth(),
                        p.getAttackStrengthScale(0));
            check(ticks < 95, "Missed " + stage + " at " + p.position() + " damage=" + injury);
            if (archer.getHealth() == archer.getMaxHealth()) return false;
            var hit = archer.getLastDamageSource(1);
            check(hit != null && hit.getDirectEntity() == p && p.getAttackStrengthScale(0) < 1
                    && p.getMainHandItem().getDamageValue() > wear, "No paid charged hit");
            wear = p.getMainHandItem().getDamageValue();
            if (stage == Stage.ARROW) {
                advance = p.getZ() - start.z;
                check(injury > 0 && advance > 0.85 && advance < 2.8, "Unbounded or missing advance " + advance);
            }
        }
        archer.discard();
        if (stage == Stage.ARROW) wall(level, BlockPos.containing(start), Blocks.AIR);
        stage = Stage.values()[stage.ordinal() + 1];
        ticks = 0;
        return false;
    }

    private static void wall(ServerLevel level, BlockPos at, net.minecraft.world.level.block.Block block) {
        for (int z = -1; z <= 4; z++) for (int y = 0; y <= 1; y++) for (int x = -1; x <= 1; x += 2)
            level.setBlockAndUpdate(at.offset(x, y, z), block.defaultBlockState());
    }
}
