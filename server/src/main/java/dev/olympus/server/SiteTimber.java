package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SpruceNursery.Check;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.function.BiFunction;
import java.util.function.Predicate;

/** Put spare saplings to work on an observed patch outside the construction margin. */
final class SiteTimber extends JobSteps {
    private final Claims claims;
    private final BlockPos patch;
    private final String wood;
    private final Replant plant;
    private final SpruceNursery nursery;
    private SpruceNursery.Root visit;
    private Check observed = Check.UNSEEN;
    private Gather harvest;
    private int stage, doses, crafts, beforeHarvest;

    private SiteTimber(Claims claims, BlockPos patch, String wood, Replant plant,
                       SpruceNursery nursery, SpruceNursery.Root visit) {
        this.claims=claims;
        this.patch=patch;
        this.wood=wood;
        this.plant=plant;
        this.nursery=nursery;
        this.visit=visit;
    }

    static SiteTimber find(Claims claims, EntityPlayerMPFake p, String wood, int tick) {
        return find(claims, p, wood, tick, null);
    }

    static SiteTimber find(Claims claims, EntityPlayerMPFake p, String wood, int tick, SpruceNursery nursery) {
        return find(claims, p, wood, tick, nursery, true);
    }

    /** @param far as far as 32 blocks for the ground, for a wood that nobody has found. Beside a grove of it a sapling is not worth more than the 16 around the feet */
    static SiteTimber find(Claims claims, EntityPlayerMPFake p, String wood, int tick, SpruceNursery nursery, boolean far) {
        if (!wood.equals("oak") && !wood.equals("birch") && !wood.equals("spruce")) return null;
        int spare = Procure.stock(p, wood + "_sapling");
        if (spare < 1 || p.level() != p.level().getServer().overworld()) return null;
        var patch = patch(p.blockPosition(), tick + 137 * p.getId(), claims::sighted, pos ->
                !claims.inYard(pos) && !claims.building(pos) && !claims.besideHouse(pos, Replant.HOUSE) && Protection.permits(p, pos), far);
        if (patch == null) return null;
        var planting = Replant.nursery(claims, wood, patch);
        if (planting == null) return null;
        planting.keep(spare - 1);
        if (!wood.equals("spruce")) nursery = null;
        var visit = nursery == null ? null : nursery.start(tick);
        if (nursery != null && visit == null) return null;
        return new SiteTimber(claims, patch, wood, planting, nursery, visit);
    }

    static SiteTimber revisit(Claims claims, EntityPlayerMPFake p, SpruceNursery nursery, int now) {
        if (!Farm.ready(p) || p.getFoodData().getFoodLevel() < 7 || p.level() != p.level().getServer().overworld())
            return null;
        var visit = nursery.due(now, p.blockPosition());
        if (visit == null) return null;
        var pos = visit.pos();
        if (claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos)) {
            nursery.finish(visit, now, Check.GONE, null);
            return null;
        }
        return new SiteTimber(claims, pos, "spruce", null, nursery, visit);
    }

    // A wide terrace can fill the entire inner 33 x 33 square. Split the same
    // 80 observations between nearby ground and the land beyond its margin.
    static BlockPos patch(BlockPos feet, int turn, BiFunction<Integer,Integer,LiveTerrain.Cell> seen,
                          Predicate<BlockPos> permitted) {
        return patch(feet, turn, seen, permitted, true);
    }

    static BlockPos patch(BlockPos feet, int turn, BiFunction<Integer,Integer,LiveTerrain.Cell> seen,
                          Predicate<BlockPos> permitted, boolean far) {
        for (int i = 0; i < 80; i++) {
            int width = i < 24 || !far ? 33 : 65;
            int j = Math.floorMod(turn + i * 743, width * width);
            var cell = seen.apply(feet.getX() + j % width - width / 2, feet.getZ() + j / width - width / 2);
            if (cell == null) continue;
            int dy = switch (cell.block()) {
                case "snow" -> 0;
                case "dirt","grass_block","podzol" -> 1;
                default -> -1;
            };
            if (dy < 0) continue;
            var pos = new BlockPos(cell.x(), cell.y() + dy, cell.z());
            if (Math.abs(pos.getY() - feet.getY()) > 14 || !permitted.test(pos)) continue;
            // Replant checks the complete buffer, soil, headroom and sight again on arrival.
            if (permitted.test(pos.offset(-3,0,-3)) && permitted.test(pos.offset(3,0,-3))
                    && permitted.test(pos.offset(-3,0,3)) && permitted.test(pos.offset(3,0,3))) return pos;
        }
        return null;
    }

    @Override String name() { return "growing local "+wood; }

    /** Nothing is felled yet. The sapling may stay in the pack or in the ground as it is. */
    boolean growing() { return stage<3; }
    String log() { return wood + "_log"; }

    private BlockPos root() { return plant == null ? patch : plant.plantedAt(); }

    // A spruce skirt can block the last two steps to the sapling. On level
    // ground four blocks still leave the log centre within Gather's 4.3 reach.
    // Arrival only permits a fresh sight and interaction-range check below.
    static double approachRadius(boolean revisit) { return revisit ? 4.0 : 2.6; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || p.getFoodData().getFoodLevel()<7 || p.level() != p.level().getServer().overworld())
            return fail("need a break");
        if (stage==0) {
            stage++;
            if (!patch.closerThan(p.blockPosition(),3))
                return new Walk(patch, approachRadius(plant == null)).surfaceTrip(p.blockPosition());
        }
        if (stage==1) {
            stage++;
            if (plant != null) return plant;
        }
        if (stage==3) return null;
        var pos = root();
        if (pos == null || claims.inYard(pos) || claims.building(pos) || !Protection.permits(p,pos)) {
            observed = Check.GONE;
            return fail("sapling unavailable");
        }
        observed = SpruceNursery.check(wood, p.onGround() && p.isWithinBlockInteractionRange(pos,0)
                && Sight.spots(p,pos), () -> net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(p.level().getBlockState(pos).getBlock()).getPath());
        if (observed == Check.UNSEEN) return fail("sapling out of sight");
        if (observed == Check.GONE) return fail("sapling changed");
        if (observed == Check.GROWN) {
            stage++;
            beforeHarvest = Procure.stock(p, wood + "_log");
            harvest = Gather.nursery(claims, pos, wood, Procure.stock(p, wood + "_sapling"));
            return harvest;
        }
        if (plant == null || doses>=6) return null;
        int slot=Farm.slot(p,Items.BONE_MEAL);
        if (slot<0) return crafts++<2 && Farm.slot(p,Items.BONE)>=0 ? new Craft("bone_meal",1) : null;
        var hit=Sight.aim(p,pos,Vec3.atCenterOf(pos));
        if (hit == null || !claims.tree(p, pos, this)) return fail("sapling unavailable");
        try {
            if (!Craft.select(p,slot) || !p.getMainHandItem().is(Items.BONE_MEAL)
                    || !p.mayUseItemAt(pos,hit.getDirection(),p.getMainHandItem())) return fail("sapling unavailable");
            int count=p.getInventory().countItem(Items.BONE_MEAL);
            UseBlock.click(p,hit);
            if (p.getInventory().countItem(Items.BONE_MEAL)!=count-1) return fail("fertilizer not used");
        } finally {
            claims.release(this);
        }
        doses++;
        return new BuildRow.Settle();
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Gather harvest) {
            int gained = Math.min(harvest.collected(), Procure.stock(p, wood + "_log") - beforeHarvest);
            if (gained > 0) Olympus.LOG.info("event=nursery_harvest agent={} wood={} gained={} at={}",
                    p.getScoreboardName(), wood, gained, root().toShortString());
        }
    }

    @Override public void stop(EntityPlayerMPFake p) {
        try {
            super.stop(p);
        } finally {
            claims.release(this);
            if (visit != null) {
                var receipt = plant == null ? null : plant.plantedAt();
                if (harvest != null && harvest.nurseryCut()) {
                    observed = Check.CUT;
                    receipt = harvest.nurseryReplacement();
                }
                nursery.finish(visit, p.level().getServer().getTickCount(), observed, receipt);
                visit = null;
            }
        }
    }
}
