package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;

/** Phase 62. The setup is wholly test-only. A one-log order must clear an
 * interrupted tall, forked tree with no free steps or hidden block access. */
public final class TreetopProbe {
    private final ArrayList<BlockPos> logs = new ArrayList<>();
    private ProjectJournal journal;
    private Claims claims;
    private BlockPos root;
    private int ticks, peak, prior = -1, pauses;
    private Gather work;
    private BlockPos hiddenBase;
    private int baseStart;
    private TimberSweep sweep;
    private final Navigator sweepWalk = new Navigator();
    private int walking;
    private boolean west, east;
    private final boolean branchOak = Boolean.getBoolean("olympus.test.branchOak");

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake)actor;
        var world = p.level();
        var pack = p.getInventory();
        if (hiddenBase != null) return finishBase(p);
        if (sweep != null) return checkSweep(p);
        if (++ticks == 15) {
            // The phase-62 protected ceiling is at Y=-50 only within 64 blocks of spawn.
            // Move this test setup outside it. The regular tests keep checking the ceiling.
            p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(new BlockPos(76, -60, 0)));
            p.connection.resetPosition();
        }
        if (ticks < 30) return false;
        if (ticks == 30) {
            journal = new ProjectJournal(Path.of("treetops","project.json"));
            claims = new Claims(journal);
            pack.clearContent();
            pack.add(new ItemStack(Items.IRON_AXE));
            pack.add(new ItemStack(Items.OAK_SAPLING));
            root = p.blockPosition().south(5);
            check(Protection.blocked(world, new BlockPos(0,-50,0)) && !Protection.blocked(world, root.above(10)),
                    "Invalid high tree test site");
            claims.reserveYard(root.south(12), Blueprint.cottage("hearth", 7, 7, "oak", 0));
            check(Replant.plan(p, claims, root, Items.OAK_LOG) == null, "Tree planned in front of a home");
            check(Replant.plan(p, claims, null, null) == null, "Tree planned in an empty yard");
            claims.releaseYard();
            check(Replant.plan(p, claims, root, Items.OAK_LOG) != null, "Forest site rejected");
            if (branchOak) {
                for (int y = 0; y < 2; y++) for (int x = -5; x <= 5; x++) for (int z = y - 3; z <= 6; z++)
                    world.setBlockAndUpdate(root.offset(x, y, z), Blocks.GRASS_BLOCK.defaultBlockState());
                root = root.above(2);
            }
            for (int i = 0; i < 14; i++) {
                logs.add(root.above(i));
                world.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
            }
            for (var limb : java.util.List.of(root.offset(1,8,0), root.offset(2,9,0),
                    root.offset(-1,11,0), root.offset(-2,11,0), root.offset(1,7,-1))) {
                logs.add(limb);
                world.setBlockAndUpdate(limb, Blocks.OAK_LOG.defaultBlockState()
                        .setValue(BlockStateProperties.AXIS, Direction.Axis.X));
            }
            var leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
            world.setBlockAndUpdate(root.above(14), leaf);
            for (var side : Direction.Plane.HORIZONTAL) world.setBlockAndUpdate(root.above(13).relative(side), leaf);
            if (branchOak) {
                for (var limb : java.util.List.of(root.offset(2,10,1), root.offset(3,11,2),
                        root.offset(3,12,2), root.offset(-3,12,-1), root.offset(-3,13,-1))) {
                    logs.add(limb);
                    world.setBlockAndUpdate(limb, Blocks.OAK_LOG.defaultBlockState());
                }
                for (int x = -4; x <= 4; x++) for (int z = -3; z <= 3; z++) for (int y = 6; y <= 14; y++) {
                    var cell = root.offset(x, y, z);
                    if (world.getBlockState(cell).isAir()) world.setBlockAndUpdate(cell, leaf);
                }
            }
            var post = root.offset(0,9,1);
            world.setBlockAndUpdate(post, Blocks.OAK_LOG.defaultBlockState());
            world.setBlockAndUpdate(post.south(), Blocks.OAK_PLANKS.defaultBlockState());
            work = new Gather(claims, 1, null).forCrew();
            return false;
        }
        check(ticks < 3300 && p.getHealth() == p.getMaxHealth(), "Unsafe or timed out at " + p.position());
        if (work == null) {
            work = claims.treetops.resume(p, claims);
            if (work == null) return false;
        }
        var result = work.tick(p);
        int held = pack.countItem(Items.OAK_LOG);
        peak = Math.max(peak, p.getBlockY() - root.getY());
        if (held != prior || ticks % 100 == 0) {
            LoggerFactory.getLogger("olympus-test").info("CANOPY tick={} position={} held={} order={}",
                    ticks, p.position().subtract(net.minecraft.world.phys.Vec3.atBottomCenterOf(root)), held, work.detail());
            prior = held;
        }
        if (pauses == 0 && held >= 3 && work.collected() >= 3 && p.onGround()) {
            work.stop(p);
            work = null;
            pauses++;
            return false;
        }
        if (result == Skill.Outcome.RUNNING) return false;
        work.stop(p);
        var left = logs.stream().filter(pos -> world.getBlockState(pos).is(Blocks.OAK_LOG))
                .map(pos -> pos.subtract(root).toShortString()).toList();
        var loose = world.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(root).inflate(18), e -> e.getItem().is(Items.OAK_LOG))
                .stream().map(e -> e.getItem().getCount() + " at " + e.blockPosition().subtract(root).toShortString()).toList();
        check(result == Skill.Outcome.SUCCESS && left.isEmpty() && loose.isEmpty() && held == logs.size() && peak >= 7 && pauses == 1,
                "Unfinished crown " + work.detail() + " held=" + held + " peak=" + peak + " left=" + left + " loose=" + loose);
        check(world.getBlockState(root.offset(0,9,1)).is(Blocks.OAK_LOG), "Damaged the decorative post");
        check(p.onGround() && p.getBlockY() == root.getY(), "Did not return safely to the bank");
        check(claims.treetops.resume(p, claims) == null, "Finished tree still queued");
        LoggerFactory.getLogger("olympus-test").info("TREETOP count={} peak={} resumed={} protected=true ticks={}",
                held, peak, pauses, ticks);
        if (branchOak) {
            // Real drops sometimes all land in the centre. Separately require
            // coverage of both outer forks regardless of their random bounce.
            var felled = new Treetops.Tree(root, Blocks.OAK_LOG, null);
            felled.cut.addAll(logs);
            sweep = new TimberSweep(p, root, felled);
            return false;
        }
        return startBase(p);
    }

    private boolean checkSweep(EntityPlayerMPFake p) {
        check(++walking < 135 && p.getHealth() == p.getMaxHealth(), "Missed fork west=" + west + " east=" + east);
        var at = p.position().subtract(net.minecraft.world.phys.Vec3.atBottomCenterOf(root));
        west |= at.distanceToSqr(-3, 0, -1) < 0.85 * 0.85;
        east |= at.distanceToSqr(3, 0, 2) < 0.85 * 0.85;
        if (!west || !east) {
            check(sweep.tick(p, sweepWalk), "No reachable fork stances");
            return false;
        }
        sweepWalk.stop(p);
        LoggerFactory.getLogger("olympus-test").info("TREE_SWEEP west=true east=true ticks={}", walking);
        return startBase(p);
    }

    private boolean startBase(EntityPlayerMPFake p) {
        // Recreate an interrupted high-side cut. The first known log was
        // one above the true foot and collecting it put Atlas on the stump.
        baseStart = ticks;
        hiddenBase = new BlockPos(94, -60, 2);
        p.level().setBlockAndUpdate(hiddenBase, Blocks.OAK_LOG.defaultBlockState());
        p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(hiddenBase.above()));
        p.connection.resetPosition();
        var interrupted = new Treetops.Tree(hiddenBase.above(), Blocks.OAK_LOG, null);
        interrupted.stance = p.blockPosition();
        interrupted.opened(p, claims, new Survey(), hiddenBase.above());
        check(interrupted.seen.containsKey(hiddenBase), "Lost the newly exposed base");
        claims.treetops.remember(p, interrupted);
        work = null;
        return false;
    }

    private boolean finishBase(EntityPlayerMPFake p) {
        check(++ticks - baseStart < 380 && p.getHealth() == p.getMaxHealth(), "Unsafe or lost the base after a pickup");
        if (work == null) work = claims.treetops.resume(p, claims);
        if (work == null) return false;
        var result = work.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        work.stop(p);
        journal.close();
        check(result == Skill.Outcome.SUCCESS && p.level().getBlockState(hiddenBase).isAir()
                && p.getInventory().countItem(Items.OAK_LOG) == logs.size() + 1 && p.onGround()
                && claims.treetops.resume(p, claims) == null, "Missed the stump after resuming " + work.detail());
        LoggerFactory.getLogger("olympus-test").info("TREE_BASE resumed=true recovered=1 ticks={}", ticks - baseStart);
        return true;
    }

    private void check(boolean success, String reason) { if (!success) throw new AssertionError(reason); }
}
