package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Hazard fixtures for a disposable flat world. Atlas only moves and eats through production inputs. */
final class ReflexProbe {
    private enum Stage { EAT, FIRE, SURFACE, DANGER, STOP }
    private Stage stage = Stage.EAT;
    private int elapsed;
    private int ticks;
    private int stoppedAt;
    private boolean submerged;
    private BlockPos origin;
    private Mob hostile;
    private double distance;
    private Vec3 stopped;

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        ticks++;
        check(++elapsed < 100 && atlas.isAlive(), "Survival response failed in " + stage + " at " + atlas.position());
        var level = atlas.level();
        var food = atlas.getFoodData();
        var inventory = atlas.getInventory();
        switch (stage) {
            case EAT -> {
                if (elapsed == 1) {
                    command.accept("stop");
                    food.setFoodLevel(12);
                    inventory.setItem(0, new ItemStack(Items.POISONOUS_POTATO));
                    inventory.setItem(20, new ItemStack(Items.BREAD));
                    command.accept("resume");
                }
                if (elapsed == 10) {
                    check(atlas.isUsingItem() && atlas.getUseItem().is(Items.BREAD), "No safe meal");
                    command.accept("stop");
                    check(!atlas.isUsingItem(), "Eating survived emergency stop");
                }
                if (elapsed == 20) {
                    check(food.getFoodLevel() == 12 && inventory.countItem(Items.BREAD) == 1, "Interrupted meal charged");
                    command.accept("resume");
                }
                if (elapsed < 54 || food.getFoodLevel() != 17) return false;
                check(inventory.countItem(Items.BREAD) == 0 && inventory.countItem(Items.POISONOUS_POTATO) == 1,
                        "Meal did not consume exactly one bread");
                stage = Stage.FIRE;
            }
            case FIRE -> {
                if (elapsed == 1) {
                    origin = atlas.blockPosition();
                    level.setBlockAndUpdate(origin, Blocks.FIRE.defaultBlockState());
                }
                if (atlas.getBoundingBox().intersects(new AABB(origin))) return false;
                level.setBlockAndUpdate(origin, Blocks.AIR.defaultBlockState());
                stage = Stage.SURFACE;
            }
            case SURFACE -> {
                if (elapsed == 1) {
                    origin = atlas.blockPosition();
                    for (var pos : BlockPos.betweenClosed(origin.offset(-2, 0, -2), origin.offset(2, 1, 2))) {
                        boolean wall = Math.abs(pos.getX() - origin.getX()) == 2 || Math.abs(pos.getZ() - origin.getZ()) == 2;
                        level.setBlockAndUpdate(pos, (wall ? Blocks.STONE : Blocks.WATER).defaultBlockState());
                    }
                }
                submerged |= atlas.isUnderWater() && atlas.getAirSupply() < atlas.getMaxAirSupply();
                if (!submerged || atlas.isUnderWater() || atlas.getY() <= origin.getY() + 0.4) return false;
                for (var pos : BlockPos.betweenClosed(origin.offset(-2, 0, -2), origin.offset(2, 1, 2))) {
                    level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                }
                stage = Stage.DANGER;
            }
            case DANGER -> {
                if (elapsed < 15) return false;
                if (elapsed == 15) {
                    origin = atlas.blockPosition();
                    check(atlas.onGround(), "Did not land after water fixture");
                    check(atlas.hurtServer(level, atlas.damageSources().generic(), atlas.getHealth() - 6), "Injury rejected");
                    inventory.setItem(Inventory.SLOT_OFFHAND, new ItemStack(Items.SHIELD));
                    for (var direction : Direction.Plane.HORIZONTAL) {
                        level.setBlockAndUpdate(origin.relative(direction), Blocks.OAK_FENCE.defaultBlockState());
                    }
                    level.setBlockAndUpdate(origin.south(3).above(), Blocks.STONE.defaultBlockState());
                    hostile = EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
                    check(hostile != null, "Husk not created");
                    hostile.setNoAi(true);
                    hostile.snapTo(Vec3.atBottomCenterOf(origin.south(7)), 0, 0);
                    check(level.addFreshEntity(hostile) && !atlas.hasLineOfSight(hostile), "Threat not hidden");
                    distance = atlas.distanceTo(hostile);
                }
                if (elapsed == 30) {
                    check(!atlas.isUsingItem() && Math.abs(atlas.distanceTo(hostile) - distance) < 0.1,
                            "Reacted to an unseen hostile");
                    level.setBlockAndUpdate(origin.south(3).above(), Blocks.AIR.defaultBlockState());
                    check(atlas.hasLineOfSight(hostile), "Threat not visible");
                }
                if (elapsed < 35 || !atlas.isBlocking()) return false;
                check(atlas.getUseItem().is(Items.SHIELD), "No shield when cornered");
                for (var direction : Direction.Plane.HORIZONTAL) {
                    level.setBlockAndUpdate(origin.relative(direction), Blocks.AIR.defaultBlockState());
                }
                stage = Stage.STOP;
            }
            case STOP -> {
                if (stoppedAt == 0) {
                    if (atlas.distanceTo(hostile) - distance <= 2) return false;
                    command.accept("stop");
                    stoppedAt = elapsed;
                }
                if (elapsed == stoppedAt + 15) stopped = atlas.position();
                if (elapsed < stoppedAt + 30) return false;
                check(atlas.position().distanceTo(stopped) < 0.05 && !atlas.isUsingItem(), "Stop did not hold");
                hostile.discard();
                command.accept("resume");
                LoggerFactory.getLogger("olympus-test").info(
                        "REFLEX meal=true escapedFire=true surfaced=true shield=true retreat={} stop=true ticks={}",
                        atlas.distanceTo(hostile) - distance, ticks);
                return true;
            }
        }
        elapsed = 0;
        return false;
    }
}
