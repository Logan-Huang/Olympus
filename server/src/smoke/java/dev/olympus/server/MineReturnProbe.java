package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Phase 63, disposable world only. Reproduce the stair, offset and backpack of a returning miner. */
public final class MineReturnProbe {
    private int ticks;
    private BlockPos start;
    private Walk climb;
    private boolean done;

    public boolean tick(ServerPlayer actor) {
        if (done) return true;
        var p = (EntityPlayerMPFake) actor;
        if (ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        var inv = p.getInventory();
        check(++ticks < 90 && p.isAlive(), "Stalled on the first mine tread at " + p.position());
        if (ticks == 1) {
            check(inv.isEmpty(), "Unexpected starting inventory");
            start = new BlockPos(23, -13, p.getBlockZ());
            for (int i = -1; i <= 2; i++) {
                var foot = start.north(i).above(i);
                level.setBlockAndUpdate(foot.below(), Blocks.DEEPSLATE.defaultBlockState());
                for (int h = 0; h <= 3; h++) {
                    level.setBlockAndUpdate(foot.above(h).east(), Blocks.DEEPSLATE.defaultBlockState());
                    level.setBlockAndUpdate(foot.above(h).west(), Blocks.DEEPSLATE.defaultBlockState());
                }
            }
            for (int slot = 0; slot < 36; slot++) inv.setItem(slot, new ItemStack(Items.COBBLED_DEEPSLATE));
            p.snapTo(Vec3.atBottomCenterOf(start).add(-0.000000123, 0, -0.039877028), 180, 0);
            p.connection.resetPosition();
        }
        if (ticks < 14) return false;
        var landing = start.north().above();
        if (ticks == 14) {
            check(p.onGround() && p.blockPosition().equals(start), "Missed start of stair");
            var cell = new NavigationRoute.Cell(start.getX(), start.getZ());
            var head = start.above(2);
            var lichen = Blocks.GLOW_LICHEN.defaultBlockState().setValue(BlockStateProperties.EAST, true);
            for (var blocked : java.util.List.of(Blocks.DEEPSLATE.defaultBlockState(), Blocks.COBWEB.defaultBlockState(),
                    Blocks.MAGMA_BLOCK.defaultBlockState(), lichen.setValue(BlockStateProperties.WATERLOGGED, true))) {
                level.setBlock(head, blocked, Block.UPDATE_CLIENTS);
                check(!new NavigationTerrain(p, false, true).at(cell).jumpClear(), "Unsafe clearance through " + blocked);
            }
            for (var clear : java.util.List.of(Blocks.SCULK_VEIN.defaultBlockState().setValue(BlockStateProperties.EAST, true),
                    Blocks.WALL_TORCH.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST), lichen)) {
                level.setBlock(head, clear, Block.UPDATE_CLIENTS);
                check(!new NavigationTerrain(p).at(cell).jumpClear(), "Changed builder's survey");
                check(new NavigationTerrain(p, false, true).at(cell).jumpClear(), "False clearance veto from " + clear);
            }
            level.setBlock(start.above(3), Blocks.SCULK_VEIN.defaultBlockState()
                    .setValue(BlockStateProperties.EAST, true), Block.UPDATE_CLIENTS);
            for (var pos : java.util.List.of(head, start.above(3))) {
                var ray = Sight.ray(p, Vec3.atCenterOf(pos), 4, ClipContext.Fluid.ANY);
                check(ray != null && ray.getType() == HitResult.Type.MISS, "Expected an empty center line");
            }
            climb = new Walk(landing, 0.41, true);
        }
        var outcome = Solo.tick(climb, p);
        if (outcome == Skill.Outcome.RUNNING) return false;
        climb.stop(p);
        check(outcome == Skill.Outcome.SUCCESS && p.onGround() && p.blockPosition().equals(landing),
                "Did not climb: " + climb.detail());
        check(p.getHealth() == p.getMaxHealth() && inv.getFreeSlot() < 0 && inv.countItem(Items.COBBLED_DEEPSLATE) == 36
                && level.getBlockState(start.above(2)).is(Blocks.GLOW_LICHEN)
                && level.getBlockState(start.above(3)).is(Blocks.SCULK_VEIN), "Changed the wall, health or pack");
        Olympus.LOG.info("MINE_STEP centerRays=clear/clear climbed=true fullPack=true unsafeRefused=4 ticks={}", ticks);
        inv.clearContent();
        done = true;
        return true;
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
