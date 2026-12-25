package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.squid.GlowSquid;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One wild squid that the swimmer sees, and then the ink that floats up from it. {@link Swim} does the swimming. */
final class SquidPrey {
    /** How far out a squid is worth the swim, how deep below its surface, and how long one chase and one gathering take. */
    static final int RANGE = 14, DEPTH = 8, CHASE = 600, GATHER = 160;
    private final Squid squid;
    private final int before;
    private Vec3 fell;
    private int ticks, gathering;

    private SquidPrey(Squid squid, int before) {
        this.squid = squid;
        this.before = before;
    }

    private static boolean wild(EntityPlayerMPFake p, Squid squid) {
        return !(squid instanceof GlowSquid) && squid.isAlive() && !squid.isBaby() && !squid.isPersistenceRequired() && !Hostiles.protectedEntity(squid)
                && squid.isInWater() && !squid.isInvisibleTo(p) && Protection.permits(p, squid.blockPosition()) && p.hasLineOfSight(squid);
    }

    /** The nearest squid in clear water in front of the bank. Tells the crew where squid are on the way. */
    static Swim find(EntityPlayerMPFake p, Claims claims) {
        if (p.getHealth() <= 12 || p.getFoodData().getFoodLevel() <= 8 || p.getAirSupply() < SwimPlan.MAX_AIR) return null;
        Squid best = null;
        for (var squid : look(p, claims, RANGE)) {
            if (Math.abs(squid.getY() - p.getY()) > DEPTH || best != null && p.distanceToSqr(squid) >= p.distanceToSqr(best)) continue;
            best = squid;
        }
        if (best == null) return null;
        var swim = Swim.chase(new SquidPrey(best, p.getInventory().countItem(Items.INK_SAC)), best.blockPosition());
        return claims.reserveAnimal(best.getUUID(), swim) ? swim : null;
    }

    static java.util.List<Squid> look(EntityPlayerMPFake p, Claims claims, int range) {
        var seen = p.level().getEntitiesOfClass(Squid.class, p.getBoundingBox().inflate(range, 12, range), squid -> wild(p, squid));
        for (var squid : seen) claims.vision.forage.remember("ink_sac", squid.getBlockX(), squid.getBlockY(), squid.getBlockZ(),
                p.level().getServer().getTickCount());
        return seen;
    }

    /** Where to swim now, or null when there is nothing left to do in the water. */
    BlockPos toward(EntityPlayerMPFake p) {
        if (squid.isAlive()) {
            if (++ticks > CHASE || p.getHealth() <= 8 || !Protection.permits(p, squid.blockPosition())
                    || p.distanceToSqr(squid) > (RANGE + 10) * (RANGE + 10) || !squid.isInWater()) return null;
            return BlockPos.containing(squid.getBoundingBox().getCenter());
        }
        if (fell == null || ++gathering > GATHER || p.getInventory().countItem(Items.INK_SAC) > before && gathering > 40) return null;
        ItemEntity nearest = null;
        for (var ink : p.level().getEntitiesOfClass(ItemEntity.class, new AABB(BlockPos.containing(fell)).inflate(6, 10, 6),
                item -> item.isAlive() && item.getItem().is(Items.INK_SAC) && p.hasLineOfSight(item)))
            if (nearest == null || p.distanceToSqr(ink) < p.distanceToSqr(nearest)) nearest = ink;
        return nearest == null ? gathering > 40 ? null : BlockPos.containing(fell) : nearest.blockPosition();
    }

    /** One full swing when the squid is in reach and in front of the swimmer. */
    void strike(EntityPlayerMPFake p) {
        if (!squid.isAlive()) return;
        int slot = MeleeDefense.weapon(p, false);
        if (slot >= 0 && !Craft.select(p, slot)) return;
        if (p.getAttackStrengthScale(0) < 1 || squid.hurtTime > 0 || EntityReach.aim(p, squid) == null) return;
        var last = squid.position();
        p.connection.handleAttack(new ServerboundAttackPacket(squid.getId()));
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (!squid.isAlive()) fell = last;
    }

    String detail() { return fell == null ? "swimming after a squid" : "gathering ink"; }
    int gained(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.INK_SAC) - before; }
}
