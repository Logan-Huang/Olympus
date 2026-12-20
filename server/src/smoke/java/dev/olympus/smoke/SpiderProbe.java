package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated arena. Staged neutral, named and direct-hit cases followed by a live, mobile spider. */
final class SpiderProbe {
    private enum Stage { CALM, NAMED, DISABLED, CAVE, HUNTED }
    private Stage stage = Stage.CALM;
    private int elapsed, wear, previousHit, hits, sprintTicks;
    private float health;
    private Spider spider;
    private Vec3 start;

    boolean tick(ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        check(++elapsed < 300 && p.isAlive(), "Spider drill " + stage + " at " + p.position() + " hp " + p.getHealth()
                + " spider hp " + (spider == null ? "-" : spider.getHealth()) + " swings " + hits);
        if (elapsed == 1) {
            command.accept("stop");
            if (start == null) {
                level.getServer().tickRateManager().setTickRate(60);
                start = Vec3.atBottomCenterOf(p.blockPosition());
                p.getInventory().add(new ItemStack(Items.STONE_AXE));
            }
            p.snapTo(start);
            p.connection.resetPosition();
            p.removeAllEffects();
            p.setHealth(p.getMaxHealth());
            command.accept("combat Atlas " + (stage != Stage.DISABLED));
            command.accept("resume");
            wear = damage(p);
        }
        if (elapsed < 25) return false;
        if (elapsed == 25) {
            if (stage == Stage.HUNTED) {
                // Shade keeps a daylight roll from making the spider neutral halfway through.
                var center = BlockPos.containing(start).above(5);
                for (var b : BlockPos.betweenClosed(center.offset(-14, 0, -14), center.offset(14, 0, 14)))
                    level.setBlock(b, Blocks.STONE.defaultBlockState(), 2);
            }
            spider = stage == Stage.CAVE ? EntityTypes.CAVE_SPIDER.create(level, EntitySpawnReason.EVENT)
                    : EntityTypes.SPIDER.create(level, EntitySpawnReason.EVENT);
            check(spider != null, "Missing spider fixture");
            spider.setNoAi(stage != Stage.HUNTED);
            spider.snapTo(start.add(0, 0, stage == Stage.HUNTED ? 6 : stage == Stage.CAVE ? 1.4 : 3.1));
            if (stage == Stage.NAMED) spider.setCustomName(Component.literal("Webster"));
            check(level.addFreshEntity(spider) && p.hasLineOfSight(spider), "Spider isn't visible");
            health = spider.getHealth();
            if (stage == Stage.HUNTED) spider.setTarget(p);
            else if (stage == Stage.CAVE) check(spider.doHurtTarget(level, p), "Cave spider hit refused");
            else spider.setAggressive(stage != Stage.CALM);
            return false;
        }
        if (stage.ordinal() < Stage.CAVE.ordinal()) {
            if (elapsed < 36) spider.snapTo(start.add(0, 0, 3.1 - 0.13 * (elapsed - 25)));
            check(health == spider.getHealth() && damage(p) == wear, "Unexpected swing at " + stage);
            if (stage == Stage.CALM) check(start.distanceToSqr(p.position()) < 0.1, "Fled a neutral spider");
            if (stage == Stage.DISABLED && p.isSprinting() && p.getDeltaMovement().horizontalDistance() > 0.12)
                sprintTicks++;
            if (elapsed < 61) return false;
            if (stage == Stage.DISABLED)
                check(sprintTicks >= 2 && p.distanceTo(spider) > 5, "Did not sprint out of danger " + sprintTicks);
        } else {
            if (spider.getHealth() < health) {
                var source = spider.getLastDamageSource(1);
                check(source != null && source.getDirectEntity() == p && p.getAttackStrengthScale(0) < 1
                        && damage(p) > wear, "No charged axe counter");
                check(previousHit == 0 || elapsed - previousHit >= 19, "Hit without recharging");
                health = spider.getHealth();
                previousHit = elapsed;
                hits++;
            }
            if (stage == Stage.HUNTED) {
                if (spider.isAlive()) return false;
                check(hits >= 2 && p.getHealth() > 8, "Failed to hold off a chasing spider");
                LoggerFactory.getLogger("olympus-test").info(
                        "SPIDER calmSafe=true namedSafe=true disabledSafe=true sprintTicks={} caveCounter=true pursuitHits={} hp={} elapsed={}",
                        sprintTicks, hits, p.getHealth(), elapsed);
                return true;
            }
            if (hits == 0) return false;
        }
        spider.discard();
        spider = null;
        elapsed = previousHit = hits = 0;
        stage = Stage.values()[stage.ordinal() + 1];
        return false;
    }

    private static int damage(ServerPlayer p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(Items.STONE_AXE)) return stack.getDamageValue();
        throw new AssertionError("Lost axe");
    }
}
