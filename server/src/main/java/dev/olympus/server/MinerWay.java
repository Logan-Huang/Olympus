package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Which way somebody takes up from a mine whose own trail does not lead out. A trail is lost after a fall or a long fight, and the next dig begins a new one
 * right there, in the cave. The crew as a whole knows more ways than one of them, see {@link Footpaths#out}.
 */
final class MinerWay {
    private MinerWay() {}

    /** The way that this one has come begins up here. */
    static boolean leads(EntityPlayerMPFake p, MineTrail trail, BlockPos site) {
        return trail.active() && MinerCall.out(trail.entrance().getY(), site.getY(), TrailWalk.roofed(p, trail.entrance()));
    }

    /** Under something that no stair goes through: not rock, or sand and gravel, which come down when somebody cuts below them. Two looks up at the most. */
    static boolean capped(EntityPlayerMPFake p) {
        if (!CaveAscent.underBank(p)) return true;
        return Excavate.loose(p.level().getBlockState(Sight.ray(p, p.getEyePosition().add(0, 9, 0), 9, net.minecraft.world.level.ClipContext.Fluid.ANY).getBlockPos()));
    }

    /** Down there and under a roof. One look up at the most. */
    static boolean below(EntityPlayerMPFake p, BlockPos site) {
        return MinerCall.below(p.getBlockY(), site.getY(), p.level().getBrightness(net.minecraft.world.level.LightLayer.SKY, p.blockPosition()), () -> CaveAscent.underBank(p));
    }

    /**
     * The climb for somebody who is called up to this site, or null when the trail is the way. It is then the one of the crew, unless their own leads out.
     * First the shortest way that anybody has walked from here to the open. Without one the highest place that is known, a stair of their own towards the site,
     * and in turns with that the stairs in sight.
     * @param before calls without headway before this one
     */
    static Skill next(EntityPlayerMPFake p, Tasks tasks, MineTrail trail, BlockPos site, int before) {
        if (leads(p, trail, site) || !below(p, site)) return null;
        long began = System.nanoTime();
        int y = p.getBlockY();
        var way = TrailWalk.out(p, site.getY() - MinerCall.DEEP);
        int top = way.steps().isEmpty() ? y : way.steps().getLast().y();
        Skill climb = null;
        String by = "trail";
        if (way.out() && before < 3) {
            trail.guide(way.steps());
            by = "known way";
        } else if (before == 0 && top >= y + MinerCall.HIGHER && (!trail.active() || top > trail.entrance().getY())) {
            trail.guide(way.steps());
            by = "known way to a higher place";
        } else if (before > 0 || !trail.active() || trail.entrance().getY() < y + MinerCall.HIGHER) {
            climb = before % 2 == 0 ? CaveAscent.rescue(p, tasks, toward(p.blockPosition(), site) + before / 2, true) : null;
            by = climb != null ? "own stair" : "stairs in sight";
            if (climb == null) climb = LoadedReturn.passage(tasks, site, true).fromTunnel(trail.tunnelSide()).orUp();
        }
        log(p, by, way, trail, before, began);
        return climb;
    }

    /** The own trail is broken for good at its last tread. Nobody is led there any more, and the trail becomes another way that somebody has walked, if there is one. */
    static boolean around(EntityPlayerMPFake p, MineTrail trail, BlockPos broken) {
        long began = System.nanoTime();
        // A mate on it goes away again, and then it is as good as before.
        if (broken != null && !taken(p, broken)) TrailWalk.broken(p, broken);
        var way = TrailWalk.out(p, HomeStores.SURFACE, broken);
        if (!way.out() || way.steps().size() < 2) return false;
        trail.guide(way.steps());
        log(p, "another known way", way, trail, 0, began);
        return true;
    }

    /** Another player stands on this tread or on the edge of it. */
    private static boolean taken(EntityPlayerMPFake p, BlockPos tread) {
        var body = new net.minecraft.world.phys.AABB(tread).expandTowards(0, 1, 0);
        return p.level().players().stream().anyMatch(other -> other != p && other.isAlive() && other.getBoundingBox().intersects(body));
    }

    private static void log(EntityPlayerMPFake p, String by, Footpaths.Way way, MineTrail trail, int before, long began) {
        Olympus.LOG.info("event=miner_way agent={} at={} by=\"{}\" steps={} top={} seen={} known={} entrance={} before={} micros={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                by, way.steps().size(), way.steps().isEmpty() ? "-" : way.steps().getLast().y(), way.seen(), TrailWalk.known(p), trail.active() ? trail.entrance().toShortString() : "-", before,
                (System.nanoTime() - began) / 1_000);
    }

    /** The heading of a stair that ends near the site. One of them led sixty blocks away from it. */
    static int toward(BlockPos at, BlockPos site) {
        int x = site.getX() - at.getX(), z = site.getZ() - at.getZ();
        return (Math.abs(x) > Math.abs(z) ? x > 0 ? Direction.EAST : Direction.WEST : z > 0 ? Direction.SOUTH : Direction.NORTH).get2DDataValue();
    }
}
