package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

/** An explicit second trip to one unfinished side of a compact pitched roof. */
final class RoofRecovery extends JobSteps {
    record Strip(BuildLayout layout, int side, Set<Blueprint.Block> gaps) {
        static Strip from(ProjectJournal.Entry entry) {
            if (entry == null || entry.state().equals("built") || entry.width() > 7 || entry.depth() > 7)
                throw new IllegalArgumentException("Need an interrupted compact house");
            var layout = new BuildLayout(Blueprint.receipt(entry.width(), entry.depth(), entry.cells()), true);
            if (!layout.house() || layout.local().tower()) throw new IllegalArgumentException("Expected a pitched house");
            var gaps = new HashSet<>(entry.cells());
            for (int i : entry.verified()) gaps.remove(entry.cells().get(i));
            if (gaps.isEmpty() || gaps.stream().anyMatch(b -> b.y() != 3 || b.role() != Blueprint.Role.ROOF
                    || !(FramePalette.stair(b.item()) || FramePalette.slab(b.item()))))
                throw new IllegalArgumentException("Only an unfinished ridge can be resumed");
            for (int side = 1; side <= 2; side++) {
                var strip = layout.upper(side).stream().map(layout::world).toList();
                if (strip.containsAll(gaps)) return new Strip(layout, side, Set.copyOf(gaps));
            }
            throw new IllegalArgumentException("Finish one roof side before resuming the other");
        }
    }

    private final Tasks tasks;
    private final ProjectJournal journal;
    private ProjectJournal.Entry entry;
    private final Strip strip;
    private final BlockPos origin;
    private final BlockPos foot;
    private final Direction backing;
    private int stage;
    private int rung = 2;

    RoofRecovery(Tasks tasks, ProjectJournal journal, String worker, EntityPlayerMPFake player) {
        this.tasks = tasks;
        this.journal = journal;
        entry = journal.latest();
        strip = Strip.from(entry);
        origin = new BlockPos(entry.x(), entry.y(), entry.z());
        if (!entry.workers().contains(worker) || origin.distSqr(player.blockPosition()) > 64 * 64
                || player.level() != player.level().getServer().overworld())
            throw new IllegalArgumentException("Choose a nearby original builder in the Overworld");
        int corner = strip.side() == 1 ? 0 : strip.layout().local().width() - 1;
        foot = SiteSurvey.at(origin, strip.layout(), corner, 0, -1);
        var post = SiteSurvey.at(origin, strip.layout(), corner, 0, 0);
        backing = Direction.getApproximateNearest(post.getX() - foot.getX(), 0, post.getZ() - foot.getZ());
        for (int i = 0; i < 3; i++) {
            var support = entry.receipt(post.getX(), post.getY() + i, post.getZ());
            if (support.role() != Blueprint.Role.POST || tasks.claims().building(foot.above(i)))
                throw new IllegalArgumentException("No free access beside the corner post");
        }
        var stock = new HashMap<String, Integer>();
        for (var item : MenuActions.inventory(player)) stock.merge(item.id(), item.count(), Integer::sum);
        for (var block : strip.gaps()) if (stock.merge(block.item(), -1, Integer::sum) < 0)
            throw new IllegalArgumentException("Missing roof material " + block.item());
    }

    @Override String name() { return "finishing roof " + entry.verified().size() + "/" + entry.cells().size(); }

    @Override Skill next(EntityPlayerMPFake player) {
        if (journal.latest() != entry || player.getHealth() <= 6 || player.isInLiquid() || player.isOnFire())
            return fail("roof work interrupted");
        var stance = foot.relative(backing.getOpposite());
        switch (stage++) {
            case 0: return new Walk(stance, 0.18);
            case 1: {
                int need = 0;
                for (int y = 0; y < 3; y++) {
                    if (!accessible(player, y)) return fail("corner access obstructed");
                    if (!attached(player, y)) need++;
                }
                if (player.getInventory().countItem(net.minecraft.world.item.Items.LADDER) >= need) {
                    stage = 4;
                    return new BuildRow.Settle();
                }
                int sticks = player.getInventory().countItem(net.minecraft.world.item.Items.STICK);
                return sticks >= 7 ? new BuildRow.Settle() : tasks.craft("sticks", (10 - sticks) / 4);
            }
            case 2: return tasks.craft("ladder", 1);
            case 3: return new Walk(stance, 0.18);
            case 4: {
                while (rung >= 0) {
                    int y = rung--;
                    if (!accessible(player, y)) return fail("corner changed");
                    if (attached(player, y)) continue;
                    stage = 4;
                    return tasks.place("ladder", foot.above(y)).ladder(backing);
                }
                return new LadderAccess.Climb(foot, backing, 3);
            }
            case 5: return HouseWork.remainingRoof(tasks, strip.layout(), origin, strip.side(), stance, strip.gaps(), this::placed);
            default: return null;
        }
    }

    private boolean accessible(EntityPlayerMPFake p, int y) {
        var target = foot.above(y);
        var post = target.relative(backing);
        if (!Protection.permits(p, target) || !Protection.permits(p, post)) return false;
        var ray = Sight.ray(p, Vec3.atCenterOf(post));
        return Sight.hits(ray, target) && attached(p, y) || Sight.hits(ray, post) && p.level().getBlockState(target).isAir();
    }

    private boolean attached(EntityPlayerMPFake p, int y) {
        var state = p.level().getBlockState(foot.above(y));
        return state.is(Blocks.LADDER) && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == backing.getOpposite()
                && state.getFluidState().isEmpty();
    }

    private void placed(Blueprint.Block block) {
        int n = entry.cells().indexOf(block);
        if (journal.latest() != entry || n < 0 || entry.verified().contains(n) || !strip.gaps().contains(block))
            throw new IllegalStateException("Unexpected roof confirmation");
        var verified = new ArrayList<>(entry.verified());
        verified.add(n);
        String state = verified.size() == entry.cells().size() ? "built" : "halted";
        entry = new ProjectJournal.Entry(1, entry.name(), state, entry.x(), entry.y(), entry.z(), entry.width(),
                entry.depth(), entry.workers(), entry.cells(), verified, entry.decor(), entry.lockedWood());
        journal.recover(entry, "build");
        Olympus.LOG.info("event=roof_placement index={} verified={}/{}", n, verified.size(), entry.cells().size());
    }
}
