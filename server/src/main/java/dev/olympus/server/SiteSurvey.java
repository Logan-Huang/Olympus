package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Compare observed ground from a few nearby vantage points before choosing the work yard. */
final class SiteSurvey implements Skill {
    private BuildLayout layout;
    private final List<BuildLayout> orientations = new ArrayList<>();
    private final List<Blueprint.Block> footings = new ArrayList<>();
    private final int width;
    private final int footprint;
    private final List<BuildLayout.Point> anchors = new ArrayList<>();
    private final Map<NavigationRoute.Cell, NavigationRoute.Surface> observed = new HashMap<>();
    private final Map<BlockPos, Boolean> overhead = new HashMap<>();
    private final Scout scout;
    private final int deadline;
    private final Survey sight = new Survey();
    private BlockPos start;
    private BlockPos origin;
    private int candidate;
    private int index;
    private int trips;
    private int ticks;

    SiteSurvey(BuildLayout layout) {
        this.layout = layout;
        this.scout = new Scout(layout.local().lodge() ? 30 : 18);
        this.deadline = layout.local().lodge() ? 2400 : 1200;
        orientations.add(layout);
        if (layout.plan().automatic()) {
            for (int angle = 1; angle < 4; angle++) {
                orientations.add(new BuildLayout(layout.plan().rotate(angle), false));
            }
        }
        width = layout.local().width();
        int depth = layout.local().depth();
        footprint = (depth + 3) * width;
        anchors.add(new BuildLayout.Point(layout.center(), layout.house() ? -1 : -4));
        for (int dx = -7; dx <= 7; ++dx) {
            for (int dz = -8; dz <= 8; ++dz) {
                var point = new BuildLayout.Point(layout.center() + dx, dz);
                if (!anchors.getFirst().equals(point)) anchors.add(point);
            }
        }
        anchors.subList(1, anchors.size()).sort(Comparator.comparingDouble(point ->
                Math.hypot(point.x() - layout.local().width() * 0.5, point.z() - depth * 0.5)));
    }

    static BlockPos at(BlockPos origin, BuildLayout layout, int x, int y, int z) {
        var p = layout.point(x, z);
        return origin.offset(p.x(), y, p.z());
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > deadline) return Outcome.FAILED;
        if (candidate == choices()) {
            if (trips == (layout.local().lodge() ? 10 : 5)) return Outcome.FAILED;
            var move = scout.tick(player, sight);
            if (move == Outcome.FAILED) return Outcome.FAILED;
            if (move == Outcome.SUCCESS) {
                trips++;
                candidate = 0;
                start = null;
            }
            return Outcome.RUNNING;
        }
        if (!player.onGround()) return Outcome.RUNNING;
        if (start == null || !start.equals(player.blockPosition())) {
            start = player.blockPosition().immutable();
            observed.clear();
            overhead.clear();
            candidate = index = 0;
        }
        var terrain = new NavigationTerrain(player);
        // One observation may rule out several overlapping locations. Bound both lookups and rays.
        for (int choices = 0, rays = 0; choices < 32 && rays < 4 && candidate < choices(); ++choices) {
            if (index == 0) {
                footings.clear();
                layout = orientations.get(candidate % orientations.size());
                var local = anchors.get(candidate / orientations.size());
                var anchor = layout.point(local.x(), local.z());
                origin = start.offset(-anchor.x(), 0, -anchor.z());
            }
            var position = index < footprint ? at(origin, layout, index % width, 0, index / width - 3)
                    : at(origin, layout, layout.center() + (index == footprint ? -2 : 2), 0, -3);
            var cell = new NavigationRoute.Cell(position.getX(), position.getZ());
            var floor = observed.get(cell);
            if (floor == null) {
                floor = terrain.at(cell);
                if (floor.usable()) {
                    var support = position.atY((int) Math.floor(floor.y() - 0.01));
                    var state = player.level().getBlockState(support);
                    if (state.is(net.minecraft.tags.BlockTags.LEAVES)) floor = NavigationRoute.Surface.UNKNOWN;
                }
                observed.put(cell, floor);
                rays++;
            }
            if (index == 0 && floor.usable()) {
                origin = origin.atY((int) Math.round(floor.y()));
                position = position.atY(origin.getY());
            }
            boolean footprintCell = index >= 3 * width && index < footprint;
            boolean low = layout.house() && footprintCell && footings.size() < HouseEnvelope.MAX_FILLS
                    && floor.usable() && Math.abs(floor.y() + 1 - position.getY()) < 0.001;
            boolean suitable = floor.usable() && floor.jumpClear()
                    && (Math.abs(floor.y() - position.getY()) < 0.001 || low);
            if (suitable && layout.house() && footprintCell) {
                // Observe clearance for the roofer's head and jump at each prospective column.
                // Cache the visible headroom from this vantage, including the proposed floor level.
                // Overlapping rotations otherwise repeat hundreds of identical vertical scans.
                Boolean clear = overhead.get(position);
                if (clear == null) {
                    rays++;
                    for (int h = low ? 3 : 4; suitable && h <= (layout.local().lodge() ? 9 : 6); h++) {
                        suitable = terrain.clear(position.getX() + 0.5, position.getY() + h + 0.1, position.getZ() + 0.5);
                    }
                    overhead.put(position, suitable);
                } else suitable = clear;
            }
            for (int height = low ? -2 : -1; suitable && height <= (layout.local().lodge() ? 7 : layout.house() ? 5 : 2); height++) {
                suitable = Protection.permits(player, position.above(height));
            }
            if (suitable && low) {
                String door = layout.local().door().item();
                var item = door.substring(0, door.length() - 5) + "_planks";
                footings.add(new Blueprint.Block(position.getX() - origin.getX(), -1,
                        position.getZ() - origin.getZ(), item, Blueprint.Role.FOUNDATION));
            }
            if (!suitable) {
                candidate++;
                index = 0;
                origin = null;
            } else if (++index == footprint + 2) {
                return Outcome.SUCCESS;
            }
        }
        return Outcome.RUNNING;
    }

    BlockPos origin() { return origin; }
    Blueprint plan() { return layout.house() ? layout.plan().onFootings(footings) : layout.plan(); }
    private int choices() { return anchors.size() * orientations.size(); }

    @Override public String detail() {
        return ticks > deadline || candidate == choices() ? "no visible safe site with a clear work area" : "surveying site";
    }

    @Override public void stop(EntityPlayerMPFake player) { scout.stop(player); }
}
