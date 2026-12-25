package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Cut the combs out of one full bee nest. A campfire on the ground below it keeps the bees calm, as every beekeeper does it.
 * The fire comes away again afterwards and leaves its charcoal.
 */
final class HoneyShear extends JobSteps {
    /** The smoke of a campfire reaches this far up. */
    private static final int SMOKE = 5;
    private final Claims claims;
    private final BlockPos nest;
    private final Vec3 point;
    private BlockPos fire;
    private boolean cut, cleared;
    private int before, waits, tries, looks;

    HoneyShear(Claims claims, OutcropSight.Find nest) {
        this.claims = claims;
        this.nest = nest.pos();
        point = nest.point();
    }

    @Override String name() { return "taking honeycomb"; }

    /** A comb that cannot be walked to, or a fire that will not come away, does not spoil the rest. */
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) { return cut; }

    private Skill lost(EntityPlayerMPFake p, String why) {
        Olympus.LOG.info("event=honey_lost agent={} nest={} from={} reason=\"{}\"", p.getScoreboardName(), nest.toShortString(), p.blockPosition().toShortString(), why);
        return fail(why);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || !p.onGround()) return new BuildRow.Settle();
        if (cut) {
            if (!cleared && fire != null && p.level().getBlockState(fire).is(Blocks.CAMPFIRE)) {
                cleared = true;
                return new FieldCut(claims, Excavate.worked(claims, fire, p.level().getBlockState(fire)), p, Items.CHARCOAL).chance();
            }
            // Three combs fall out of the nest and lie below it, where the fire was.
            if (++waits < 12) return new BuildRow.Settle();
            ItemEntity nearest = null;
            if (looks++ < 6) for (var comb : p.level().getEntitiesOfClass(ItemEntity.class, new AABB(nest).inflate(4, 6, 4),
                    d -> d.isAlive() && d.getItem().is(Items.HONEYCOMB) && Recovery.visible(p, d)))
                if (nearest == null || p.distanceToSqr(comb) < p.distanceToSqr(nearest)) nearest = comb;
            if (nearest == null) return p.getInventory().countItem(Items.HONEYCOMB) > before ? null : lost(p, "the combs fell out of reach");
            waits = 0;
            return new Walk(nearest.blockPosition(), .6);
        }
        if (++tries > 12) return lost(p, "no way to calm the bees");
        var state = p.level().getBlockState(nest);
        if (!StudioHarvest.wild(state, "honeycomb")) return lost(p, "the nest is not full any more");
        if (fire == null) return light(p);
        if (!CampfireBlock.isSmokeyPos(p.level(), nest)) return lost(p, "the smoke does not reach the nest");
        int slot = StudioHarvest.shears(p);
        var hit = Sight.aim(p, nest, point);
        for (var side : Direction.values()) if (hit == null)
            hit = Sight.aim(p, nest, Vec3.atCenterOf(nest).add(side.getUnitVec3().scale(.499)));
        if (slot < 0 || hit == null) return lost(p, slot < 0 ? "no shears" : "the nest is out of reach");
        if (!Craft.select(p, slot)) return lost(p, "cannot hold the shears");
        before = p.getInventory().countItem(Items.HONEYCOMB);
        UseBlock.transform(p, hit);
        cut = !StudioHarvest.wild(p.level().getBlockState(nest), "honeycomb");
        return new BuildRow.Settle();
    }

    /** Set the fire on the ground straight below the nest with nothing in between. */
    private Skill light(EntityPlayerMPFake p) {
        for (int down = 1; down <= SMOKE; down++) {
            var spot = nest.below(down);
            var state = p.level().getBlockState(spot);
            if (state.is(Blocks.CAMPFIRE) && state.getValue(CampfireBlock.LIT)) {
                fire = spot;
                // Somebody else's fire stays where it is.
                cleared = true;
                return new BuildRow.Settle();
            }
            if (!state.canBeReplaced() || !state.getFluidState().isEmpty()) break;
            if (p.level().getBlockState(spot.below()).canBeReplaced()) continue;
            if (p.getBoundingBox().intersects(new AABB(spot))) {
                for (var side : Direction.Plane.HORIZONTAL) {
                    var stand = spot.relative(side);
                    if (p.level().getBlockState(stand).getCollisionShape(p.level(), stand).isEmpty()
                            && p.level().getBlockState(stand.below()).isFaceSturdy(p.level(), stand.below(), Direction.UP)) return new Walk(stand, .3);
                }
                return lost(p, "no room beside the nest");
            }
            int slot = Farm.slot(p, Items.CAMPFIRE);
            var hit = Place.support(p, spot, true);
            if (slot < 0 || hit == null || !Protection.permits(p, spot) || !claims.acquire(p, spot, this)) break;
            if (!Craft.select(p, slot)) return lost(p, "cannot hold the campfire");
            UseBlock.click(p, hit);
            var set = p.level().getBlockState(spot);
            if (set.is(Blocks.CAMPFIRE) && set.getValue(CampfireBlock.LIT)) fire = spot;
            claims.release(this);
            return new BuildRow.Settle();
        }
        return lost(p, "no place for a fire under the nest");
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        claims.release(this);
    }
}
