package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/**
 * Wheat for packed mud and straw. The first visit digs a hole, pours a bucket of water into it, tills the ground round it and
 * sows every second row; {@link CrewFields} remembers the place. A later one cuts what is ripe, sows it again and gathers the
 * sheaves. Nobody waits beside it.
 */
final class WheatField implements Skill {
    private enum Step { FIND, DIG, POUR, WORK, GATHER }
    /** Places judged in one tick, and how far round the worker they lie. */
    private static final int LOOKS = 2, AROUND = 16;
    private static final List<BlockPos> CELLS = BlockPos.betweenClosedStream(-AROUND / 2, 0, -AROUND / 2, AROUND / 2, 0, AROUND / 2)
            .map(cell -> new BlockPos(cell.getX() * 2, 0, cell.getZ() * 2))
            .sorted(Comparator.comparingDouble(cell -> cell.distSqr(BlockPos.ZERO))).toList();
    private final Tasks tasks;
    private final Claims claims;
    private final BlockPos from, to;
    private final CropBlock wheat = (CropBlock) Blocks.WHEAT;
    private final boolean fresh;
    private Step step;
    private boolean again;
    private Skill child;
    private BlockPos water;
    private int cursor, tile, walks, ticks, wait, misses, looks, pause, tilled, sown, cut, standing;
    private String detail;

    /** {@code field} is the water of one that the crew has already, or null for a new one. */
    WheatField(Tasks tasks, BlockPos field, BlockPos from, BlockPos to) {
        this.tasks = tasks;
        this.claims = tasks.claims();
        this.from = from;
        this.to = to;
        fresh = field == null;
        water = field;
        step = fresh ? Step.FIND : Step.WORK;
        detail = fresh ? "looking for level ground for a wheat field" : "walking to the crew's wheat field";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 9000 || !p.isAlive()) return end(p, "interrupted");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            var last = child.detail();
            child = null;
            if (result == Outcome.FAILED && ++misses > 12) return end(p, "the field is out of reach · " + last);
            return Outcome.RUNNING;
        }
        if (pause-- > 0) return Outcome.RUNNING;
        if (!p.onGround() || !Farm.ready(p) || p.containerMenu != p.inventoryMenu) return ++wait > 200 ? end(p, "no steady footing") : Outcome.RUNNING;
        wait = 0;
        if (water != null && (!Protection.permits(p, water) || claims.inYard(water) || claims.building(water)
                // The floor under the water stands for the field. The hole itself belongs to the one who digs it.
                || !claims.acquire(p, water.below(), this))) return end(p, "the field is taken");
        return switch (step) {
            case FIND -> find(p);
            case DIG -> dig(p);
            case POUR -> pour(p);
            case WORK -> work(p);
            case GATHER -> gather(p);
        };
    }

    private Outcome walk(BlockPos to, double radius) {
        child = new Walk(to, radius).overFields();
        return Outcome.RUNNING;
    }

    private static Vec3 top(BlockPos soil) { return Vec3.atBottomCenterOf(soil).add(0, .92, 0); }
    /** What the worker stands on. Wet earth is a little lower than the ground round it. */
    private static BlockPos under(EntityPlayerMPFake p) { return BlockPos.containing(p.getX(), p.getY() - .01, p.getZ()); }
    private BlockPos soil(WheatRows.Tile tile) { return water.offset(tile.x(), 0, tile.z()); }

    /** Earth under the open sky that shows from here, with nothing on it but grass. */
    private boolean open(EntityPlayerMPFake p, BlockPos soil) {
        var hit = Sight.soil(p, top(soil));
        if (hit == null || !Sight.hits(hit, soil) || hit.getDirection() != Direction.UP) return false;
        var state = p.level().getBlockState(soil);
        var above = p.level().getBlockState(soil.above());
        return (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)) && (above.isAir() || NavigationTerrain.cover(above));
    }

    /** Level ground outside the site and away from every house, with whole ground on all four sides of the water. */
    private boolean fits(EntityPlayerMPFake p, BlockPos middle) {
        if (from != null && SchematicSupply.near(middle, from, to, WheatRows.REACH + 6) || !claims.outsideFrontage(middle, WheatRows.REACH + 3)) return false;
        if (!open(p, middle)) return false;
        for (var side : Direction.Plane.HORIZONTAL) if (!open(p, middle.relative(side))) return false;
        int good = 0, bad = 0;
        for (var tile : WheatRows.TILES) if (tile.sown()) {
            var soil = middle.offset(tile.x(), 0, tile.z());
            boolean fine = open(p, soil) && Protection.permits(p, soil) && !claims.inYard(soil) && !claims.building(soil);
            if (fine) good++; else if (++bad > WheatRows.PLANTS - WheatRows.LEAST) return false;
        }
        return good >= WheatRows.LEAST;
    }

    private Outcome find(EntityPlayerMPFake p) {
        var here = p.blockPosition().below();
        for (int n = 0; n < LOOKS && cursor < CELLS.size() * 3; n++, cursor++) {
            var middle = here.offset(CELLS.get(cursor / 3)).above(cursor % 3 == 0 ? 0 : cursor % 3 == 1 ? 1 : -1);
            if (!fits(p, middle)) continue;
            water = middle.immutable();
            step = Step.DIG;
            detail = "laying out a wheat field at " + water.toShortString();
            return Outcome.RUNNING;
        }
        if (cursor < CELLS.size() * 3) return Outcome.RUNNING;
        cursor = 0;
        var away = ++looks > 4 || from == null ? null : SchematicSupply.away(p, from, to, 8 + 8 * looks);
        if (away == null) return end(p, "no level ground for a wheat field");
        child = away;
        return Outcome.RUNNING;
    }

    private boolean source(EntityPlayerMPFake p) {
        var state = p.level().getBlockState(water);
        return state.is(Blocks.WATER) && state.getFluidState().isSource();
    }

    private Outcome dig(EntityPlayerMPFake p) {
        // Beside the hole and not over it.
        if (p.blockPosition().distManhattan(water.above()) != 1) {
            for (var side : Direction.Plane.HORIZONTAL) if (open(p, water.relative(side)) && ++walks < 6) return walk(water.relative(side).above(), .4);
            return end(p, "cannot stand beside the water hole");
        }
        for (var at : new BlockPos[] {water.above(), water}) {
            var state = p.level().getBlockState(at);
            if (state.isAir()) continue;
            if (!at.equals(water) && !NavigationTerrain.cover(state)) return end(p, "the ground has changed");
            child = new Excavate(claims, at, state, at.equals(water) ? top(at) : Vec3.atBottomCenterOf(at).add(0, .1, 0));
            return Outcome.RUNNING;
        }
        if (!p.level().getBlockState(water.below()).isFaceSturdy(p.level(), water.below(), Direction.UP)) return end(p, "hollow ground");
        step = Step.POUR;
        return Outcome.RUNNING;
    }

    private Outcome pour(EntityPlayerMPFake p) {
        if (source(p)) {
            // From here on it is a field, whoever finishes it.
            CrewFields.of(p.level().getServer()).set(water, CrewFields.WHEAT, p.level().getGameTime() + WheatRows.AGAIN);
            step = Step.WORK;
            misses = 0;
            return Outcome.RUNNING;
        }
        int bucket = Farm.slot(p, Items.WATER_BUCKET);
        var hit = Sight.aim(p, water.below(), Vec3.atBottomCenterOf(water.below()).add(0, .98, 0));
        if (bucket < 0 || hit == null || hit.getDirection() != Direction.UP || !Craft.select(p, bucket)
                || Sight.aim(p, water.below(), Vec3.atBottomCenterOf(water.below()).add(0, .98, 0)) == null) return end(p, "cannot pour the water");
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        pause = 4;
        return source(p) || ++misses < 4 ? Outcome.RUNNING : end(p, "the water would not stay");
    }

    /** One tile after the other: cut it, till it, sow it. A tile that cannot be reached is left out. */
    private Outcome work(EntityPlayerMPFake p) {
        if (tile >= WheatRows.TILES.size()) return over(p);
        var next = WheatRows.TILES.get(tile);
        var soil = soil(next);
        detail = (fresh ? "sowing wheat · " + sown : "cutting wheat · " + cut) + " · row " + (next.x() + WheatRows.REACH + 1) + "/9";
        if (soil.distSqr(under(p)) > 3 * 3 && walks < 3) {
            walks++;
            // The rows between the plants are free. The middle one has the water in it.
            var tread = next.x() == 0 && Math.abs(next.z()) < 2 ? soil.offset(0, 0, next.z() < 0 ? -1 : 1) : !next.sown() ? soil : next.x() == 1 ? soil.east() : soil.west();
            return walk(tread.above(), 1.2);
        }
        var plant = p.level().getBlockState(soil.above());
        if (plant.is(Blocks.WHEAT)) return next.sown() && wheat.isMaxAge(plant) ? cut(p, soil.above(), plant) : done(true);
        if (!plant.isAir()) {
            var aim = Vec3.atBottomCenterOf(soil.above()).add(0, .1, 0);
            if (!NavigationTerrain.cover(plant) || Sight.aim(p, soil.above(), aim) == null || walks > 5) return done(false);
            walks++;
            child = new Excavate(claims, soil.above(), plant, aim);
            return Outcome.RUNNING;
        }
        var state = p.level().getBlockState(soil);
        if (state.is(Blocks.FARMLAND)) {
            if (!next.sown() || Farm.slot(p, Items.WHEAT_SEEDS) < 0) return done(false);
            return sow(p, soil) ? done(true) : ++walks > 6 ? done(false) : Outcome.RUNNING;
        }
        if (!state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.DIRT) || !Protection.permits(p, soil) || claims.building(soil) || claims.inYard(soil)) return done(false);
        int hoe = Cultivate.tool(p, true, 2);
        // A field that has lost its middle would run dry. What is sown already is still worth a look later.
        if (hoe < 0) return done(false);
        var hit = Sight.aim(p, soil, top(soil));
        if (hit == null || hit.getDirection() != Direction.UP || Place.occupied(p, soil.above()) || !Craft.select(p, hoe)) return ++walks > 6 ? done(false) : Outcome.RUNNING;
        UseBlock.transform(p, hit);
        pause = 3;
        if (p.level().getBlockState(soil).is(Blocks.FARMLAND)) tilled++;
        else if (++walks > 6) return done(false);
        return Outcome.RUNNING;
    }

    private Outcome done(boolean grows) {
        if (grows) {
            standing++;
            misses = 0;
        }
        tile++;
        walks = 0;
        return Outcome.RUNNING;
    }

    private boolean sow(EntityPlayerMPFake p, BlockPos soil) {
        var hit = Sight.aim(p, soil, top(soil));
        if (hit == null || hit.getDirection() != Direction.UP || !Craft.select(p, Farm.slot(p, Items.WHEAT_SEEDS))) return false;
        UseBlock.click(p, hit);
        pause = 3;
        if (!p.level().getBlockState(soil.above()).is(Blocks.WHEAT)) return false;
        sown++;
        return true;
    }

    /** One press takes it down. The sheaves and seeds lie about until the walk through the rows picks them up. */
    private Outcome cut(EntityPlayerMPFake p, BlockPos at, BlockState ripe) {
        var point = Farm.cropAim(p, at);
        var hit = point == null ? null : Sight.aim(p, at, point);
        if (hit == null || !(ripe.getDestroyProgress(p, p.level(), at) >= 1)) return ++walks > 6 ? done(true) : Outcome.RUNNING;
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, at, hit.getDirection(), 0));
        p.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, true);
        if (!p.level().getBlockState(at).isAir()) {
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(Action.ABORT_DESTROY_BLOCK, at, hit.getDirection(), 0));
            return done(true);
        }
        cut++;
        // The same tile again, with its seed.
        walks = 0;
        pause = 3;
        return Outcome.RUNNING;
    }

    private Outcome over(EntityPlayerMPFake p) {
        var fields = CrewFields.of(p.level().getServer());
        // Trampled, dried up or built over. The crew lays out another one.
        if (standing == 0) fields.remove(water);
        else fields.set(water, CrewFields.WHEAT, p.level().getGameTime() + (fresh || cut * 2 >= standing ? WheatRows.GROWTH : WheatRows.AGAIN));
        Olympus.LOG.info("event=wheat_field agent={} water={} tilled={} sown={} cut={} standing={}", p.getScoreboardName(), water.toShortString(), tilled, sown, cut, standing);
        step = Step.GATHER;
        misses = 0;
        looks = 0;
        // What fell last cannot be picked up at once.
        pause = 12;
        return Outcome.RUNNING;
    }

    private Outcome gather(EntityPlayerMPFake p) {
        var lying = cut == 0 || again || misses > 6 || ++looks > 60 || p.getInventory().getFreeSlot() < 0 ? null
                : p.level().getEntitiesOfClass(ItemEntity.class, new AABB(water).inflate(WheatRows.REACH + 2, 2, WheatRows.REACH + 2),
                        d -> d.isAlive() && (d.getItem().is(Items.WHEAT) || d.getItem().is(Items.WHEAT_SEEDS)) && !d.hasPickUpDelay()
                                && Salvage.unclaimed(d) && p.hasLineOfSight(d)).stream()
                        .min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
        if (lying != null) return walk(BlockPos.containing(lying.position().add(0, .3, 0)), .8);
        if (cut > 0 && !again && Farm.slot(p, Items.WHEAT_SEEDS) >= 0) {
            // The seeds came up with the sheaves. Now they go back into the ground.
            again = true;
            tile = walks = standing = misses = 0;
            step = Step.WORK;
            return Outcome.RUNNING;
        }
        detail = cut > 0 ? "cut " + cut + " wheat" : fresh ? "sowed " + sown + " wheat" : "the wheat is not ripe yet";
        return Outcome.SUCCESS;
    }

    private Outcome end(EntityPlayerMPFake p, String reason) {
        detail = reason;
        return sown + cut > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public String skillName() { return "garden"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        claims.release(this);
    }
}
