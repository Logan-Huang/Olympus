package dev.olympus.smoke;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.CombatProbe.spawn;
import static dev.olympus.smoke.ServerScenario.check;

/** Disposable 20 TPS arena. Staged threats with AI paused. Only vanilla damage, arrows and blocking count. */
final class InterceptProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private enum Stage { PACKED, DRAW, ARROW, RESUME, SPIDER, CLOSE, DISTANT, SPLASH }
    private Stage stage = Stage.PACKED;
    private int ticks, blockedBefore, activeAt;
    private Vec3 start;
    private Mob target, attacker;

    boolean tick(MinecraftServer server, ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        check(++ticks < 140, "Timed out during " + stage);
        switch (stage) {
            case PACKED -> {
                if (ticks == 1) {
                    server.tickRateManager().setTickRate(20);
                    start = CombatProbe.duelStart(server, p);
                    command.accept("combat Atlas true");
                    prepare(p, command);
                }
                if (ticks == 10) {
                    // No opponent or active combat plan. Only the incoming arrow is visible.
                    p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    p.getInventory().setItem(12, new ItemStack(Items.SHIELD));
                    blockedBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
                    var arrow = new Arrow(level, start.x + 11, start.y + 1.5, start.z, new ItemStack(Items.ARROW), null);
                    arrow.shoot(-11, .6, 0, 1.4f, 0);
                    check(level.addFreshEntity(arrow), "Missing loose arrow");
                }
                if (ticks <= 10) return false;
                if (ticks == 11) check(p.getInventory().getItem(12).isEmpty() && p.getOffhandItem().is(Items.SHIELD)
                        && p.getUseItem().is(Items.SHIELD), "No immediate shield swap without a target");
                if (ticks < 24) return false;
                check(p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) > blockedBefore
                        && p.getHealth() == 20 && p.getOffhandItem().isDamaged(), "Loose arrow was not blocked");
                check(!p.isUsingItem(), "Guard stuck after the loose arrow");
                LOG.info("INTERCEPT packedShield=1 blocked=true released=true");
                prepare(p, command);
                next(Stage.DRAW);
            }
            case DRAW -> {
                if (ticks == 15) target = spawn(level, EntityTypes.ZOMBIE, start.add(0, 0, 14), true, Items.IRON_HELMET);
                if (!p.isUsingItem() || !p.getUseItem().is(Items.BOW) || p.getTicksUsingItem() < 8) return false;
                blockedBefore = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
                attacker = CombatProbe.archer(level, start.add(-11, 0, 0), true);
                var arrow = new Arrow(level, attacker, new ItemStack(Items.ARROW), attacker.getMainHandItem());
                var line = p.getBoundingBox().getCenter().add(0, 1.2, 0).subtract(arrow.position());
                arrow.shoot(line.x, line.y, line.z, 1.4f, 0);
                check(level.addFreshEntity(arrow), "Missing test arrow");
                next(Stage.ARROW);
            }
            case ARROW -> {
                check(p.isUsingItem() && p.getUseItem().is(Items.SHIELD), "No shield on tick " + ticks);
                check(p.getInventory().countItem(Items.ARROW) == 16, "Fired while interrupting the draw");
                if (p.isBlocking() && activeAt == 0) activeAt = ticks;
                int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) - blockedBefore;
                check(p.getHealth() == 20 && ticks <= 12, "Missed the incoming arrow");
                if (blocked == 0) return false;
                check(activeAt > 0 && p.getOffhandItem().isDamaged(), "Missing active block or wear");
                LOG.info("INTERCEPT raised=1 blocking={} impact={} blockedStat={} health={}", activeAt, ticks, blocked, p.getHealth());
                attacker.discard();
                next(Stage.RESUME);
            }
            case RESUME -> {
                if (ticks < 6) return false;
                check(p.isUsingItem() && p.getUseItem().is(Items.BOW), "Did not resume the original fight");
                attacker = spawn(level, EntityTypes.SPIDER, p.position().add(0, 0, 1.8), true, null);
                check(attacker.doHurtTarget(level, p), "No spider provocation");
                next(Stage.SPIDER);
            }
            case SPIDER -> {
                if (ticks == 1) check(p.getMainHandItem().is(Items.IRON_SWORD) && p.getInventory().countItem(Items.ARROW) == 16,
                        "A fresh attacker did not interrupt the bow on the next tick");
                if (attacker.getLastHurtByMob() != p) return false;
                LOG.info("INTERCEPT spiderWeapon=1 spiderHit={}", ticks);
                prepare(p, command);
                next(Stage.CLOSE);
            }
            case CLOSE -> {
                if (ticks == 20) target = spawn(level, EntityTypes.CREEPER, start.add(0, 0, 2.7), true, null);
                if (ticks <= 20) return false;
                check(ticks == 21 && target.getLastHurtByMob() == p && target.getHealth() < target.getMaxHealth()
                        && p.getMainHandItem().isDamaged() && p.getHealth() == 20, "No first-tick paid counter");
                LOG.info("INTERCEPT creeperHit=1 remaining={} spawnProtection={}", target.getHealth(),
                        Boolean.getBoolean("olympus.test.spawnDefense"));
                prepare(p, command);
                next(Stage.DISTANT);
            }
            case DISTANT -> {
                if (ticks == 10) {
                    target = spawn(level, EntityTypes.CREEPER, start.add(0, 0, 14), true, null);
                    // A NoAI fixture never takes a physics step to discover its support.
                    check(level.getBlockState(target.blockPosition().below()).isSolidRender()
                            && target.getY() == target.getBlockY(), "Distant fixture is not on level ground");
                    target.setOnGround(true);
                }
                if (ticks <= 10) return false;
                check(p.position().distanceToSqr(start) < 1, "Closed on a creeper despite having ammunition");
                if (target.getHealth() == target.getMaxHealth()) return false;
                var hit = target.getLastDamageSource(1);
                check(hit != null && hit.getEntity() == p && hit.getDirectEntity() instanceof AbstractArrow
                        && p.getInventory().countItem(Items.ARROW) < 16, "No attributed arrow hit on the creeper");
                LOG.info("INTERCEPT rangedCreeperHit={} distance={}", ticks - 10, p.distanceTo(target));
                prepare(p, command);
                next(Stage.SPLASH);
            }
            case SPLASH -> {
                if (ticks == 10) {
                    target = spawn(level, EntityTypes.WITCH, start.add(0, 0, 8), true, null);
                    var bottle = new ThrownSplashPotion(level, target,
                            PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HARMING));
                    bottle.shoot(0, 2.5, -8, .75f, 0);
                    check(level.addFreshEntity(bottle), "Missing splash potion");
                }
                if (ticks <= 10) return false;
                check(!p.getUseItem().is(Items.SHIELD), "Tried to block splash with a shield");
                if (ticks < 17) return false;
                double lateral = Math.abs(p.getX() - start.x);
                check(lateral > .5, "No lateral dodge");
                LOG.info("INTERCEPT witchDodge={} ticks=7", lateral);
                return true;
            }
        }
        return false;
    }

    private void next(Stage next) {
        stage = next;
        ticks = 0;
    }

    private void prepare(ServerPlayer p, Consumer<String> command) {
        command.accept("stop");
        if (attacker != null) attacker.discard();
        if (target != null) target.discard();
        p.snapTo(start, 0, 0);
        p.connection.resetPosition();
        p.setHealth(p.getMaxHealth());
        var pack = p.getInventory();
        pack.clearContent();
        pack.setItem(0, new ItemStack(Items.IRON_SWORD));
        pack.setItem(1, new ItemStack(Items.BOW));
        pack.setItem(2, new ItemStack(Items.ARROW, 16));
        pack.setSelectedSlot(0);
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        command.accept("resume");
    }
}
