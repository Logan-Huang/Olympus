package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.function.Consumer;

/** Build from the back wall towards the entrance. The next exposed face is always in front of the worker. */
final class BuildRow extends JobSteps {
    private final Tasks tasks;
    private final int column;
    private final BlockPos origin;
    private List<Blueprint.Block> work;
    private final Consumer<Blueprint.Block> verify;
    private int position;
    private int approach;
    private int vantage = -2;
    private final BuildLayout layout;
    private final HousePalette palette;
    private final boolean accessColumn;
    private boolean landing;
    private int detours;
    private boolean detour;
    private boolean tested;
    private boolean steppedBack;
    private final java.util.Set<BlockPos> trimmed = new java.util.HashSet<>();
    private Blueprint.Block pending;

    BuildRow(Tasks tasks, BlockPos origin, int column, BuildLayout layout, HousePalette palette,
             Consumer<Blueprint.Block> verify, java.util.Set<Integer> lamps) {
        this.tasks = tasks;
        this.column = column;
        this.origin = origin;
        this.verify = verify;
        this.layout = layout;
        this.palette = palette;
        accessColumn = layout.house() && !layout.local().tower() && (column == 0 && !layout.upper(1).isEmpty()
                || column == layout.local().width() - 1 && !layout.upper(2).isEmpty());
        work = layout.lower(column, lamps);
    }

    void skipReceipts(java.util.Set<Blueprint.Block> done) {
        work = work.stream().filter(b -> !done.contains(layout.world(b))).toList();
    }

    void funded(List<Blueprint.Block> cells, java.util.Set<Blueprint.Block> panes) {
        if (cells.isEmpty() || cells.size() > work.size() || !work.subList(0, cells.size()).equals(cells))
            throw new IllegalArgumentException("Unordered gallery section");
        work = panes.isEmpty() ? cells : cells.stream().map(b -> panes.contains(b)
                ? new Blueprint.Block(b.x(), b.y(), b.z(), "glass_pane", b.role()) : b).toList();
    }

    @Override String name() { return "building column " + (column + 1) + " " + position + "/" + work.size(); }

    @Override boolean reposition(EntityPlayerMPFake player, Walk failed) {
        if (detours >= 3 || !player.onGround() || player.getHealth() <= 6 || player.isInLiquid()
                || failed.detail().contains("UNSAFE") || layout.house() && (layout.local().lodge() || layout.local().tower())) return false;
        // Do not replay any placement. Re-enter the surveyed yard through another aisle.
        detour = true;
        detours++;
        approach = 0;
        vantage = -2;
        return true;
    }

    @Override Skill next(EntityPlayerMPFake player) {
        if (detour) {
            detour = false;
            int aisle = (column + detours) % layout.local().width();
            return new Walk(SiteSurvey.at(origin, layout, aisle, 0, layout.house() ? -2 : -3), 0.65);
        }
        if (landing) {
            landing = false;
            return new Settle();
        }
        if (position == work.size()) {
            if (column != layout.center()) return null;
            if (tested && layout.local().raised() && !steppedBack) {
                steppedBack = true;
                return new Walk(SiteSurvey.at(origin, layout, column, 0, -2), 0.24);
            }
            if (tested) return null;
            tested = true;
            return tasks.checkEntrance(SiteSurvey.at(origin, layout, column, 0, 0));
        }
        if (approach == 0) {
            approach++;
            return new Walk(SiteSurvey.at(origin, layout, column, 0, -2), 0.4);
        }
        var block = work.get(position);
        boolean access = accessColumn && block.z() == 0;
        int nextVantage = access ? 0 : Math.max(-1, block.z() - 3);
        if (vantage != (block.x() != column ? -3 : nextVantage)) {
            var stance = SiteSurvey.at(origin, layout, block.x(), 0, nextVantage);
            if (layout.house() && !trimmed.contains(stance)) {
                var clear = Place.openStance(player, tasks.claims(), stance);
                if (clear != null) {
                    trimmed.add(stance);
                    return clear;
                }
            }
            vantage = block.x() != column ? -3 : nextVantage;
            return new Walk(stance, access ? 0.16 : 0.27);
        }
        String item = block.item();
        if (layout.house() && !layout.exact()) {
            if (!layout.lockedWood()) item = HouseTimber.choose(palette.target(block), MenuActions.inventory(player));
            if (item == null) return fail("missing " + block.item());
        } else if (!layout.exact() && (block.role() == Blueprint.Role.ROOF || block.role() == Blueprint.Role.WALL)) {
            item = MenuActions.inventory(player).stream()
                    .filter(stack -> stack.count() > 0 && stack.id().endsWith("_planks") && !stack.id().contains(":"))
                    .map(CraftPlan.Stack::id).findFirst().orElse(null);
            if (item == null) return fail("missing planks");
        }
        pending = layout.world(new Blueprint.Block(block.x(), block.y(), block.z(), item, block.role()));
        var placement = tasks.place(item, origin.offset(pending.x(), pending.y(), pending.z()));
        if (layout.house()) placement.timber(access);
        if (block.y() <= 1 && block.z() > 0) {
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

    static final class Settle implements Skill {
        int ticks;
        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (player.onGround()) return Outcome.SUCCESS;
            return ++ticks > 20 ? Outcome.FAILED : Outcome.RUNNING;
        }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake player) { return true; }
        @Override public void stop(EntityPlayerMPFake player) {}
        @Override public String detail() { return "waiting to land"; }
    }
}
