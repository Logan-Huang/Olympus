package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated fixture only. An unguided miner must spend real fuel, wear the result and return with a drop. */
final class ExpeditionProbe {
    private int ticks;
    private BlockPos entrance;
    private boolean smelted;
    private boolean made;
    private boolean sawDeadEnd;
    private int deadEndVisits;
    private int availableStone = -1;
    private boolean entered;
    private boolean collected;
    private boolean returned;
    private final boolean split = Boolean.getBoolean("olympus.test.splitStair");
    private final dev.olympus.server.MineReturnProbe mineReturn = new dev.olympus.server.MineReturnProbe();
    private boolean displaced;
    private boolean climbed;
    private boolean reused;
    private BlockPos tree;

    boolean tick(MinecraftServer server, Consumer<String> command, int phase) {
        var player = server.getPlayerList().getPlayerByName("AI.Hades");
        if (split && player != null && !mineReturn.tick(player)) return false;
        if (player == null || ticks == 0 && !player.onGround()) return false;
        var inv = player.getInventory();
        var level = player.level();
        boolean byHand = Boolean.getBoolean("olympus.test.escapeByHand");
        if (byHand || Boolean.getBoolean("olympus.test.escapeMine")) {
            int oldSteps = byHand ? 72 : 40;
            if (++ticks == 1) {
                check(phase == 63 && inv.isEmpty(), "Invalid escape fixture");
                server.tickRateManager().setTickRate(100);
                entrance = new BlockPos(-36, -14, player.getBlockZ());
                for (int x = -2; x <= 80; x++) for (int z = -2; z <= 2; z++) {
                    for (int y = -1; y < 78; y++) {
                        if (x >= 0 && x <= oldSteps && z == 0 && y >= x && y < x + (x == 0 ? 2 : 3)) continue;
                        level.setBlockAndUpdate(entrance.offset(x, y, z), Blocks.STONE.defaultBlockState());
                    }
                }
                player.snapTo(Vec3.atBottomCenterOf(entrance));
                player.connection.resetPosition();
                if (byHand) {
                    level.setBlockAndUpdate(entrance.above(2), Blocks.DEEPSLATE.defaultBlockState());
                } else {
                    var iron = new ItemStack(Items.IRON_PICKAXE);
                    iron.setDamageValue(iron.getMaxDamage() - 95);
                    inv.setItem(0, iron);
                    inv.setItem(1, new ItemStack(Items.WOODEN_PICKAXE));
                }
                inv.setItem(2, new ItemStack(Items.COBBLESTONE, 10));
                inv.setItem(3, new ItemStack(Items.CRAFTING_TABLE));
                inv.setItem(4, new ItemStack(Items.DIAMOND));
                command.accept("mode Hades civilization");
            }
            check(ticks < 8200, "Stranded miner did not surface at " + player.blockPosition());
            if (ticks % 500 == 0) command.accept("inspect Hades");
            if (!player.onGround()) return false;
            if (player.blockPosition().equals(entrance.offset(oldSteps, oldSteps, 0))) reused = true;
            if (byHand) {
                if (ticks < 300) check(level.getBlockState(entrance.above(2)).is(Blocks.DEEPSLATE), "Skipped mining time");
                check(inv.countItem(Items.COBBLESTONE) == 10 && inv.countItem(Items.COBBLED_DEEPSLATE) == 0,
                        "Bare hands should not recover stone");
            }
            if (player.getBlockY() < 64) return false;
            check(reused && inv.countItem(Items.DIAMOND) == 1 && inv.countItem(Items.CRAFTING_TABLE) == 1,
                    "Missed old stair or lost supplies");
            if (!byHand) check(inv.countItem(Items.IRON_PICKAXE) == 0 && inv.getNonEquipmentItems().stream().anyMatch(s ->
                    s.is(Items.WOODEN_PICKAXE) && s.getDamageValue() > 0), "Did not pay for rock cuts");
            for (int x = 1; x <= 78; x++) {
                check(level.getBlockState(entrance.offset(x, x - 1, 0)).is(Blocks.STONE), "Removed stair support");
                check(level.getBlockState(entrance.offset(x, x, 0)).isAir(), "Missed stair");
            }
            LoggerFactory.getLogger("olympus-test").info("MINER_RETURN height=78 reused={} byHand={} diamond=1 ticks={}", oldSteps, byHand, ticks);
            return true;
        }
        if (++ticks == 1) {
            check(phase == 63 && inv.isEmpty(), "Invalid expedition fixture");
            server.tickRateManager().setTickRate(75);
            // Keep the repair anchor at Y -55 outside the separate protected-area fixture.
            entrance = new BlockPos(72, -53, player.getBlockZ());
            for (var p : BlockPos.betweenClosed(entrance.offset(-2, -1, -2), entrance.offset(7, -1, 10)))
                level.setBlockAndUpdate(p, Blocks.DEEPSLATE.defaultBlockState());
            level.setBlockAndUpdate(entrance.south(2).below(2), Blocks.DEEPSLATE.defaultBlockState());
            level.setBlockAndUpdate(entrance.west(), Blocks.CRAFTING_TABLE.defaultBlockState());
            level.setBlockAndUpdate(entrance.north(), Blocks.FURNACE.defaultBlockState());
            // The miner starts east. A repeated six-step backtrack used to send him down this corridor forever.
            for (int y = 0; y < 2; y++) {
                for (int x = 1; x <= 5; x++) {
                    level.setBlockAndUpdate(entrance.east(x).above(y).north(), Blocks.BEDROCK.defaultBlockState());
                    level.setBlockAndUpdate(entrance.east(x).above(y).south(), Blocks.BEDROCK.defaultBlockState());
                }
                level.setBlockAndUpdate(entrance.east(6).above(y), Blocks.BEDROCK.defaultBlockState());
                level.setBlockAndUpdate(entrance.south().above(y), Blocks.DEEPSLATE.defaultBlockState());
            }
            for (int i = 2; i <= 8; i++)
                level.setBlockAndUpdate(entrance.south(i), Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState());
            player.snapTo(Vec3.atBottomCenterOf(entrance));
            player.connection.resetPosition();
            inv.setItem(0, new ItemStack(Items.IRON_PICKAXE));
            inv.setItem(1, new ItemStack(Items.RAW_IRON, 4));
            inv.setItem(2, new ItemStack(Items.COAL));
            inv.setItem(3, new ItemStack(Items.STICK, 2));
            command.accept("mode Hades civilization");
        }
        check(ticks < 3400, "Expedition timed out near " + player.blockPosition());
        if (ticks % 300 == 0) command.accept("inspect Hades");
        if (tree != null) {
            check(player.getBlockZ() < entrance.getZ() + 2 && player.getBlockY() >= entrance.getY(),
                    "Miner started the next trip before resupplying");
            if (inv.countItem(Items.STICK) < 4) return false;
            int stock = inv.countItem(Items.OAK_LOG) * 4 + inv.countItem(Items.OAK_PLANKS);
            check(stock == 14 && inv.countItem(Items.STICK) == 4, "Unpaid timber or handles");
            for (int i = 0; i < 4; i++) check(level.getBlockState(tree.above(i)).isAir(), "Unfinished resupply tree");
            check(level.getBlockState(entrance.west()).is(Blocks.CRAFTING_TABLE)
                    && inv.countItem(Items.CRAFTING_TABLE) == 0, "Took the fixed bench");
            LoggerFactory.getLogger("olympus-test").info("RESUPPLY logs=4 handles=4 boards={} ticks={}", stock, ticks);
            return true;
        }
        smelted |= inv.countItem(Items.IRON_INGOT) == 4;
        made |= inv.countItem(Items.IRON_BOOTS) == 1;
        if (player.blockPosition().equals(entrance.east(5))) sawDeadEnd = true;
        if (sawDeadEnd && player.blockPosition().equals(entrance)) {
            check(++deadEndVisits == 1, "Repeated the exhausted corridor");
            sawDeadEnd = false;
        }
        if (!level.getBlockState(entrance.south()).isAir()) return false;
        check(deadEndVisits == 1, "Did not explore and return from the failed approach");
        if (!returned) check(smelted && made && player.getItemBySlot(EquipmentSlot.FEET).is(Items.IRON_BOOTS),
                "Started mining without making and equipping armor");
        check(inv.countItem(Items.RAW_IRON) + inv.countItem(Items.IRON_INGOT) + inv.countItem(Items.COAL) == 0,
                "Expected exact fuel and iron consumption");
        entered |= player.getBlockZ() > entrance.getZ();
        collected |= inv.countItem(Items.DIAMOND) == 7;
        var stair = entrance.south(5).below();
        if (split && collected && !displaced && player.blockPosition().equals(entrance.south(4))) {
            // Simulate a setback on the return. The next recorded landing is two
            // blocks up and two forward. The middle stair and one other tread are gone.
            displaced = true;
            for (int i = 5; i <= 6; i++) {
                var gap = entrance.south(i);
                level.setBlockAndUpdate(gap.below(), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(gap.below(2), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(gap.below(3), Blocks.DEEPSLATE.defaultBlockState());
                level.setBlockAndUpdate(gap.above(i == 5 ? 2 : 1), Blocks.DEEPSLATE.defaultBlockState());
            }
            player.snapTo(Vec3.atBottomCenterOf(entrance.south(6).below(2)));
            player.connection.resetPosition();
        }
        climbed |= displaced && player.onGround() && player.blockPosition().equals(stair);
        var tread = entrance.south(2).below();
        if (availableStone < 0 && player.getBlockZ() >= entrance.getZ() + 5) {
            // Simulate a lost tread behind the miner. Supply no replacement blocks.
            availableStone = inv.countItem(Items.COBBLED_DEEPSLATE);
            check(availableStone > 0 && level.getBlockState(tread).is(Blocks.DEEPSLATE), "No mined repair material");
            level.setBlockAndUpdate(tread, Blocks.AIR.defaultBlockState());
        }
        returned |= entered && collected && player.onGround() && entrance.equals(player.blockPosition());
        if (!player.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS)) return false;
        check(returned && inv.countItem(Items.DIAMOND_PICKAXE) == 1 && inv.countItem(Items.IRON_BOOTS) == 1
                && inv.countItem(Items.DIAMOND) == 0 && inv.countItem(Items.STICK) == 0, "Diamond kit debit or swap failed");
        check(availableStone > 0 && level.getBlockState(tread).is(Blocks.COBBLED_DEEPSLATE)
                && inv.countItem(Items.COBBLED_DEEPSLATE) == availableStone - (split ? 2 : 1), "Unpaid or missing return repair");
        if (split) check(displaced && climbed && level.getBlockState(stair.below()).is(Blocks.COBBLED_DEEPSLATE),
                "Skipped or failed to repair the intermediate stair");
        for (int i = 2; i <= 8; i++)
            check(level.getBlockState(entrance.south(i)).isAir(), "Unverified ore or pickup");
        check(inv.getNonEquipmentItems().stream().anyMatch(stack -> stack.is(Items.IRON_PICKAXE)
                && stack.getDamageValue() >= 9), "Unpaid pickaxe wear");
        LoggerFactory.getLogger("olympus-test").info(
                "EXPEDITION deadEndVisits=1 iron=4 coal=1 collected=7 repaired={} returned=true ironBoots=packed diamondBoots=worn diamondPick=1 ticks={}", split ? 2 : 1, ticks);
        // No loose timber or sticks remain. Present a harvestable tree by the entrance.
        // The next trip must begin with actual replenishment, even after spending all gems.
        tree = entrance.east(2);
        for (int i = 0; i < 4; i++) level.setBlockAndUpdate(tree.above(i), Blocks.OAK_LOG.defaultBlockState());
        for (var leaf : new BlockPos[]{tree.above(4), tree.above(3).west(), tree.above(3).north(), tree.above(3).south()})
            level.setBlockAndUpdate(leaf, Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE, 1));
        return false;
    }
}
