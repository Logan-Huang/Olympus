package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Set;

/**
 * Before the first stair a miner with nothing to eat goes back to cows the crew saw close by. The report only says where to
 * walk. What it takes there has to be in plain sight and pass every check of an ordinary hunt.
 */
final class HerdWalk extends JobSteps {
    static final int RANGE = 72;
    /** Nobody sets out late in the day. */
    static final long LATEST = 9000;
    private static final int LOOK = 20;
    /** A chicken or a rabbit is not worth the walk. */
    private static final Set<String> SPECIES = Set.of("cow", "pig", "sheep");

    private final Claims claims;
    private final Settlement town;
    private final BlockPos herd;
    private Hunt hunt;
    private boolean walked, taken, gone;
    private int looked = -LOOK;

    private HerdWalk(Claims claims, Settlement town, BlockPos herd) {
        this.claims = claims;
        this.town = town;
        this.herd = herd;
    }

    static HerdWalk start(EntityPlayerMPFake p, Claims claims, Settlement town) {
        if (Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= LATEST || p.level() != p.level().getServer().overworld()
                || !p.onGround() || p.getHealth() < 14 || !Hunt.axe(p) || CaveAscent.underBank(p)) return null;
        int x = p.getBlockX(), z = p.getBlockZ();
        var lead = claims.herds.lead(x, z, x, z, RANGE, p.level().getGameTime(), SPECIES, List.of(), false);
        if (lead == null) return null;
        var at = new BlockPos(lead.x(), lead.y(), lead.z());
        if (Protection.blocked(p.level(), at) || claims.inYard(at) || claims.building(at)
                || !p.level().getWorldBorder().isWithinBounds(at)) return null;
        Olympus.LOG.info("event=herd_walk agent={} species={} adults={} at={} distance={}", p.getScoreboardName(), lead.species(),
                lead.count(), at.toShortString(), Math.round(lead.distance(x, z)));
        return new HerdWalk(claims, town, at);
    }

    @Override String name() { return gone ? "the herd has moved on" : "going back to a herd"; }

    /** Like every other hunt it ends the moment fighting is switched off. */
    @Override public String skillName() { return "hunt"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (taken) return null;
        if (hunt == null) hunt = Hunt.forMine(p, claims, town);
        if (hunt != null) {
            taken = true;
            return hunt;
        }
        if (walked) {
            // Animals wander. That is nobody's mistake, and the rest of the kit is still to be packed.
            claims.herds.checked(herd.getX(), herd.getZ(), p.level().getGameTime());
            gone = true;
            return null;
        }
        walked = true;
        return Trek.toward(herd, 12).wild(claims).until(() -> sighted(p));
    }

    private boolean sighted(EntityPlayerMPFake p) {
        int tick = p.level().getServer().getTickCount();
        if (hunt != null || tick - looked < LOOK || !p.onGround()) return hunt != null;
        looked = tick;
        hunt = Hunt.forMine(p, claims, town);
        return hunt != null;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        if (hunt != null) hunt.stop(p);
    }
}
