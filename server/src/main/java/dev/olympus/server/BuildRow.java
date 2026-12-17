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
    private int vantage = -2;
    private final BuildLayout layout;
    private boolean landing;
    private boolean tested;
    private Blueprint.Block pending;

    BuildRow(Tasks tasks, BlockPos origin, int column, BuildLayout layout, Consumer<Blueprint.Block> verify) {
        this.tasks = tasks;
        this.column = column;
        this.origin = origin;
        this.verify = verify;
        this.layout = layout;
        work = layout.local().blocks().stream().filter(block -> block.x() == column)
                .sorted(Comparator.comparingInt(Blueprint.Block::z).reversed()
                        .thenComparingInt(b -> b.role() == Blueprint.Role.DOOR || b.role() == Blueprint.Role.LIGHT
                                ? 3 : b.y()))
                .toList();
    }

    @Override String name() { return "building column " + (column + 1) + " " + position + "/" + work.size(); }

    @Override Skill next(EntityPlayerMPFake player) {
        if (landing) {
            landing = false;
            return new Settle();
        }
        if (position == work.size()) {
            if (column != layout.center() || tested) return null;
            tested = true;
            return tasks.checkEntrance(SiteSurvey.at(origin, layout, column, 0, 0));
        }
        if (approach == 0) {
            approach++;
            return new Walk(SiteSurvey.at(origin, layout, column, 0, -2), 0.4);
        }
        var block = work.get(position);
        int nextVantage = Math.max(-1, block.z() - 3);
        if (vantage != nextVantage) {
            vantage = nextVantage;
            return new Walk(SiteSurvey.at(origin, layout, column, 0, vantage), 0.27);
        }
        String item = block.item();
        if (!layout.exact() && (block.role() == Blueprint.Role.ROOF || block.role() == Blueprint.Role.WALL)) {
            item = MenuActions.inventory(player).stream()
                    .filter(stack -> stack.count() > 0 && stack.id().endsWith("_planks") && !stack.id().contains(":"))
                    .map(CraftPlan.Stack::id).findFirst().orElse(null);
            if (item == null) return fail("missing planks");
        }
        pending = layout.world(new Blueprint.Block(block.x(), block.y(), block.z(), item, block.role()));
        var placement = tasks.place(item, origin.offset(pending.x(), pending.y(), pending.z()));
        if (block.y() == 0 && block.z() > 0) {
            placement.approachFrom(SiteSurvey.at(origin, layout, column, 0, block.z() - 1));
        }
        return placement;
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place placement) {
            if (placement.moved()) vantage = -2;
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
