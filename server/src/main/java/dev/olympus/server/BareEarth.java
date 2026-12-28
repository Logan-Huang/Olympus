package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/**
 * Whoever wants the earth under or behind grass strikes the grass away first, a blow for each tuft on the line, and then digs. The ground itself shows between the
 * blades, see {@link Sight#throughGrass}. On a meadow with grass on 45 of 100 blocks people found 0 to 4 blocks of earth from where they stood, and ten trips brought six.
 */
final class BareEarth implements Skill {
    /** So many tufts for one block. Then another block is quicker. */
    static final int MOST = 3;
    private final Claims claims;
    private final BlockPos at;
    private final Skill cut;
    private SchematicBreak blow;
    private int blows, next = Integer.MIN_VALUE;
    private boolean bare;

    BareEarth(Claims claims, BlockPos at, Skill cut) {
        this.claims = claims;
        this.at = at;
        this.cut = cut;
    }

    /** The grass that a click on this block would meet first, or null. */
    static BlockPos tuft(EntityPlayerMPFake p, BlockPos at) {
        var hit = Sight.ray(p, SchematicSupply.top(at));
        return hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.getBlockPos().equals(at)
                || !NavigationTerrain.cover(p.level().getBlockState(hit.getBlockPos())) ? null : hit.getBlockPos().immutable();
    }

    /** Nobody's garden, and within reach of the hand. */
    static boolean wild(EntityPlayerMPFake p, Claims claims, BlockPos tuft) {
        return Protection.permits(p, tuft) && !claims.building(tuft) && !claims.inYard(tuft) && p.isWithinBlockInteractionRange(tuft, 0);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (bare) return cut.tick(p);
        int now = p.level().getServer().getTickCount();
        if (blow == null) {
            if (now < next) return Outcome.RUNNING;
            var tuft = tuft(p, at);
            if (tuft == null) {
                bare = true;
                return cut.tick(p);
            }
            if (++blows > MOST || !wild(p, claims, tuft)) return Outcome.FAILED;
            blow = new SchematicBreak(claims, tuft).snowOnly();
        }
        var result = blow.tick(p);
        if (result == Outcome.RUNNING) return result;
        blow.stop(p);
        next = now + blow.rest();
        blow = null;
        return result == Outcome.FAILED ? result : Outcome.RUNNING;
    }

    @Override public String detail() { return bare ? cut.detail() : "striking away the grass at " + at.toShortString(); }
    @Override public String skillName() { return cut.skillName(); }
    @Override public boolean canResumeAway() { return cut.canResumeAway(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return bare ? cut.yieldForRetreat(p) : blow == null || blow.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (blow != null) blow.stop(p);
        blow = null;
        cut.stop(p);
    }
}
