package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** Fixture provides a bank, seven seeds and one tree. Only phase 30 advances crop age. */
final class GardenProbe {
    private int ticks;
    private BlockPos start;
    private final Set<BlockPos> planted = new HashSet<>();
    private boolean grown;
    private boolean harvested;
    private int breadTicks;
    private boolean cut;
    private int held;
    private int dressed;
    private int prevMeal;

    boolean tick(MinecraftServer server, Consumer<String> command, int phase) {
        boolean forage = phase == 49 && Boolean.getBoolean("olympus.test.forageGarden");
        boolean bone = !forage && phase == 49 && Boolean.getBoolean("olympus.test.boneGarden");
        boolean woodland = phase == 49 && Boolean.getBoolean("olympus.test.woodlandGarden");
        boolean dry = phase == 37;
        boolean hold = dry || phase == 49 && !bone;
        var p = server.getPlayerList().getPlayerByName("AI.Demeter");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        var inv = p.getInventory();
        if (++ticks == 1) {
            check(inv.isEmpty(), "Unexpected starting stock");
            server.tickRateManager().setTickRate(75);
            start = p.blockPosition();
            if (!dry) level.setBlockAndUpdate(start.north(3).below(), Blocks.WATER.defaultBlockState());
            if (forage) {
                inv.setItem(0, new ItemStack(Items.BIRCH_LOG, 2));
                level.setBlockAndUpdate(start.east(9).south(3), Blocks.SHORT_GRASS.defaultBlockState());
            } else {
                inv.setItem(0, new ItemStack(Items.WHEAT_SEEDS, woodland || dry || !hold ? 7 : 1));
                if (phase == 30) {
                    var tree = start.east(4);
                    for (int i = 0; i < 4; i++) level.setBlockAndUpdate(tree.above(i), Blocks.OAK_LOG.defaultBlockState());
                    level.setBlockAndUpdate(tree.above(4), Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
                } else {
                    inv.setItem(1, new ItemStack(Items.WOODEN_HOE));
                    inv.setItem(2, new ItemStack(Items.WOODEN_SHOVEL));
                    inv.setItem(3, new ItemStack(Items.CRAFTING_TABLE));
                    inv.setItem(4, new ItemStack(Items.OAK_SLAB, 6));
                    if (bone) inv.setItem(5, new ItemStack(Items.BONE, 6));
                }
                if (woodland) {
                    for (var tile : BlockPos.betweenClosed(start.offset(-7, -1, -7), start.offset(7, -1, 7)))
                        if (!level.getBlockState(tile).is(Blocks.WATER)) level.setBlockAndUpdate(tile, Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(start.east(2), Blocks.GRASS_BLOCK.defaultBlockState());
                    level.setBlockAndUpdate(start.east(2).above(), Blocks.LEAF_LITTER.defaultBlockState());
                }
            }
            command.accept("mode Demeter civilization");
        }
        if (ticks % 200 == 0) command.accept("inspect Demeter");
        if (forage && !cut) {
            var clump = start.east(9).south(3);
            if (level.getBlockState(clump).isAir()) {
                check(p.blockPosition().distSqr(start) >= 25, "Did not approach the tuft");
                var drops = level.getEntities(p, new net.minecraft.world.phys.AABB(clump).inflate(2),
                        e -> e instanceof net.minecraft.world.entity.item.ItemEntity i && i.getItem().is(Items.WHEAT_SEEDS));
                if (drops.isEmpty() && inv.countItem(Items.WHEAT_SEEDS) == 0) {
                    var at = net.minecraft.world.phys.Vec3.atBottomCenterOf(clump);
                    var drop = new net.minecraft.world.entity.item.ItemEntity(level, at.x, at.y + .1, at.z,
                            new ItemStack(Items.WHEAT_SEEDS));
                    drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                    level.addFreshEntity(drop);
                }
                cut = true;
            }
        }
        if (hold) {
            int expected = dry || woodland ? 7 : 1;
            check(ticks < 2000, "Missing seed pickup");
            if (forage && held == 0 && (!cut || inv.countItem(Items.WHEAT_SEEDS) == 0)) return false;
            check(inv.countItem(Items.WHEAT_SEEDS) == expected, "Spent seed outside a farm");
            if (!forage) {
                check(inv.getItem(1).is(Items.WOODEN_HOE) && inv.getItem(1).getDamageValue() == 0,
                        "Spent hoe durability outside a farm");
                check(inv.getItem(2).getDamageValue() == 0 && inv.countItem(Items.OAK_SLAB) == 6, "Started an invalid farm");
            }
            if (++held < 420) return false;
            for (var pos : BlockPos.betweenClosed(start.offset(-12, -1, -12), start.offset(12, 1, 12))) {
                var state = level.getBlockState(pos);
                check(!state.is(Blocks.WHEAT) && !state.is(Blocks.FARMLAND) && !state.is(Blocks.DIRT_PATH), "Stray garden tile");
            }
            org.slf4j.LoggerFactory.getLogger("olympus-test").info(
                    "GARDEN_HELD seeds={} tilled=0 dry={} woodland={} recovered={} ticks={}", expected, dry, woodland, cut, ticks);
            return true;
        }
        if (!grown && ticks % 2 == 0) {
            for (var pos : BlockPos.betweenClosed(start.offset(-9, 0, -9), start.offset(9, 0, 9)))
                if (level.getBlockState(pos).is(Blocks.WHEAT)) planted.add(pos.immutable());
            if (planted.size() == 6) {
                check(inv.countItem(Items.WHEAT_SEEDS) == 1, "Expected one seed in reserve");
                check(level.getBlockState(start.north(3).below()).is(Blocks.WATER), "Lost irrigation");
                boolean matched = false;
                for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var center = start.north(3).relative(dir, 3);
                    if (!level.getBlockState(center.below()).is(Blocks.DIRT_PATH)) continue;
                    boolean correct = true;
                    for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                        var foot = center.relative(dir, z).relative(dir.getClockWise(), x);
                        if (Math.abs(x) == 2) {
                            if (z % 2 == 0) correct &= level.getBlockState(foot).is(Blocks.OAK_SLAB);
                            else correct &= level.getBlockState(foot.below()).is(Blocks.GRASS_BLOCK);
                        } else if (x == 0 || Math.abs(z) == 2) correct &= level.getBlockState(foot.below()).is(Blocks.DIRT_PATH);
                        else correct &= planted.contains(foot) && level.getBlockState(foot.below()).is(Blocks.FARMLAND);
                    }
                    matched |= correct;
                }
                check(matched, "Missing beds, paths or matching slab trim");
                if (!bone) {
                    var wheat = (CropBlock) Blocks.WHEAT;
                    for (var pos : planted) level.setBlockAndUpdate(pos, wheat.getStateForAge(wheat.getMaxAge()));
                }
                grown = true;
            }
        }
        int meal = inv.countItem(Items.BONE_MEAL);
        if (p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty() && meal < prevMeal)
            dressed += prevMeal - meal;
        prevMeal = meal;
        harvested |= inv.countItem(Items.WHEAT) >= 3;
        check(ticks < 4800, "No bread, planted=" + planted.size() + " wheat=" + inv.countItem(Items.WHEAT));
        if (inv.countItem(Items.BREAD) == 0 || inv.countItem(Items.CRAFTING_TABLE) == 0) return false;
        check(inv.countItem(Items.CRAFTING_TABLE) == 1, "Duplicate workbench");
        check(grown && harvested && inv.countItem(Items.WOODEN_HOE) == 1, "Missing prerequisites");
        check(planted.stream().allMatch(pos -> level.getBlockState(pos).is(Blocks.WHEAT)), "Missing replant");
        if (++breadTicks < 10) return false;
        if (bone) check(dressed > 0 && dressed + meal == 3 * (6 - inv.countItem(Items.BONE)), "Bone meal accounting");
        org.slf4j.LoggerFactory.getLogger("olympus-test").info(
                "GARDEN rows=2 wheat=6 paths=9 slabs=6 reserve=1 bread=1 bone_meal={} ticks={}", dressed, ticks);
        return true;
    }
}
