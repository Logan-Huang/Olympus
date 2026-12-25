package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * A turn on the night watch: a few stops on the way round the houses, a look about at each, and a door that somebody left
 * open is shut. A creeper cannot open a door, but it walks in through an open one. That goes only for the recorded entrance
 * of an empty home: residents open those by themselves, while an ordinary walk opens no door and would be left outside.
 * The watch only sees and calls out. Meeting what it sees is left to the usual reflexes, and any order ends the turn.
 */
final class WatchRound implements Skill {
    static final int STOPS = 5;
    /** A guard looks further out than somebody at work. */
    static final double SIGHT = 32;
    private static final int LOOK = 70, DOORS = 24;
    private final Claims claims;
    private final List<Vec3> ring;
    private final List<ProjectJournal.Entry> homes;
    private final int first;
    private Walk walk;
    private BlockPos door;
    private int stop, misses, looking, clicks;

    WatchRound(Claims claims, List<ProjectJournal.Entry> homes, List<Vec3> ring, int first) {
        this.claims = claims;
        this.homes = homes;
        this.ring = ring;
        this.first = first;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (looking > 0) {
            looking--;
            // Out into the dark first, then along both sides of the walls.
            var out = claims.precinct().outward(p.level(), p.position(), 2 * Precinct.ROUND);
            if (out != Vec3.ZERO) Navigator.face(p, p.getEyePosition().add(out.yRot((float) Math.sin(looking * 2 * Math.PI / LOOK) * 1.6f).scale(8)), 6);
            if (looking == 0) door = claims.vision.openDoors(p, DOORS).stream()
                    .filter(at -> home(at) != null && empty(p, home(at))).findFirst().orElse(null);
            return Outcome.RUNNING;
        }
        if (door != null) {
            shut(p);
            return Outcome.RUNNING;
        }
        if (stop >= STOPS) return Outcome.SUCCESS;
        if (walk == null) {
            var at = ring.get(Math.floorMod(first + stop, ring.size()));
            // The crew's own map knows how high the ground is there.
            var ground = claims.sighted((int) Math.floor(at.x), (int) Math.floor(at.z));
            walk = new Walk(BlockPos.containing(at.x, ground == null ? p.getY() : ground.y() + 1, at.z), 3);
        }
        var outcome = walk.tick(p);
        if (outcome == Outcome.RUNNING) return outcome;
        walk.stop(p);
        walk = null;
        stop++;
        if (outcome == Outcome.FAILED) return ++misses > 2 ? Outcome.FAILED : Outcome.RUNNING;
        looking = LOOK;
        return Outcome.RUNNING;
    }

    /** The home whose recorded entrance this is, or null. */
    private ProjectJournal.Entry home(BlockPos at) {
        for (var home : homes) for (var cell : home.cells())
            if (cell.role() == Blueprint.Role.DOOR && cell.y() == 0 && at.getX() == home.x() + cell.x() && at.getY() == home.y()
                    && at.getZ() == home.z() + cell.z()) return home;
        return null;
    }

    /** Nobody in it, on the threshold or right in front of it. */
    private static boolean empty(EntityPlayerMPFake p, ProjectJournal.Entry home) {
        var room = new AABB(home.x(), home.y() - 1, home.z(), home.x() + home.width(), home.y() + 12, home.z() + home.depth()).inflate(1, 0, 1);
        return p.level().players().stream().allMatch(other -> other == p || other.isSpectator() || !other.getBoundingBox().intersects(room));
    }

    /** Over to the door and one click, unless somebody is going in or out. */
    private void shut(EntityPlayerMPFake p) {
        if (walk == null) walk = new Walk(door, 2.4);
        var outcome = walk.tick(p);
        if (outcome == Outcome.RUNNING) return;
        if (outcome == Outcome.SUCCESS && ++clicks < 40 && (!empty(p, home(door)) || !DoorCheck.toggle(p, door, true, null))) return;
        Olympus.LOG.info("event=watch_door agent={} at={} reached={} tries={}", p.getScoreboardName(), door.toShortString(), outcome, clicks);
        walk.stop(p);
        walk = null;
        door = null;
        clicks = 0;
    }

    @Override public String detail() { return "keeping watch round the houses " + Math.min(stop + 1, STOPS) + "/" + STOPS; }
    @Override public String skillName() { return "watch"; }

    /** A guard leaves the round at once for what comes near, and goes on from wherever that ended. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
    }
}
