package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Only this isolated arena places the opponents, the low roof and the two-block wall. */
final class CoverProbe {
    private enum Stage { ARCHER, STOP, AERIAL, DIVE, SHIELD, LEDGE, BANK }
    private Stage stage = Stage.ARCHER;
    private int ticks;
    private int sheltered;
    private BlockPos start;
    private Vec3 stopped;
    private Mob enemy;
    private double wallWalk;
    private double roofWalk;
    private int blocks;
    private int ledgeBlocks;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(p != null && p.isAlive(), "No survivor");
        check(++ticks <= (stage == Stage.LEDGE && Boolean.getBoolean("olympus.test.caveLedge") ? 600 : 180),
                "No response in " + stage + " at " + p.position());
        var level = p.level();
        switch (stage) {
            case ARCHER -> {
                if (ticks == 1) {
                    server.tickRateManager().setTickRate(60);
                    start = p.blockPosition();
                    check(p.getInventory().isEmpty(), "Unexpected stock");
                    for (int x = 2; x <= 4; x++) for (int y = 0; y <= 1; y++)
                        level.setBlockAndUpdate(start.offset(x, y, 1), Blocks.STONE.defaultBlockState());
                    enemy = EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
                    check(enemy != null, "Missing skeleton");
                    enemy.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
                    spawn(p, p.position().add(0, 0, 12));
                    check(p.hasLineOfSight(enemy), "Hidden skeleton");
                }
                if (p.hasLineOfSight(enemy)) break;
                wallWalk = p.position().distanceTo(Vec3.atBottomCenterOf(start));
                check(wallWalk > 1 && wallWalk < 6 && p.getZ() < start.getZ() + 1 && p.onGround(),
                        "Did not step behind the wall");
                if (++sheltered >= 12) {
                    command.accept("stop");
                    enemy.discard();
                    advance(Stage.STOP);
                }
            }
            case STOP -> {
                if (ticks == 10) {
                    stopped = p.position();
                    start = p.blockPosition();
                    for (int x = -4; x <= -2; x++) for (int z = -2; z <= 0; z++)
                        level.setBlockAndUpdate(start.offset(x, 2, z), Blocks.STONE.defaultBlockState());
                    enemy = EntityTypes.PHANTOM.create(level, EntitySpawnReason.EVENT);
                    spawn(p, p.position().add(2, 6, -4));
                    check(p.hasLineOfSight(enemy), "Hidden phantom");
                }
                if (ticks < 20) break;
                check(p.position().distanceTo(stopped) < 0.05 && !p.isUsingItem(), "Stop failed");
                command.accept("resume");
                advance(Stage.AERIAL);
            }
            case AERIAL -> {
                if (!level.getBlockState(p.blockPosition().above(2)).is(Blocks.STONE)) break;
                roofWalk = p.position().distanceTo(stopped);
                check(roofWalk > 1 && roofWalk < 6 && p.onGround(), "Did not take overhead cover");
                if (++sheltered >= 10) {
                    enemy.discard();
                    command.accept("stop");
                    command.accept("combat Atlas true");
                    p.getInventory().setItem(0, new ItemStack(Items.IRON_AXE));
                    command.accept("resume");
                    advance(Stage.DIVE);
                }
            }
            case DIVE -> {
                if (ticks < 40) break;
                if (ticks == 40) {
                    enemy = EntityTypes.PHANTOM.create(level, EntitySpawnReason.EVENT);
                    spawn(p, p.position().add(0, 1.6, -2.4));
                }
                if (ticks == 43) enemy.snapTo(p.position().add(0, 1.2, -1.8), 0, 0);
                var damage = enemy.getLastDamageSource(1);
                if (damage == null || damage.getDirectEntity() != p) break;
                check(enemy.getHealth() < enemy.getMaxHealth() && p.getMainHandItem().getDamageValue() > 0,
                        "No authoritative phantom damage or axe wear");
                enemy.discard();
                command.accept("combat Atlas false");
                command.accept("stop");
                advance(Stage.SHIELD);
            }
            case SHIELD -> {
                if (ticks == 1) {
                    // Face a crossbow from open ground while wounded, hungry and without food.
                    for (var pos : BlockPos.betweenClosed(start.offset(-5, 0, -4), start.offset(5, 3, 4))) {
                        if (level.getBlockState(pos).is(Blocks.STONE)) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                    }
                    stopped = p.position();
                    check(p.hurtServer(level, p.damageSources().generic(), p.getHealth() - 6), "Injury rejected");
                    p.getFoodData().setFoodLevel(5);
                    p.getInventory().setItem(12, new ItemStack(Items.SHIELD));
                    enemy = EntityTypes.PILLAGER.create(level, EntitySpawnReason.EVENT);
                    check(enemy != null, "No crossbow patrol");
                    enemy.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CROSSBOW));
                    spawn(p, p.position().add(0, 0, 12));
                    command.accept("resume");
                }
                if (p.isBlocking() && p.getUseItem().is(Items.SHIELD)) {
                    check(p.getOffhandItem().is(Items.SHIELD) && p.getInventory().getItem(12).isEmpty(),
                            "Shield should move from pack to offhand before blocking");
                    blocks++;
                }
                if (p.position().distanceTo(stopped) < 2) break;
                check(blocks >= 10 && !p.isUsingItem() && Math.abs(p.getX() - stopped.x) > 0.5
                        && p.getZ() < stopped.z - 0.5, "Expected a shield followed by evasive movement");
                check(p.getHealth() <= 6 && p.getFoodData().getFoodLevel() <= 5, "Unexpected recovery");
                enemy.discard();
                command.accept("stop");
                advance(Stage.LEDGE);
            }
            case LEDGE -> {
                if (ticks < 8) break;
                if (ticks == 8) {
                    boolean cave = Boolean.getBoolean("olympus.test.caveLedge");
                    var perch = p.blockPosition().offset(0, cave ? 6 : 13, cave ? 10 : 6);
                    level.setBlockAndUpdate(perch.below(), Blocks.STONE.defaultBlockState());
                    enemy = EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
                    check(enemy != null, "No archer on high ledge");
                    enemy.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
                    spawn(p, Vec3.atBottomCenterOf(perch).add(0, 0, -.5));
                    check(p.hasLineOfSight(enemy), "Hidden ledge");
                    if (cave) enemy.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
                    p.getInventory().setItem(12, new ItemStack(Items.APPLE));
                    command.accept("combat Atlas true");
                    command.accept("resume");
                }
                if (p.isBlocking()) ledgeBlocks++;
                if (p.getFoodData().getFoodLevel() <= 5) break;
                check(ledgeBlocks > 5 && p.hasLineOfSight(enemy) && p.getInventory().countItem(Items.APPLE) == 0,
                        "Did not first guard and then eat in view of the idle archer");
                LoggerFactory.getLogger("olympus-test").info("COVER_LEDGE guarded={} meal=true ticks={}", ledgeBlocks, ticks);
                enemy.discard();
                command.accept("combat Atlas false");
                command.accept("stop");
                p.getFoodData().setFoodLevel(5);
                advance(Stage.BANK);
            }
            case BANK -> {
                if (ticks < 8) break;
                if (ticks == 8) {
                    // An injured, hungry worker has no shield and the only dry
                    // roof is one step up. The approaching phantom is still high.
                    p.getInventory().clearContent();
                    start = p.blockPosition();
                    for (int x = 2; x <= 5; x++) for (int z = -1; z <= 1; z++) {
                        level.setBlockAndUpdate(start.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                        if (x >= 3) level.setBlockAndUpdate(start.offset(x, 4, z), Blocks.STONE.defaultBlockState());
                    }
                    enemy = EntityTypes.PHANTOM.create(level, EntitySpawnReason.EVENT);
                    spawn(p, p.position().add(0, 19, 2));
                    check(p.hasLineOfSight(enemy), "Wounded worker cannot see high phantom");
                    command.accept("resume");
                }
                boolean protectedNow = p.onGround() && p.getBlockY() == start.getY() + 1
                        && level.getBlockState(p.blockPosition().above(3)).is(Blocks.STONE);
                if (sheltered == 0 && !protectedNow) break;
                check(protectedNow, "Abandoned the raised roof between passes");
                if (++sheltered == 1) enemy.discard();
                if (sheltered < 75) break;
                check(p.getHealth() <= 6 && p.getFoodData().getFoodLevel() <= 5 && p.getInventory().isEmpty(),
                        "Unexpected recovery or equipment");
                LoggerFactory.getLogger("olympus-test").info(
                        "COVER wallWalk={} blockedSight=true stop=true roofWalk={} diveHit=true crossbowShieldTicks={} injuredEvade=true raisedRoofTicks={}",
                        wallWalk, roofWalk, blocks, sheltered);
                return true;
            }
        }
        return false;
    }

    private void spawn(ServerPlayer p, Vec3 position) {
        check(enemy != null, "Missing fixture mob");
        enemy.setNoAi(true);
        enemy.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        enemy.snapTo(position, 0, 0);
        check(p.level().addFreshEntity(enemy), "Mob fixture rejected");
    }

    private void advance(Stage next) {
        ticks = 0;
        sheltered = 0;
        stage = next;
    }
}
