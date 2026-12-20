package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/** A lower branch is hidden by the two-high rim of an isolated crown. */
public final class CanopyRouteProbe {
    private BlockPos base, pocket, ledge;
    private boolean leaving, centered;
    private Claims claims;
    private Walk order;
    private int tick;
    private boolean stepped, landed;

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    public boolean tick(ServerPlayer actor, BlockPos home) {
        var p = (EntityPlayerMPFake) actor;
        var level = p.level();
        if (++tick == 1) {
            // This phase reserves a horizontal protection plane at Y -55
            // within 64 blocks of spawn. Place the crown clear of that region.
            base = home.east(89);
            var leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
            var placed = leaf.setValue(BlockStateProperties.PERSISTENT, true);
            for (int y = 0; y <= 6; y++) {
                level.setBlockAndUpdate(base.west().above(y), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(base.south(2).west().above(y), Blocks.OAK_LOG.defaultBlockState());
            }
            level.setBlockAndUpdate(base.above(6), leaf);
            for (int y = 5; y <= 8; y++) {
                level.setBlockAndUpdate(base.south().above(y), leaf);
                for (var wall : new BlockPos[]{base.west(), base.east(), base.north()})
                    level.setBlockAndUpdate(wall.above(y), placed);
            }
            level.setBlockAndUpdate(base.south(2).above(2), leaf);
            p.snapTo(Vec3.atBottomCenterOf(base.above(7)), 0, 0);
            p.connection.resetPosition();
            claims = new Claims(new ProjectJournal(Path.of("crown", "project.json")));
            order = new Walk(base.south(6), 1).timberTrip(p.blockPosition(), claims);
        }
        if (tick < 10) return false;
        if (ledge != null) return ledgeExit(p);
        if (pocket != null) return sideExit(p);
        check(tick < 480 && p.getHealth() == p.getMaxHealth(), "Unsafe crown descent at " + p.position());
        var state = order.tick(p);
        stepped |= p.onGround() && p.blockPosition().equals(base.south().above(6));
        landed |= p.onGround() && p.blockPosition().equals(base.south(2).above(3));
        check(state != Skill.Outcome.FAILED, "Crown descent failed at " + p.position() + " " + order.detail());
        if (state != Skill.Outcome.SUCCESS) return false;
        order.stop(p);
        check(stepped && landed && order.openedCrown(), "Skipped a safe landing");
        for (int y = 5; y <= 8; y++) {
            for (var wall : new BlockPos[]{base.west(), base.east(), base.north()})
                check(level.getBlockState(wall.above(y)).is(Blocks.OAK_LEAVES), "Cut a persistent leaf");
        }
        check(level.getBlockState(base.above(6)).is(Blocks.OAK_LEAVES)
                && level.getBlockState(base.south().above(5)).is(Blocks.OAK_LEAVES)
                && level.getBlockState(base.south(2).above(2)).is(Blocks.OAK_LEAVES), "Cut a support");
        LoggerFactory.getLogger("olympus-test").info("CROWN_ROUTE naturalCuts=3 safeLandings=3 ticks={}", tick);
        // At ground level a new harvest report can lie past a two-high hedge.
        // Keep the real landing from the previous walk. Only the south wall is natural.
        pocket = p.blockPosition().immutable();
        order = new Walk(pocket, .18);
        return false;
    }

    private void enclosure(EntityPlayerMPFake p) {
        var level = p.level();
        var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        for (int y = 0; y < 2; y++) {
            for (var wall : new BlockPos[]{pocket.west(), pocket.east(), pocket.north()})
                level.setBlockAndUpdate(wall.above(y), leaves.setValue(BlockStateProperties.PERSISTENT, true));
            level.setBlockAndUpdate(pocket.south().east().above(y), Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(pocket.south().above(y), leaves);
        }
        order = new Walk(pocket.south(12), 1).timberTrip(pocket, claims);
    }

    private boolean sideExit(EntityPlayerMPFake p) {
        check(tick < 720 && p.getHealth() == p.getMaxHealth(), "Hedge exit stalled at " + p.position());
        var result = order.tick(p);
        check(result != Skill.Outcome.FAILED, "Hedge exit failed at " + p.position() + " " + order.detail());
        if (result == Skill.Outcome.RUNNING) return false;
        order.stop(p);
        if (!centered) {
            centered = true;
            enclosure(p);
            return false;
        }
        check(order.openedCrown() && p.blockPosition().closerThan(pocket.south(12), 2), "Missed timber report");
        for (int y = 0; y < 2; y++) {
            check(p.level().getBlockState(pocket.south().above(y)).isAir(), "Didn't clear natural hedge");
            for (var wall : new BlockPos[]{pocket.west(), pocket.east(), pocket.north()})
                check(p.level().getBlockState(wall.above(y)).is(Blocks.OAK_LEAVES), "Damaged planted hedge");
        }
        LoggerFactory.getLogger("olympus-test").info("TIMBER_ROUTE naturalCuts=2 reportReached=true ticks={}", tick);
        ledge = p.blockPosition().south(4).above(4);
        for (int i = 0; i < 4; i++)
            p.level().setBlockAndUpdate(ledge.north(i).below(i + 1), Blocks.GRASS_BLOCK.defaultBlockState());
        order = new Walk(ledge, .18).surfaceTrip(p.blockPosition());
        return false;
    }

    private boolean ledgeExit(EntityPlayerMPFake p) {
        check(tick < 1100 && p.getHealth() >= 19, "Ledge exit stalled at " + p.position());
        var state = order.tick(p);
        check(state != Skill.Outcome.FAILED, "Ledge crossing failed at " + p.position() + " " + order.detail());
        if (state == Skill.Outcome.RUNNING) return false;
        order.stop(p);
        if (!leaving) {
            p.getInventory().clearContent(); // Remove incidental saplings from the previous canopy fixture.
            check(p.blockPosition().equals(ledge) && p.getInventory().isEmpty(), "Must start shelf empty handed");
            // One dry exit and two steep banks, as witnessed beside the settlement.
            for (int i = -1; i <= 2; i++) {
                if (i < 2) p.level().setBlockAndUpdate(ledge.north().above(i), Blocks.STONE.defaultBlockState());
                p.level().setBlockAndUpdate(ledge.east().above(i), Blocks.STONE.defaultBlockState());
                p.level().setBlockAndUpdate(ledge.west().above(i), Blocks.STONE.defaultBlockState());
            }
            leaving = true;
            order = new Walk(ledge.south(14).below(4), 1).surfaceTrip(ledge);
            return false;
        }
        check(p.blockPosition().distSqr(ledge.south(14).below(4)) < 4, "Didn't resume work after leaving ledge");
        LoggerFactory.getLogger("olympus-test").info("LEDGE_ROUTE health={} ticks={}", p.getHealth(), tick);
        return true;
    }
}
