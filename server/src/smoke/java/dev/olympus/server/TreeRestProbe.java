package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Phase 264. Someone up in a spruce cuts its trunk to get down. The limbs left hanging go on their own list of
 * unfinished trees and come down next. A beam and a neighbour's trunk against the same tree stay.
 *
 * <p>Before that, somebody who stands on the bare end of an oak's trunk in the middle of its crown has to get down too,
 * and somebody on a post with boards against it, under the same kind of leaves, has to leave the post alone.
 */
public final class TreeRestProbe {
    private static final int CROWN = 16;
    private final List<BlockPos> limbs = new ArrayList<>(), kept = new ArrayList<>();
    private Claims claims;
    private BlockPos root;
    private TreeDescent descent;
    private Gather rest;
    private int ticks, trunk;
    private BlockPos oak, post;
    private int stage, since;

    public boolean tick(MinecraftServer server) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Atlas");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        if (stage < 2) return ends(server, p);
        if (++ticks == 1) {
            root = p.blockPosition().south(4).immutable();
            for (int y = 0; y <= CROWN + 2; y++) log(p, root.above(y), Direction.Axis.Y);
            for (var limb : List.of(root.offset(1, 9, 0), root.offset(2, 10, 0), root.offset(-1, 12, 0), root.offset(-2, 13, 0), root.offset(-2, 14, 0))) {
                log(p, limb, Direction.Axis.Y);
                limbs.add(limb);
            }
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) leaf(p, root.offset(x, CROWN, z));
            for (var side : Direction.Plane.HORIZONTAL) leaf(p, root.offset(2, 10, 0).relative(side));
            // A beam with boards on it, and a trunk of its own that reaches up beside this one.
            var beam = root.offset(0, 7, 1);
            log(p, beam, Direction.Axis.Z);
            level.setBlockAndUpdate(beam.south(), Blocks.OAK_PLANKS.defaultBlockState());
            kept.add(beam);
            for (int y = 0; y <= 6; y++) {
                log(p, root.offset(1, y, 1), Direction.Axis.Y);
                kept.add(root.offset(1, y, 1));
            }
            claims = new Claims(new ProjectJournal(Path.of("treerest", "project.json")));
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.IRON_AXE));
            p.getInventory().add(new ItemStack(Items.BREAD, 8));
            p.snapTo(Vec3.atBottomCenterOf(root.offset(1, CROWN + 1, 0)), 0, 0);
            p.connection.resetPosition();
            descent = new TreeDescent(claims);
            return false;
        }
        check(ticks < 6000 && p.isAlive() && p.getHealth() >= 17, "Unsafe or timed out at " + p.position().subtract(Vec3.atBottomCenterOf(root)));
        if (ticks < 10) return false;
        if (descent != null) {
            var result = descent.tick(p);
            if (result == Skill.Outcome.RUNNING) return false;
            descent.stop(p);
            check(result == Skill.Outcome.SUCCESS && p.getBlockY() <= root.getY() + 1, "Still up there: " + descent.detail());
            descent = null;
            for (int y = 0; y <= CROWN + 2; y++) if (!level.getBlockState(root.above(y)).is(Blocks.SPRUCE_LOG)) trunk++;
            check(trunk >= CROWN - 2, "Came down some other way, trunk=" + trunk);
            LoggerFactory.getLogger("olympus-test").info("TREE_REST_DOWN trunk={} hanging={} ticks={}", trunk, standing(p, limbs), ticks);
            return false;
        }
        if (rest == null) {
            rest = claims.treetops.resume(p, claims);
            check(rest != null || ticks < 5000, "Forgot the tree, hanging=" + standing(p, limbs));
            return false;
        }
        var result = rest.tick(p);
        if (ticks % 100 == 0) LoggerFactory.getLogger("olympus-test").info("TREE_REST tick={} at={} work={} hanging={}", ticks,
                p.blockPosition().subtract(root).toShortString(), rest.detail(), standing(p, limbs));
        if (result == Skill.Outcome.RUNNING) return false;
        rest.stop(p);
        if (standing(p, limbs) > 0 && ticks < 5000) {
            LoggerFactory.getLogger("olympus-test").info("TREE_REST_AGAIN result={} work={} hanging={}", result, rest.detail(), standing(p, limbs));
            rest = null;
            return false;
        }
        check(standing(p, limbs) == 0, "Left " + standing(p, limbs) + " logs hanging: " + rest.detail());
        check(standing(p, kept) == kept.size(), "Cut a beam or a neighbour's trunk");
        LoggerFactory.getLogger("olympus-test").info("TREE_REST_OK trunk={} limbs={} kept={} ticks={}", trunk, limbs.size(), kept.size(), ticks);
        return true;
    }

    /** First the end of a trunk, then the end of a post. */
    private boolean ends(MinecraftServer server, EntityPlayerMPFake p) {
        var level = p.level();
        if (since == 0 && !p.onGround()) return false;
        if (++since == 1) {
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            // Leaves must not wither away under the crown walk.
            level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
            var foot = p.blockPosition().offset(stage == 0 ? 12 : -12, 0, -8).immutable();
            if (stage == 0) oak = foot; else post = foot;
            int top = stage == 0 ? 6 : 3;
            for (int y = 0; y <= top; y++) level.setBlock(foot.above(y), Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (int y = top - 2; y <= top + 1; y++) {
                int wide = y < top ? 2 : 1;
                for (int x = -wide; x <= wide; x++) for (int z = -wide; z <= wide; z++) {
                    var pos = foot.offset(x, y, z);
                    if ((x != 0 || z != 0 || y <= top) && level.getBlockState(pos).isAir()) level.setBlock(pos,
                            Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1), Block.UPDATE_CLIENTS);
                }
            }
            if (stage == 1) level.setBlockAndUpdate(foot.offset(0, top, 1), Blocks.OAK_PLANKS.defaultBlockState());
            claims = new Claims(new ProjectJournal(Path.of("treeend", "project.json")));
            p.getInventory().clearContent();
            p.snapTo(Vec3.atBottomCenterOf(foot.above(top + 1)), 0, 0);
            p.connection.resetPosition();
            descent = new TreeDescent(claims);
            return false;
        }
        check(since < 3000 && p.isAlive() && p.getHealth() >= 14, "Unsafe or stuck on the end of a " + (stage == 0 ? "trunk" : "post") + " at " + p.position());
        if (since < 10) return false;
        var result = descent.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        descent.stop(p);
        int left = 0;
        for (int y = 0; y <= (stage == 0 ? 6 : 3); y++) if (level.getBlockState((stage == 0 ? oak : post).above(y)).is(Blocks.OAK_LOG)) left++;
        LoggerFactory.getLogger("olympus-test").info("TREE_END {} result={} at={} logs={} health={} ticks={}", stage == 0 ? "trunk" : "post", result,
                p.blockPosition().subtract(stage == 0 ? oak : post).toShortString(), left, p.getHealth(), since);
        if (stage == 0) check(result == Skill.Outcome.SUCCESS && p.getBlockY() <= oak.getY() + 1, "Took the end of a trunk for the ground: " + descent.detail());
        else check(left == 4, "Cut somebody's post");
        descent = null;
        claims = null;
        since = 0;
        stage++;
        p.setHealth(20);
        p.snapTo(Vec3.atBottomCenterOf((stage == 1 ? oak : post).offset(stage == 1 ? -12 : 12, 0, 8)), 0, 0);
        p.connection.resetPosition();
        return false;
    }

    private static int standing(EntityPlayerMPFake p, List<BlockPos> logs) {
        return (int) logs.stream().filter(pos -> p.level().getBlockState(pos).is(Blocks.SPRUCE_LOG)).count();
    }

    private static void log(EntityPlayerMPFake p, BlockPos pos, Direction.Axis axis) {
        p.level().setBlock(pos, Blocks.SPRUCE_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, axis), Block.UPDATE_CLIENTS);
    }

    private static void leaf(EntityPlayerMPFake p, BlockPos pos) {
        if (p.level().getBlockState(pos).isAir()) p.level().setBlock(pos,
                Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1), Block.UPDATE_CLIENTS);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
