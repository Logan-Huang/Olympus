package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

/**
 * Takes one stone out of a dam that shuts the own way home, and looks whether the water behind it has gone. If it has not, the stone goes back at once, and
 * that dam stays shut for everybody. Miners who found their stair dammed cut a way round it for a minute, and mostly the water had long run off.
 */
final class OpenDam implements Skill {
    /** Water needs 5 ticks from one cell into the next. */
    private static final int LOOK = 12, SHUT = 40;
    private static final float HEALTH = 12;
    /** Whoever is this near below would get the water on their head. */
    private static final int BELOW = 10;

    private final Claims claims;
    private final BlockPos pos;
    private final Excavate cut;
    private FacePlace stone;
    private int looked, shutting;
    private boolean open, wet;
    private String detail;

    private OpenDam(Claims claims, BlockPos pos, Excavate cut) {
        this.claims = claims;
        this.pos = pos;
        this.cut = cut;
        detail = "looking behind the dam at " + pos.toShortString();
    }

    /** Null when this stone has to stay where it is. */
    static OpenDam at(EntityPlayerMPFake p, Claims claims, BlockPos pos) {
        int now = p.level().getServer().getTickCount();
        var state = p.level().getBlockState(pos);
        var aim = Vec3.atCenterOf(pos);
        if (p.level() != p.level().getServer().overworld() || !claims.dams.opens(pos, p.getUUID(), now) || p.getHealth() < HEALTH || p.isInWater() || FacePlace.slot(p, FacePlace.FILLER) < 0
                || !Excavate.breachable(state) || Excavate.ore(state) || claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)
                || LavaWatch.visible(p, pos, 1) != null || below(p) || !Sight.hits(Sight.ray(p, aim, 4, ClipContext.Fluid.ANY), pos)) return null;
        claims.dams.opening(pos, p.getUUID(), now);
        return new OpenDam(claims, pos, Excavate.breach(claims, pos, state, aim).waste());
    }

    /** One look at every player. The crew knows where its people are. */
    private static boolean below(EntityPlayerMPFake p) {
        for (var mate : p.level().players()) {
            double down = p.getY() - mate.getY();
            if (mate != p && mate.isAlive() && down > -0.5 && down <= BELOW && Math.hypot(mate.getX() - p.getX(), mate.getZ() - p.getZ()) <= BELOW) return true;
        }
        return false;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!open) {
            var result = cut.tick(p);
            if (result != Outcome.SUCCESS) {
                if (result == Outcome.FAILED) detail = cut.detail();
                return result;
            }
            cut.stop(p);
            open = true;
        }
        Survival.inputs(p).stopMovement();
        if (!wet && comes(p)) {
            wet = true;
            claims.dams.holds(pos);
        }
        if (wet) return shut(p);
        if (++looked < LOOK) return Outcome.RUNNING;
        claims.dams.gone(pos);
        Olympus.LOG.info("event=dam_opened agent={} at={} stone={}", p.getScoreboardName(), p.blockPosition().toShortString(), pos.toShortString());
        return Outcome.SUCCESS;
    }

    private boolean comes(EntityPlayerMPFake p) {
        return p.isInWater() || Sight.hits(Sight.ray(p, Vec3.atCenterOf(pos), Sight.RANGE, ClipContext.Fluid.ANY), pos)
                || LavaWatch.water(p, pos) != null || LavaWatch.exposed(p, pos) != null;
    }

    private Outcome shut(EntityPlayerMPFake p) {
        if (stone == null) stone = p.level().getBlockState(pos).isAir() ? FacePlace.against(p, pos) : FacePlace.into(p, pos);
        var result = stone == null ? Outcome.FAILED : stone.tick(p);
        if (result == Outcome.RUNNING) return result;
        stone = null;
        if (result == Outcome.FAILED && ++shutting < SHUT) return Outcome.RUNNING;
        if (result == Outcome.SUCCESS) claims.dams.laid(pos, true, p.level().getServer().getTickCount());
        Olympus.LOG.info("event=dam_holds agent={} at={} stone={} shut={} ticks={}", p.getScoreboardName(), p.blockPosition().toShortString(), pos.toShortString(),
                result == Outcome.SUCCESS, shutting);
        detail = "flooded turn";
        return Outcome.FAILED;
    }

    /** With the stone out every tick looks afresh, so there is nothing to lose. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return open || cut.yieldForRetreat(p); }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) { cut.stop(p); }
}
