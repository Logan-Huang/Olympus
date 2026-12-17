package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** Inspect one visible ground cell at a time, including the front work area and two stations. */
final class SiteSurvey implements Skill {
    private static final int[][] OFFSETS = {{-1, 4}, {-4, 4}, {2, 4}, {-1, -4}, {-4,-4}, {2,-4}};
    private BlockPos start;
    private BlockPos origin;
    private int candidate;
    private int index;

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (start == null) start = player.blockPosition().immutable();
        if (candidate >= OFFSETS.length || !player.onGround()) return Outcome.FAILED;
        int[] offset = OFFSETS[candidate];
        origin = start.offset(offset[0], 0, offset[1]);
        var position = index < 21 ? origin.offset(index % 3, 0, index / 3 - 3)
                : origin.offset(index == 21 ? -1 : 3, 0, -3);
        var terrain = new NavigationTerrain(player);
        var floor = terrain.at(new NavigationRoute.Cell(position.getX(), position.getZ()));
        boolean suitable = floor.usable() && floor.jumpClear() && Math.abs(floor.y() - position.getY()) < 0.001;
        for (int height = -1; suitable && height <= 2; height++) {
            suitable = Protection.permits(player, position.above(height));
        }
        if (!suitable) {
            candidate++;
            index = 0;
            origin = null;
            return candidate == OFFSETS.length ? Outcome.FAILED : Outcome.RUNNING;
        }
        return ++index == 23 ? Outcome.SUCCESS : Outcome.RUNNING;
    }

    BlockPos origin() { return origin; }

    @Override public String detail() {
        return candidate == OFFSETS.length ? "no visible flat site with a clear work area" : "surveying site";
    }

    @Override public void stop(EntityPlayerMPFake player) {}
}
