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
    // A stance another body stands on, an idle teammate or the owner for example, cannot be entered, so
    // the navigator reports it UNREACHABLE (live 2026-12-19). Step one lane aside instead.
    private BlockPos stance;
    private int shift;
    private boolean frontSetback;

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

    /** After a retried step, never replay a verified placement at the same position. */
    void skipPlaced(java.util.Collection<Blueprint.Block> placed) {
        var taken = new java.util.HashSet<Long>();
        for (var b : placed) taken.add(BlockPos.asLong(b.x(), b.y(), b.z()));
        work = work.stream().filter(b -> {
            var w = layout.world(b);
            return !taken.contains(BlockPos.asLong(w.x(), w.y(), w.z()));
        }).toList();
    }

    void funded(List<Blueprint.Block> cells, java.util.Set<Blueprint.Block> panes) {
        if (cells.isEmpty() || cells.size() > work.size() || !work.subList(0, cells.size()).equals(cells))
            throw new IllegalArgumentException("Unordered gallery section");
        work = panes.isEmpty() ? cells : cells.stream().map(b -> panes.contains(b)
                ? new Blueprint.Block(b.x(), b.y(), b.z(), "glass_pane", b.role()) : b).toList();
    }

    @Override String name() { return "building column " + (column + 1) + " " + position + "/" + work.size(); }

    @Override boolean reposition(EntityPlayerMPFake player, Walk failed) {
        if (stance != null && occupied(player, stance) && Math.abs(shift) < 2 && player.onGround()) {
            // A sideways step here can hide the jamb behind the door. Reuse the
            // surveyed approach lane first, with the same reach and aim checks.
            if (!frontSetback && shift == 0 && position < work.size()
                    && stance.getY() == origin.getY() && layout.blockedFront(work.get(position),
                    stance.getX() - origin.getX(), stance.getZ() - origin.getZ())) {
                frontSetback = true;
                vantage = Integer.MIN_VALUE;
                Olympus.LOG.info("event=row_setback agent={} column={} occupied={}", player.getScoreboardName(),
                        column, stance.toShortString());
                return true;
            }
            shift = shift == 0 ? 1 : shift > 0 ? -shift : -shift + 1;
            Olympus.LOG.info("event=row_stance agent={} column={} occupied={} shift={}", player.getScoreboardName(),
                    column, stance.toShortString(), shift);
            approach = 0;
            vantage = Integer.MIN_VALUE;
            return true;
        }
        if (detours >= 3 || !player.onGround() || player.getHealth() <= 6 || player.isInLiquid()
                || failed.detail().contains("UNSAFE") || layout.house() && (layout.local().lodge() || layout.local().tower())) return false;
        // Do not replay any placement. Re-enter the surveyed yard through another aisle.
        detour = true;
        detours++;
        approach = 0;
        vantage = -2;
        return true;
    }

    // A door test that cannot reach or see the door is tried again from the next spot in front of it.
    @Override boolean recover(EntityPlayerMPFake player, Skill failed) {
        if (!(failed instanceof DoorCheck) || detours >= 3 || !player.onGround()) return false;
        detours++;
        approach = 0;
        tested = false;
        return true;
    }

    private static boolean occupied(EntityPlayerMPFake player, BlockPos feet) {
        return !player.level().getEntitiesOfClass(net.minecraft.world.entity.player.Player.class,
                new net.minecraft.world.phys.AABB(feet), other -> other != player && other.isAlive()).isEmpty();
    }

    /** A yard lane shifted aside from x, kept inside the surveyed width. */
    private int lane(int x) {
        int width = layout.local().width();
        int moved = x + shift;
        if (moved < 0 || moved >= width) moved = x - shift;
        return Math.clamp(moved, 0, width - 1);
    }

    private Walk walk(BlockPos to, double radius) {
        stance = to;
        return new Walk(to, radius);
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
            // A column finished by an earlier crew still has its door tested from outside, in front of it.
            // A teammate standing on that spot sends the tester to the next one.
            if (approach == 0) {
                approach++;
                int[][] spots = {{0, -1}, {0, -2}, {-1, -1}, {1, -1}};
                var spot = spots[Math.min(detours, spots.length - 1)];
                return walk(SiteSurvey.at(origin, layout, column + spot[0], 0, spot[1]), 0.4);
            }
            tested = true;
            return tasks.checkEntrance(SiteSurvey.at(origin, layout, column, 0, 0));
        }
        if (approach == 0) {
            approach++;
            return walk(SiteSurvey.at(origin, layout, lane(column), 0, -2), 0.4);
        }
        var block = work.get(position);
        boolean access = accessColumn && block.z() == 0;
        int nextVantage = access ? 0 : frontSetback && block.z() == 0 ? -2 : Math.max(-1, block.z() - 3);
        if (vantage != (block.x() != column ? -3 : nextVantage)) {
            var spot = SiteSurvey.at(origin, layout, lane(block.x()), 0, nextVantage);
            if (layout.house() && !trimmed.contains(spot)) {
                var clear = Place.openStance(player, tasks.claims(), spot);
                if (clear != null) {
                    trimmed.add(spot);
                    return clear;
                }
            }
            vantage = block.x() != column ? -3 : nextVantage;
            return walk(spot, access ? 0.16 : 0.27);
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
