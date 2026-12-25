package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;

/**
 * A stone pickaxe out of the first three stones, made on the spot. It digs twice as fast as the wooden one that most come with
 * and lasts for twice as many blocks. The same when the last one has broken down there. Nobody fetches wood for it, and the
 * bench stands in a niche beside the lane, where nobody has to get past it.
 */
final class PitPick {
    static final int STONES = 3;
    private final Tasks tasks;
    /** Where this worker has put the bench, until it is back in the pack. */
    private BlockPos bench;

    PitPick(Tasks tasks) { this.tasks = tasks; }

    /** The next step towards it with what this worker carries: boards, a bench, sticks, and the pickaxe at that bench. Or null. */
    Skill next(EntityPlayerMPFake p, StonePit pit) {
        boolean wanted = wanted(FieldTools.level(p, "pickaxe"), p.getInventory().countItem(Items.COBBLESTONE));
        if (bench != null) {
            // The last job has ended without packing it. Nobody makes a second one meanwhile.
            var own = Workshop.own(tasks, p, bench, wanted && p.getInventory().countItem(Items.STICK) >= 2 ? "stone_pickaxe" : null);
            if (own != null) return own;
            if (Sight.sees(p, bench)) bench = null;
        }
        if (!wanted || !soon(p)) return null;
        int now = p.level().getServer().getTickCount();
        // One bench in a pit at a time.
        if (pit.benched(p.getUUID(), now)) return null;
        var niche = niche(p, pit);
        if (niche == null) return null;
        var before = Workshop.handle(tasks, p);
        if (before != null) return before;
        var job = Workshop.pickAt(tasks, p, niche);
        if (job != null) {
            bench = niche;
            pit.bench(p.getUUID(), now);
        }
        return job;
    }

    /** Whether three stones make a better one for this worker, with the wood in the pack. */
    boolean soon(EntityPlayerMPFake p) {
        return FieldTools.level(p, "pickaxe") < 2 && (Workshop.handle(tasks, p) != null
                || p.getInventory().countItem(Items.CRAFTING_TABLE) > 0 && p.getInventory().countItem(Items.STICK) >= 2);
    }

    /** A bench that somebody was called away from. */
    Skill tidy(EntityPlayerMPFake p) { return Workshop.tidy(tasks, p); }

    static boolean wanted(int level, int stones) { return level < 2 && stones >= STONES; }

    /** The nearest open cell beside the lane that takes a bench. At most the 64 floor cells and as many over them. */
    private BlockPos niche(EntityPlayerMPFake p, StonePit pit) {
        var eye = p.getEyePosition();
        return pit.niches().stream().filter(at -> eye.distanceTo(Vec3.atCenterOf(at)) <= 3.5).sorted(Comparator.comparingDouble(at -> eye.distanceToSqr(Vec3.atCenterOf(at))))
                .limit(8).filter(at -> Protection.permits(p, at) && !Place.occupied(p, at) && !p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at))
                        && Place.support(p, at, true) != null && p.level().getBlockState(at).isAir()).findFirst().orElse(null);
    }

    static boolean bench(net.minecraft.world.level.block.state.BlockState state) { return state.is(Blocks.CRAFTING_TABLE); }
}
