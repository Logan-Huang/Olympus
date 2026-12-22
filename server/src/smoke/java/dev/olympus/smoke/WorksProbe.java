package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated lane beside a water source and a dry trench. No production item or terrain writes. */
final class WorksProbe {
    private enum Stage { EMPTY, ROAD, GARDEN, WALL, BENCH, LIGHTS, WORKSHOP, BRIDGE, CHECK, PORCH, OCCUPIED, REPLACE, REFUSAL, BALCONY }
    private Stage stage = Stage.EMPTY;
    private BlockPos origin;
    private Vec3 previous;
    private int ticks;
    private int total;
    private int settled;
    private boolean sawSupport;
    private boolean climbed;
    private boolean concurrent;

    private boolean finished(ServerPlayer actor, boolean placed) {
        if (!placed || !actor.onGround()) settled = 0;
        return placed && actor.onGround() && ++settled >= 4;
    }

    boolean tick(ServerPlayer actor, Consumer<String> command) {
        var second = actor.level().getServer().getPlayerList().getPlayerByName("AI.Atlas");
        if (second == null) return false;
        if (origin == null) {
            if (!actor.onGround()) return false;
            origin = actor.blockPosition();
            second.snapTo(Vec3.atBottomCenterOf(origin.north(6)),0,0);
            command.accept(order("road", 1, 4));
            return false;
        }
        var world = actor.level();
        var inventory = actor.getInventory();
        check(actor.isAlive() && actor.getHealth() == 20 && ++total < 2950, "Lost worker or timed out");
        if (previous != null) check(previous.distanceTo(actor.position()) < 0.55, "Unexpected displacement");
        previous = actor.position();
        if (++ticks == 350) command.accept("inspect Apollo");
        check(ticks < (stage == Stage.BALCONY ? 1000 : 400), "Stalled during " + stage + " at " + previous);
        switch (stage) {
            case EMPTY -> {
                if (ticks < 15) return false;
                check(world.getBlockState(cell(1).below()).is(Blocks.GRASS_BLOCK), "Used unavailable shovel");
                inventory.setItem(0, new ItemStack(Items.WOODEN_SHOVEL));
                inventory.setItem(1, new ItemStack(Items.STONE_HOE));
                inventory.setItem(2, new ItemStack(Items.WHEAT_SEEDS, 3));
                inventory.setItem(3, new ItemStack(Items.COBBLESTONE, 8));
                inventory.setItem(4, new ItemStack(Items.OAK_STAIRS, 2));
                inventory.setItem(5, new ItemStack(Items.SPRUCE_LOG, 2));
                inventory.setItem(6, new ItemStack(Items.TORCH, 2));
                inventory.setItem(7, new ItemStack(Items.CRAFTING_TABLE));
                inventory.setItem(8, new ItemStack(Items.CHEST));
                inventory.setItem(9, new ItemStack(Items.BIRCH_PLANKS, 4));
                second.getInventory().setItem(0, new ItemStack(Items.WOODEN_SHOVEL));
                var side = cell(1).north(6);
                command.accept("works Atlas road " + side.getX() + " " + side.getY() + " " + side.getZ() + " east 4");
                world.setBlockAndUpdate(cell(6).north().below(), Blocks.WATER.defaultBlockState());
                for (int i = 18; i <= 20; i++) {
                    for (int z = -1; z <= 1; z++) {
                        for (int y = 1; y <= 3; y++) {
                            world.setBlockAndUpdate(origin.offset(i, -y, z), Blocks.AIR.defaultBlockState());
                        }
                    }
                }
                command.accept(order("road", 1, 4));
                stage = Stage.ROAD;
            }
            case ROAD -> {
                int first = inventory.getItem(0).getDamageValue();
                int other = second.getInventory().getItem(0).getDamageValue();
                concurrent |= first > 0 && first < 4 && other > 0 && other < 4;
                if (other < 4) return false;
                if (!finished(actor, world.getBlockState(cell(4).below()).is(Blocks.DIRT_PATH))) return false;
                for (int i = 1; i <= 4; i++) check(world.getBlockState(cell(i).below()).is(Blocks.DIRT_PATH), "Missing path");
                check(inventory.getItem(0).getDamageValue() == 4, "Shovel durability");
                command.accept(order("garden", 5, 3));
                stage = Stage.GARDEN;
            }
            case GARDEN -> {
                check(concurrent && second.getInventory().getItem(0).getDamageValue() == 4
                        && world.getBlockState(cell(4).north(6).below()).is(Blocks.DIRT_PATH),"No simultaneous road work");
                if (ticks == 1) LoggerFactory.getLogger("olympus-test").info("event=district_parallel roads=2 workers=2");
                if (!finished(actor, world.getBlockState(cell(7)).is(Blocks.WHEAT))) return false;
                for (int i = 5; i <= 7; ++i) {
                    check(world.getBlockState(cell(i).below()).is(Blocks.FARMLAND)
                            && world.getBlockState(cell(i)).is(Blocks.WHEAT), "Missing farm row");
                }
                check(inventory.getItem(1).getDamageValue() == 3 && inventory.countItem(Items.WHEAT_SEEDS) == 0, "Farm cost");
                command.accept(order("wall", 8, 3));
                stage = Stage.WALL;
            }
            case WALL -> {
                if (!finished(actor, world.getBlockState(cell(10).above(2)).is(Blocks.COBBLESTONE))) return false;
                check(inventory.countItem(Items.COBBLESTONE) == 0 && world.getBlockState(cell(9).above(2)).isAir(), "Wall cost or crenels");
                command.accept(order("bench", 11, 2));
                stage = Stage.BENCH;
            }
            case BENCH -> {
                if (!finished(actor, world.getBlockState(cell(12)).is(Blocks.OAK_STAIRS))) return false;
                check(inventory.countItem(Items.OAK_STAIRS) == 0 && world.getBlockState(cell(11))
                        .getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.NORTH, "Bench cost or orientation");
                command.accept(order("lamps", 13, 1));
                stage = Stage.LIGHTS;
            }
            case LIGHTS -> {
                if (!finished(actor, world.getBlockState(cell(13).above(2)).is(Blocks.TORCH))) return false;
                check(inventory.countItem(Items.SPRUCE_LOG) == 0 && inventory.countItem(Items.TORCH) == 1, "Lamp cost");
                command.accept(order("workshop", 14, 3));
                stage = Stage.WORKSHOP;
            }
            case WORKSHOP -> {
                if (!finished(actor, world.getBlockState(cell(16)).is(Blocks.CHEST))) return false;
                check(world.getBlockState(cell(14)).is(Blocks.CRAFTING_TABLE)
                        && world.getBlockState(cell(15).above()).is(Blocks.TORCH), "Workshop incomplete");
                if (Boolean.getBoolean("olympus.test.district")) {
                    // Only Apollo may retry. Obscure the far bank until his first survey fails.
                    command.accept("stop Atlas");
                    world.setBlockAndUpdate(origin.east(21), Blocks.STONE.defaultBlockState());
                    dev.olympus.server.DistrictProbe.submit(actor,origin.east(17));
                } else command.accept(order("bridge", 18, 3));
                stage = Stage.BRIDGE;
            }
            case BRIDGE -> {
                if (Boolean.getBoolean("olympus.test.district") && world.getBlockState(origin.east(21)).is(Blocks.STONE)
                        && dev.olympus.server.DistrictProbe.bankRejected()) {
                    check(inventory.countItem(Items.BIRCH_PLANKS) == 3, "Spent boards on the rejected crossing");
                    world.setBlockAndUpdate(origin.east(21), Blocks.AIR.defaultBlockState());
                }
                if (actor.getBlockX() < origin.getX() + 21) return false;
                for (int i = 18; i <= 20; ++i) {
                    check(world.getBlockState(origin.east(i).below()).is(Blocks.BIRCH_PLANKS)
                            && world.getBlockState(origin.east(i).below(2)).isAir(), "Unsupported bridge test invalid");
                }
                check(inventory.countItem(Items.BIRCH_PLANKS) == 0, "Bridge cost");
                if (Boolean.getBoolean("olympus.test.district")) LoggerFactory.getLogger("Olympus").info("DISTRICT_WORKS spent=3 bridge=3");
                stage = Stage.CHECK;
            }
            case CHECK -> {
                if (ticks < 20) return false;
                check(actor.onGround() && !actor.isShiftKeyDown(), "Unsafe release");
                inventory.setItem(4, new ItemStack(Items.BIRCH_LOG, 4));
                inventory.setItem(5, new ItemStack(Items.OAK_PLANKS, 7));
                inventory.setItem(6, new ItemStack(Items.TORCH, 2));
                command.accept(order("porch", 22, 5));
                stage = Stage.PORCH;
            }
            case PORCH -> {
                if (!finished(actor, world.getBlockState(cell(26).above(2)).is(Blocks.OAK_PLANKS))) return false;
                for (int i = 22; i <= 26; ++i) check(world.getBlockState(cell(i).above(2)).is(Blocks.OAK_PLANKS), "Roof gap");
                check(world.getBlockState(cell(24)).isAir() && world.getBlockState(cell(24).above()).isAir(), "Blocked entry");
                check(world.getBlockState(cell(23).above()).is(Blocks.TORCH)
                        && world.getBlockState(cell(25).above()).is(Blocks.TORCH), "Missing entrance lights");
                check(inventory.countItem(Items.TORCH) + inventory.countItem(Items.BIRCH_LOG)
                        + inventory.countItem(Items.OAK_PLANKS) == 0, "Porch cost");
                inventory.setItem(4, new ItemStack(Items.BIRCH_LOG, 5));
                inventory.setItem(5, new ItemStack(Items.OAK_PLANKS, 15));
                inventory.setItem(6, new ItemStack(Items.OAK_FENCE, 11));
                inventory.setItem(7, new ItemStack(Items.LADDER, 2));
                inventory.setItem(8, new ItemStack(Items.DIRT));
                world.setBlockAndUpdate(cell(28).south(), Blocks.DIRT.defaultBlockState());
                command.accept(order("balcony", 28, 5));
                stage = Stage.OCCUPIED;
            }
            case OCCUPIED -> {
                if (ticks < 20) return false;
                check(world.getBlockState(cell(28).south()).is(Blocks.DIRT) && inventory.countItem(Items.BIRCH_LOG) == 5,
                        "Pre-existing support was accepted");
                world.setBlockAndUpdate(cell(28).south(), Blocks.AIR.defaultBlockState());
                command.accept(order("balcony", 28, 5));
                stage = Stage.REPLACE;
            }
            case REPLACE -> {
                var pier = cell(28).south();
                if (!world.getBlockState(pier.above()).is(Blocks.OAK_PLANKS)) return false;
                check(world.getBlockState(pier).is(Blocks.DIRT), "Temporary pier missing");
                // Swap in an identical state between agent ticks. Only the event history reveals the replacement.
                world.destroyBlock(pier, false);
                world.setBlockAndUpdate(pier, Blocks.DIRT.defaultBlockState());
                world.gameEvent(GameEvent.BLOCK_PLACE, pier, GameEvent.Context.of(Blocks.DIRT.defaultBlockState()));
                stage = Stage.REFUSAL;
            }
            case REFUSAL -> {
                if (ticks < 40) return false;
                check(world.getBlockState(cell(28).south()).is(Blocks.DIRT) && inventory.countItem(Items.DIRT) == 0,
                        "Replaced pier was mined");
                inventory.setItem(4, new ItemStack(Items.BIRCH_LOG, 5));
                inventory.setItem(5, new ItemStack(Items.OAK_PLANKS, 15));
                inventory.setItem(6, new ItemStack(Items.OAK_FENCE, 11));
                inventory.setItem(7, new ItemStack(Items.LADDER, 2));
                inventory.setItem(8, new ItemStack(Items.DIRT));
                var base = balcony(28);
                command.accept("works Apollo balcony " + base.getX() + " " + base.getY() + " " + base.getZ() + " east 5");
                stage = Stage.BALCONY;
            }
            case BALCONY -> {
                if (world.getBlockState(balcony(28).south()).is(Blocks.DIRT)
                        && inventory.countItem(Items.DIRT) == 0) sawSupport = true;
                if (actor.onClimbable() && actor.getY() > origin.getY() + 0.8) climbed = true;
                if (!finished(actor, actor.blockPosition().equals(balcony(30).south(2).above(2)))) return false;
                check(climbed && sawSupport && inventory.countItem(Items.DIRT) == 1
                        && world.getBlockState(balcony(28).south()).isAir(), "Ladder or scaffold cycle incomplete");
                for (int i = 28; i <= 32; ++i) {
                    for (int d = 0; d <= 2; ++d) {
                        var p = balcony(i).south(d);
                        boolean side = i == 28 || i == 32;
                        boolean entry = d == 2 && i == 30;
                        boolean rail = side || d != 1 && !entry;
                        var state = world.getBlockState(p);
                        check(side && d != 1 || entry ? state.is(Blocks.BIRCH_LOG)
                                && state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y : state.isAir(), "Wrong support");
                        check(world.getBlockState(p.above()).is(Blocks.OAK_PLANKS), "Balcony deck gap");
                        check(rail ? world.getBlockState(p.above(2)).is(Blocks.OAK_FENCE)
                                : world.getBlockState(p.above(2)).isAir(), "Balcony railing or passage");
                    }
                }
                for (int y = 0; y < 2; y++) {
                    var rung = world.getBlockState(balcony(30).south(3).above(y));
                    check(rung.is(Blocks.LADDER) && rung.getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.SOUTH,
                            "Ladder detached");
                }
                check(inventory.countItem(Items.OAK_FENCE) + inventory.countItem(Items.LADDER)
                        + inventory.countItem(Items.BIRCH_LOG) + inventory.countItem(Items.OAK_PLANKS) == 0, "Balcony cost");
                LoggerFactory.getLogger("olympus-test").info("event=works_verified modules=9 scaffold=true ladder=true ticks={} health={}", total, actor.getHealth());
                return true;
            }
        }
        settled = 0;
        ticks = 0;
        return false;
    }

    private BlockPos cell(int i) { return origin.offset(i, 0, -1); }
    private BlockPos balcony(int i) { return cell(i).south(5); }

    private String order(String kind, int offset, int length) {
        var pos = kind.equals("bridge") ? origin.east(offset) : cell(offset);
        return "works Apollo " + kind + " " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " east " + length;
    }
}
