package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** The fixture supplies terrain and a crossing animal. All items come from survival actions. */
final class SurvivalProbe {
    private enum Stage { START, PROTECTED, HIDDEN, CANCEL, LOGS, PLANKS, TABLE, STICKS, PLACE, PICK, OCCUPIED, STONE, SMELT, LIGHT, VERIFY, DEPOSIT, WITHDRAW, JUMP }
    private final boolean linked = System.getenv("OLYMPUS_BRIDGE_PORT") != null;
    private Stage step = Stage.START;
    private int elapsed;
    private int ticks;
    private BlockPos forbidden;
    private BlockPos hidden;
    private BlockPos wall;
    private BlockPos tree;
    private BlockPos table;
    private BlockPos stone;
    private BlockPos furnace;
    private BlockPos torch;
    private BlockPos chest;
    private int pickupTick;
    private Cow crossing;
    private int crossingTick;

    boolean tick(ServerPlayer player, Consumer<String> command) {
        var level = player.level();
        var inv = player.getInventory();
        ticks++;
        elapsed++;
        int limit = step == Stage.LOGS ? 900 : 320;
        if (elapsed > limit) {
            command.accept("inspect Hermes");
            throw new AssertionError("Survival stalled at " + step + " near " + player.position() + " tree=" + tree);
        }
        switch (step) {
            case START -> {
                check(inv.isEmpty(), "Survival chain must start empty");
                forbidden = player.blockPosition().above(5);
                check(forbidden.getY() == -55, "Unexpected protected fixture elevation");
                level.setBlockAndUpdate(forbidden, Blocks.OAK_LOG.defaultBlockState());
                command.accept("mine Hermes " + xyz(forbidden));
                step = Stage.PROTECTED;
            }
            case PROTECTED -> {
                if (elapsed < 70) return false;
                check(level.getBlockState(forbidden).is(Blocks.OAK_LOG) && inv.isEmpty(), "Protected log broken");
                level.setBlockAndUpdate(forbidden, Blocks.AIR.defaultBlockState());
                hidden = player.blockPosition().north(3).above();
                level.setBlockAndUpdate(hidden, Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(hidden.south(), Blocks.STONE.defaultBlockState());
                command.accept("mine Hermes " + xyz(hidden));
                step = Stage.HIDDEN;
            }
            case HIDDEN -> {
                if (elapsed < 70) return false;
                check(level.getBlockState(hidden).is(Blocks.OAK_LOG) && inv.isEmpty(), "Hidden log broken");
                level.setBlockAndUpdate(hidden, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(hidden.south(), Blocks.AIR.defaultBlockState());
                tree = player.blockPosition().west(6);
                for (int i = 0; i < 4; i++) level.setBlockAndUpdate(tree.above(i), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(tree.above(4), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
                command.accept("mine Hermes " + xyz(tree));
                step = Stage.CANCEL;
            }
            case CANCEL -> {
                if (elapsed == 32) command.accept("stop Hermes");
                if (elapsed < 85) return false;
                check(inv.isEmpty() && level.getBlockState(tree).is(Blocks.OAK_LOG), "Stop failed to abort mining");
                command.accept(linked ? "ask Hermes gather 4 logs" : "gather Hermes 4");
                step = Stage.LOGS;
            }
            case LOGS -> {
                if (crossingTick == 0 && player.isSwinging()) {
                    crossing = EntityTypes.COW.create(level, EntitySpawnReason.EVENT);
                    check(crossing != null, "No cow for the obstruction test");
                    crossing.setNoAi(true);
                    crossing.snapTo(player.position().lerp(Vec3.atBottomCenterOf(tree), 0.5), 0, 0);
                    check(level.addFreshEntity(crossing), "Cow not loaded");
                    crossingTick = ticks;
                }
                if (crossing != null && ticks - crossingTick >= 11) {
                    check(level.getBlockState(tree).is(Blocks.OAK_LOG) && !player.isSwinging(),
                            "Continued mining through the cow");
                    crossing.discard();
                    crossing = null;
                }
                if (inv.countItem(Items.OAK_LOG) != 4) return false;
                check(crossingTick != 0 && crossing == null, "Missed the mining obstruction");
                // Let the gathering skill confirm the last pickup on the next tick.
                if (pickupTick == 0) pickupTick = ticks;
                if (ticks - pickupTick < 2) return false;
                pickupTick = 0;
                for (int i = 0; i < 4; i++) check(level.getBlockState(tree.above(i)).isAir(), "Unmined log");
                command.accept(linked ? "ask Hermes craft 3 planks" : "craft Hermes planks 3");
                step = Stage.PLANKS;
            }
            case PLANKS -> {
                if (inv.countItem(Items.OAK_PLANKS) != 12) return false;
                check(inv.countItem(Items.OAK_LOG) == 1, "Log cost");
                command.accept("craft Hermes crafting_table");
                step = Stage.TABLE;
            }
            case TABLE -> {
                if (inv.countItem(Items.CRAFTING_TABLE) != 1) return false;
                check(inv.countItem(Items.OAK_PLANKS) == 8, "Table cost");
                command.accept(linked ? "ask Hermes craft sticks" : "craft Hermes sticks");
                step = Stage.STICKS;
            }
            case STICKS -> {
                if (inv.countItem(Items.STICK) != 4) return false;
                check(inv.countItem(Items.OAK_PLANKS) == 6, "Stick cost");
                table = player.blockPosition().south(2);
                command.accept("place Hermes crafting_table " + xyz(table));
                step = Stage.PLACE;
            }
            case PLACE -> {
                if (!level.getBlockState(table).is(Blocks.CRAFTING_TABLE)) return false;
                check(inv.countItem(Items.CRAFTING_TABLE) == 0, "Table was not consumed");
                command.accept("craft Hermes wooden_pickaxe");
                step = Stage.PICK;
            }
            case PICK -> {
                if (inv.countItem(Items.WOODEN_PICKAXE) != 1 || player.containerMenu != player.inventoryMenu) return false;
                check(inv.countItem(Items.OAK_PLANKS) == 3 && inv.countItem(Items.STICK) == 2, "Pickaxe cost");
                stone = player.blockPosition().north(3);
                level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
                command.accept("mine Hermes " + xyz(stone));
                step = Stage.OCCUPIED;
            }
            case OCCUPIED -> {
                if (crossing == null) {
                    if (!player.isSwinging()) return false;
                    crossing = EntityTypes.COW.create(level, EntitySpawnReason.EVENT);
                    check(crossing != null, "No cow for the occupied stone test");
                    crossing.setNoAi(true);
                    crossing.snapTo(Vec3.atBottomCenterOf(stone.above()), 0, 0);
                    check(level.addFreshEntity(crossing), "Cow not loaded on stone");
                    crossingTick = ticks;
                }
                if (ticks - crossingTick < 35) return false;
                check(level.getBlockState(stone).is(Blocks.STONE) && inv.countItem(Items.COBBLESTONE) == 0
                        && !player.isSwinging(), "Mined an occupied block");
                crossing.discard();
                crossing = null;
                command.accept("mine Hermes " + xyz(stone));
                step = Stage.STONE;
            }
            case STONE -> {
                if (inv.countItem(Items.COBBLESTONE) != 1) return false;
                if (pickupTick == 0) pickupTick = ticks;
                if (ticks - pickupTick < 2) return false;
                pickupTick = 0;
                check(level.getBlockState(stone).isAir() && player.getMainHandItem().is(Items.WOODEN_PICKAXE)
                        && player.getMainHandItem().getDamageValue() == 1, "Stone mining did not consume durability");
                furnace = player.blockPosition().west(2);
                level.setBlockAndUpdate(furnace, Blocks.FURNACE.defaultBlockState());
                command.accept("smelt Hermes charcoal 1 " + xyz(furnace));
                step = Stage.SMELT;
            }
            case SMELT -> {
                if (inv.countItem(Items.CHARCOAL) != 1 || player.containerMenu != player.inventoryMenu) return false;
                check(inv.countItem(Items.OAK_LOG) == 0 && inv.countItem(Items.OAK_PLANKS) == 2, "Smelt cost");
                command.accept("craft Hermes torch");
                step = Stage.LIGHT;
            }
            case LIGHT -> {
                if (inv.countItem(Items.TORCH) != 4) return false;
                check(inv.countItem(Items.CHARCOAL) == 0 && inv.countItem(Items.STICK) == 1, "Torch cost");
                torch = player.blockPosition().east(2);
                command.accept("place Hermes torch " + xyz(torch));
                step = Stage.VERIFY;
            }
            case VERIFY -> {
                if (!level.getBlockState(torch).is(Blocks.TORCH)) return false;
                check(inv.countItem(Items.TORCH) == 3, "Torch count");
                chest = player.blockPosition().south(2);
                level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
                command.accept("deposit Hermes torch 2 " + xyz(chest));
                step = Stage.DEPOSIT;
            }
            case DEPOSIT -> {
                if (inv.countItem(Items.TORCH) != 1 || player.containerMenu != player.inventoryMenu) return false;
                command.accept("withdraw Hermes torch 2 " + xyz(chest));
                step = Stage.WITHDRAW;
            }
            case WITHDRAW -> {
                if (inv.countItem(Items.TORCH) != 3 || player.containerMenu != player.inventoryMenu) return false;
                wall = player.blockPosition().north(2);
                level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
                command.accept("place Hermes oak_planks " + xyz(wall.above(2)));
                step = Stage.JUMP;
            }
            case JUMP -> {
                if (!level.getBlockState(wall.above(2)).is(Blocks.OAK_PLANKS)) return false;
                check(inv.countItem(Items.OAK_PLANKS) == 1 && player.onGround(), "Jump placement cost");
                LoggerFactory.getLogger("olympus-test").info("SURVIVAL empty to lit torch, pickaxe and stone in {} ticks", ticks);
                return true;
            }
        }
        elapsed = 0;
        return false;
    }

    private static String xyz(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }
}
