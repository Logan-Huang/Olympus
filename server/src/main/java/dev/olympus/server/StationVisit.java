package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Walk over to a station of the crews' own that is out of sight, and look whether it is still there. Keeps a furnace reserved on the way. */
final class StationVisit implements Skill {
    private final Claims claims;
    private final SharedStations.Station station;
    private final BlockPos pos;
    private Walk walk;
    private int began;
    private String detail;

    StationVisit(Claims claims, SharedStations.Station station) {
        this.claims = claims;
        this.station = station;
        pos = new BlockPos(station.x(), station.y(), station.z());
        detail = "walking to the crew's " + name() + " at " + pos.toShortString();
    }

    private String name() { return station.furnace() ? "furnace" : "crafting table"; }
    private Block block() { return station.furnace() ? Blocks.FURNACE : Blocks.CRAFTING_TABLE; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!Protection.permits(p, pos) || !(station.furnace() ? claims.acquire(p, pos, this) : claims.bench(p, pos, this))) return fail("is in use");
        if (walk == null) {
            began = p.level().getServer().getTickCount();
            walk = new Walk(pos, 1.9).surfaceTrip(p.blockPosition());
            Olympus.LOG.info("event=workshop_shared agent={} item={} at={}", p.getScoreboardName(),
                    station.furnace() ? "furnace" : "crafting_table", pos.toShortString());
        }
        var result = walk.tick(p);
        if (result == Outcome.RUNNING) {
            if (p.level().getServer().getTickCount() - began <= SharedStations.PATIENCE) return result;
            walk.stop(p);
            return missed(p);
        }
        // The block is read only once the worker looks at it.
        if (Sight.sees(p, pos) || station.furnace() && UseBlock.seesFurnaceTop(p, pos)) {
            if (p.level().getBlockState(pos).is(block())) {
                Workshop.STATIONS.reached(station);
                return Outcome.SUCCESS;
            }
            Workshop.STATIONS.forget(station);
            return fail("is gone");
        }
        var hit = Sight.ray(p, Vec3.atCenterOf(pos));
        if (hit != null && hit.getType() == HitResult.Type.MISS) {
            Workshop.STATIONS.forget(station);
            return fail("is gone");
        }
        return missed(p);
    }

    private Outcome missed(EntityPlayerMPFake p) {
        int now = p.level().getServer().getTickCount();
        Olympus.LOG.info("event=workshop_missed agent={} at={} ticks={} pause={}", p.getScoreboardName(), pos.toShortString(),
                now - began, Workshop.STATIONS.missed(station, now));
        return fail("is out of reach");
    }

    private Outcome fail(String why) {
        detail = "the crew's " + name() + " at " + pos.toShortString() + " " + why;
        return Outcome.FAILED;
    }

    @Override public String skillName() { return "workshop"; }
    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return walk == null || walk.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        claims.release(this);
    }
}
