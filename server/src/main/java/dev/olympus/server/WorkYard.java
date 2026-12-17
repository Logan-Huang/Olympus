package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.List;

/** Approach the surveyed workbench from the front strip. A blocked route may have a clear parallel aisle. */
final class WorkYard implements Skill {
    private final List<BlockPos> positions;
    private final double radius;
    private int attempt;
    private Walk walk;

    WorkYard(BlockPos origin, BuildLayout layout, double radius) {
        int center = layout.center();
        positions = List.of(SiteSurvey.at(origin, layout, center, 0, -3),
                SiteSurvey.at(origin, layout, center - 1, 0, -2),
                SiteSurvey.at(origin, layout, center - 1, 0, -3),
                SiteSurvey.at(origin, layout, center, 0, -2));
        this.radius = radius;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (walk == null) walk = new Walk(positions.get(attempt), attempt == 0 ? radius : 0.32);
        var result = walk.tick(player);
        if (result != Outcome.FAILED || !walk.obstructed() || attempt + 1 >= positions.size()
                || !MenuActions.canUseMenu(player) || player.getHealth() <= 6 || player.isInLiquid()
                || player.isOnFire() || player.getFoodData().getFoodLevel() == 0) return result;
        walk.stop(player);
        walk = null;
        ++attempt;
        Olympus.LOG.info("event=yard_retry agent={} approach={}", player.getScoreboardName(), positions.get(attempt));
        return Outcome.RUNNING;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (walk != null) walk.stop(player);
    }

    @Override public String detail() { return walk == null ? "rechecking workbench access" : walk.detail(); }
}
