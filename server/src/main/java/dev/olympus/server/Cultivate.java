package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Flatten a visible path tile or hoe and sow it. Never dig up an existing crop or structure. */
final class Cultivate implements Skill {
    private final Claims claims;
    private final BlockPos soil;
    private final boolean plant;
    private final RiversideGarden.Site reseed;
    private String detail;
    private int tillings;

    Cultivate(Claims claims, BlockPos soil, boolean plant) {
        this(claims, soil, plant, null);
    }

    static Cultivate reseed(Claims claims, BlockPos plot, RiversideGarden.Site field) {
        if (!field.plots().contains(plot)) throw new IllegalArgumentException("Outside the garden");
        return new Cultivate(claims, plot.below(), true, field);
    }

    private Cultivate(Claims claims, BlockPos soil, boolean plant, RiversideGarden.Site reseed) {
        this.claims = claims;
        this.soil = soil;
        this.plant = plant;
        this.reseed = reseed;
        detail = plant ? "tilling" : "laying path";
    }

    static int tool(EntityPlayerMPFake player, boolean plant, int uses) {
        for (int i = 0; i < 36; ++i) {
            var stack = player.getInventory().getItem(i);
            if (stack.is(plant ? ItemTags.HOES : ItemTags.SHOVELS)
                    && stack.getMaxDamage() - stack.getDamageValue() >= uses) return i;
        }
        return -1;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        var level = player.level();
        var above = soil.above();
        if (!Farm.ready(player) || !player.onGround() || !Protection.permits(player, soil)
                || !Protection.permits(player, above) || !claims.acquire(player, soil, this)
                || !claims.acquire(player, above, this)) return fail("plot unavailable");
        var top = Vec3.atBottomCenterOf(soil).add(0, .93, 0);
        var hit = Sight.aim(player, soil, top);
        // A neighboring crop or the path can obscure the middle of a low tile.
        for (var side : Direction.Plane.HORIZONTAL) {
            if (hit != null && hit.getDirection() == Direction.UP) break;
            hit = Sight.aim(player, soil, top.add(side.getUnitVec3().scale(.24)));
        }
        if (hit == null || hit.getDirection() != Direction.UP || !level.getBlockState(above).isAir()
                || Place.occupied(player, above)) {
            return fail("top of soil obstructed");
        }
        var base = level.getBlockState(soil);
        if (reseed != null && (!reseed.established(player, claims)
                || claims.inYard(above) || claims.inYard(soil) || claims.building(above) || claims.building(soil)))
            return fail("garden changed");
        int seeds = Farm.slot(player, Items.WHEAT_SEEDS);
        if (plant && seeds < 0) return fail("need wheat seeds");
        // A dry plot can revert to dirt in the tick between tilling and sowing.
        // Pay for one more hoe use on this same, still bare and leased tile.
        if (tillings > 0 && !base.is(Blocks.FARMLAND)
                && (tillings >= 2 || !base.is(Blocks.DIRT))) return fail("soil changed");
        if (plant && base.is(Blocks.FARMLAND)) {
            int before = player.getInventory().countItem(Items.WHEAT_SEEDS);
            if (!Craft.select(player, seeds) || !player.mayUseItemAt(above, Direction.UP, player.getMainHandItem())) {
                return fail("cannot sow");
            }
            UseBlock.click(player, hit);
            if (!level.getBlockState(above).is(Blocks.WHEAT)
                    || player.getInventory().countItem(Items.WHEAT_SEEDS) != before - 1) return fail("sowing unconfirmed");
            detail = "planted wheat";
            return Outcome.SUCCESS;
        }
        if (!plant && base.is(Blocks.DIRT_PATH)) return Outcome.SUCCESS;
        if (!base.is(Blocks.GRASS_BLOCK) && !base.is(Blocks.DIRT)) return fail("requires grass or dirt");
        if (!Craft.select(player, tool(player, plant, 1))
                || !player.mayUseItemAt(soil, Direction.UP, player.getMainHandItem())) return fail("need a working tool");
        UseBlock.transform(player, hit);
        if (!level.getBlockState(soil).is(plant ? Blocks.FARMLAND : Blocks.DIRT_PATH)) return fail("tool use unconfirmed");
        if (plant) {
            tillings++;
            detail = "planting wheat";
            return Outcome.RUNNING;
        }
        detail = "laid path";
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake player) { claims.release(this); }
}
