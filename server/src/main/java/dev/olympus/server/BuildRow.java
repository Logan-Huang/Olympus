package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** Build from the back wall towards the entrance. The next exposed face is always in front of the worker. */
final class BuildRow extends JobSteps {
    private final Tasks tasks;
    private final int column;
    private final BlockPos origin;
    private final List<Blueprint.Block> work;
    private final Consumer<Blueprint.Block> verify;
    private int position;
    private int approach;
    private boolean backedOut;
    private boolean landing;
    private boolean tested;
    private Blueprint.Block pending;

    BuildRow(Tasks tasks, BlockPos origin, int column, Blueprint blueprint, Consumer<Blueprint.Block> verify) {
        this.tasks = tasks;
        this.column = column;
        this.origin = origin;
        this.verify = verify;
        work = blueprint.blocks().stream().filter(block -> block.x() == column)
                .sorted(Comparator.comparingInt((Blueprint.Block b) -> switch (b.role()) {
                    case WALL, ROOF -> 0;
                    case LIGHT -> 1;
                    case DOOR -> 2;
                }).thenComparing(Comparator.comparingInt(Blueprint.Block::z).reversed())
                        .thenComparingInt(Blueprint.Block::y))
                .toList();
    }

    @Override String name() { return "building column " + (column + 1) + " " + position + "/" + work.size(); }

    @Override Skill next(EntityPlayerMPFake player) {
        if (landing) {
            landing = false;
            return new Settle();
        }
        if (position == work.size()) {
            if (column != 1 || tested) return null;
            tested = true;
            return new DoorCheck(origin.east());
        }
        if (approach == 0) {
            approach++;
            return new Walk(origin.offset(column, 0, -2), 0.4);
        }
        if (approach == 1) {
            approach++;
            return new Walk(origin.offset(column, 0, 0), 0.29);
        }
        var block = work.get(position);
        if (!backedOut && block.z() < 3) {
            backedOut = true;
            return new Walk(origin.offset(column, 0, -1), 0.27);
        }
        String item = block.item();
        if (block.role() == Blueprint.Role.ROOF || block.role() == Blueprint.Role.WALL) {
            item = MenuActions.inventory(player).stream()
                    .filter(stack -> stack.count() > 0 && stack.id().endsWith("_planks") && !stack.id().contains(":"))
                    .map(CraftPlan.Stack::id).findFirst().orElse(null);
            if (item == null) return fail("missing planks");
        }
        pending = new Blueprint.Block(block.x(), block.y(), block.z(), item, block.role());
        return tasks.place(item, origin.offset(block.x(), block.y(), block.z()));
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place) {
            // Place has just confirmed the exact target state and a one-item inventory delta.
            verify.accept(pending);
            position++;
            landing = !player.onGround();
        }
    }

    private static final class Settle implements Skill {
        int ticks;
        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (player.onGround()) return Outcome.SUCCESS;
            return ++ticks > 20 ? Outcome.FAILED : Outcome.RUNNING;
        }
        @Override public void stop(EntityPlayerMPFake player) {}
        @Override public String detail() { return "waiting to land"; }
    }
}
