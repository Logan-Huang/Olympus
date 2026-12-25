package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

/**
 * Work on a block that no bench does: set it down beside the worker, use an axe or shears on it, and pick it up again.
 * An axe strips a log for a shelf or a hanging sign, and shears cut a face into a pumpkin.
 */
final class BlockWork extends JobSteps {
    /** One stay at the spot. The caller comes back for more. */
    private static final int MOST = 32;
    private final Tasks tasks;
    private final Item input, output;
    private final boolean axe;
    private final int wanted;
    private final BlockPos from, to;
    private BlockPos spot;
    private int before = -1, tries;

    BlockWork(Tasks tasks, String input, String output, int count, BlockPos from, BlockPos to) {
        this.tasks = tasks;
        this.input = item(input);
        this.output = item(output);
        axe = SchematicRules.unstripped(output) != null;
        wanted = Math.clamp(count, 1, MOST);
        this.from = from;
        this.to = to;
    }

    private static Item item(String id) { return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)); }

    /** The tool in this pack that the work takes, or below zero. */
    static int tool(EntityPlayerMPFake p, String output) {
        return SchematicRules.unstripped(output) != null ? FieldTools.best(p, "axe") : StudioHarvest.shears(p);
    }

    @Override String name() { return axe ? "stripping logs" : "carving pumpkins"; }

    @Override Skill next(EntityPlayerMPFake p) {
        int have = p.getInventory().countItem(output);
        if (before < 0) before = have;
        if (have - before >= wanted) return null;
        if (++tries > 40) return fail("the block does not take the tool");
        if (!p.onGround() || !Farm.ready(p)) return new BuildRow.Settle();
        if (spot == null) {
            int slot = Farm.slot(p, input);
            if (slot < 0) return have > before ? null : fail("nothing left to work on");
            var place = SchematicSupply.bench(p, tasks.claims(), from, to);
            if (place == null) {
                var cut = SchematicSupply.drift(p, tasks.claims(), from, to);
                return cut != null ? cut : fail("no room to set the block down");
            }
            var hit = Place.support(p, place, true);
            // One layer of snow gives way to a block.
            if (hit == null) hit = Place.stationSnow(p, place);
            if (hit == null) return fail("no room to set the block down");
            if (!Craft.select(p, slot)) return fail("cannot hold the block");
            UseBlock.click(p, hit);
            if (p.level().getBlockState(place).is(Block.byItem(input))) spot = place;
            return new BuildRow.Settle();
        }
        var state = p.level().getBlockState(spot);
        if (state.is(Block.byItem(input))) {
            int slot = tool(p, BuiltInRegistries.ITEM.getKey(output).getPath());
            var hit = side(p);
            if (slot < 0 || hit == null) return fail(slot < 0 ? "the tool is worn out" : "no side of the block shows");
            if (!Craft.select(p, slot)) return fail("cannot hold the tool");
            UseBlock.transform(p, hit);
            return new BuildRow.Settle();
        }
        if (state.is(Block.byItem(output))) {
            var cut = Excavate.worked(tasks.claims(), spot, state);
            spot = null;
            tries = 0;
            return new FieldCut(tasks.claims(), cut, p, output);
        }
        return fail("the block is gone");
    }

    /** Shears work on a side and not on the top. */
    private net.minecraft.world.phys.BlockHitResult side(EntityPlayerMPFake p) {
        for (var side : Direction.Plane.HORIZONTAL) for (double up : new double[] {.5, .85}) {
            var hit = Sight.aim(p, spot, Vec3.atBottomCenterOf(spot).add(side.getUnitVec3().scale(.499)).add(0, up, 0));
            if (hit != null && !hit.getDirection().getAxis().isVertical()) return hit;
        }
        return null;
    }
}
