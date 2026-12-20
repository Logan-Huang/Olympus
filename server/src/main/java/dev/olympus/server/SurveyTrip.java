package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** A short perimeter survey. FieldOfView and Landmarks observe throughout the walk. */
final class SurveyTrip implements Skill {
    private final Walk walk;
    SurveyTrip(BlockPos start, BlockPos destination) {
        walk = new Walk(destination, 1.3).surfaceTrip(start);
    }
    @Override public Outcome tick(EntityPlayerMPFake player) { return walk.tick(player); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) { return walk.yieldForRetreat(player); }
    @Override public String detail() { return "scouting around home, " + walk.detail(); }
    @Override public void stop(EntityPlayerMPFake player) { walk.stop(player); }
}
