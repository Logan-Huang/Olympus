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
    private final BuildLayout layout;
    private final int width;
    private final int footprint;
    private final List<BuildLayout.Point> anchors = new ArrayList<>();
    private final Map<NavigationRoute.Cell, NavigationRoute.Surface> observed = new HashMap<>();
    private final Scout scout = new Scout(18);
    private final Survey sight = new Survey();
    private BlockPos start;
    private BlockPos origin;
    private int candidate;
    private int index;
    private int trips;
    private int ticks;

    SiteSurvey(BuildLayout layout) {
        this.layout = layout;
        width = layout.local().width();
        int depth = layout.local().depth();
        footprint = (depth + 3) * width;
        anchors.add(layout.point(layout.center(), -4));
        for (int dx = -7; dx <= 7; ++dx) {
            for (int dz = -8; dz <= 8; ++dz) {
                var point = layout.point(layout.center() + dx, dz);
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
        if (++ticks > 1200) return Outcome.FAILED;
        if (candidate == anchors.size()) {
            if (trips == 5) return Outcome.FAILED;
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
            candidate = index = 0;
        }
        var terrain = new NavigationTerrain(player);
        // One observation may rule out several overlapping locations. Bound both lookups and rays.
        for (int choices = 0, rays = 0; choices < 32 && rays < 4 && candidate < anchors.size(); ++choices) {
            if (index == 0) {
                var anchor = anchors.get(candidate);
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
            boolean suitable = floor.usable() && floor.jumpClear() && Math.abs(floor.y() - position.getY()) < 0.001;
            for (int height = -1; suitable && height <= 2; height++) {
                suitable = Protection.permits(player, position.above(height));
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

    @Override public String detail() {
        return ticks > 1200 || candidate == anchors.size() ? "no visible flat site with a clear work area" : "surveying site";
    }

    @Override public void stop(EntityPlayerMPFake player) { scout.stop(player); }
}
