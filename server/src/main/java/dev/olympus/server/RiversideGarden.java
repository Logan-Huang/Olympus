package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Survey from the shore, then work from the middle aisle. No block conversion during prospecting. */
final class RiversideGarden implements Skill {
    record Site(BlockPos center, Direction river) {
        BlockPos water() { return center.relative(river, 3).below(); }
        BlockPos at(GardenLayout.Tile t) {
            return center.relative(river, t.forward()).relative(river.getClockWise(), t.right());
        }
        List<BlockPos> plots() { return GardenLayout.ROWS.stream().map(this::at).toList(); }

        static Site restore(List<FieldNotes.Point> saved) {
            // Legacy isolated plots are never authority to plant outside a complete layout.
            if (saved.size() != GardenLayout.HOE) return null;
            var positions = saved.stream().map(p -> new BlockPos(p.x(), p.y(), p.z())).toList();
            var first = positions.getFirst();
            for (var dir : Direction.Plane.HORIZONTAL) {
                var site = new Site(first.relative(dir.getOpposite()).relative(dir.getClockWise()), dir);
                if (site.plots().equals(positions)) return site;
            }
            return null;
        }

        boolean irrigated(EntityPlayerMPFake p, Claims claims) {
            var source = water();
            if (!allowed(p, claims, source.above())) return false;
            var point = Vec3.atBottomCenterOf(source).add(river.getUnitVec3().scale(0.26)).add(0, .84, 0);
            var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
            if (!Sight.hits(hit, source) || hit.getDirection() != Direction.UP) return false;
            var state = p.level().getBlockState(source);
            return state.is(Blocks.WATER) && state.getFluidState().isSource();
        }

        boolean established(EntityPlayerMPFake p, Claims claims) {
            if (!irrigated(p, claims)) return false;
            for (int along : new int[]{0, 2, -2}) {
                var path = center.relative(river, along).below();
                if (!allowed(p, claims, path.above()) || !Sight.hits(Sight.ray(p,
                        Vec3.atBottomCenterOf(path).add(0, .92, 0)), path)
                        || !p.level().getBlockState(path).is(Blocks.DIRT_PATH)) return false;
            }
            return true;
        }
    }

    private record Step(BlockPos pos, GardenLayout.Kind kind, Skill action) {}
    private final Claims claims;
    private final Consumer<Site> finished;
    private final ArrayDeque<Site> candidates = new ArrayDeque<>();
    private final Set<BlockPos> witnessed = new HashSet<>();
    private final List<Step> orders = new ArrayList<>();
    private Site site;
    private Walk walk;
    private int ray, checked, done, ticks;
    private BlockPos origin;
    private String detail = "surveying for a clear irrigated 5x5 garden";

    RiversideGarden(Claims claims, Consumer<Site> finished) {
        this.claims = claims;
        this.finished = finished;
    }

    static int seeds(EntityPlayerMPFake p) {
        return p.getInventory().getNonEquipmentItems().stream().filter(s -> s.is(Items.WHEAT_SEEDS)
                && s.getComponentsPatch().isEmpty()).mapToInt(s -> s.getCount()).sum();
    }

    static String trim(EntityPlayerMPFake p) {
        var counts = new HashMap<String, Integer>();
        for (var s : p.getInventory().getNonEquipmentItems()) {
            if (!s.is(ItemTags.WOODEN_SLABS) || !s.getComponentsPatch().isEmpty()) continue;
            var name = LiveSnapshot.item(s);
            if (FramePalette.slab(name) && counts.merge(name, s.getCount(), Integer::sum) >= GardenLayout.TRIM)
                return name;
        }
        return null;
    }

    private static boolean allowed(EntityPlayerMPFake p, Claims claims, BlockPos feet) {
        return !claims.inYard(feet) && !claims.inYard(feet.below())
                && !claims.building(feet) && !claims.building(feet.below())
                && Protection.permits(p, feet) && Protection.permits(p, feet.below());
    }

    private boolean dry(EntityPlayerMPFake p, BlockPos feet) {
        if (!allowed(p, claims, feet)) return false;
        var soil = feet.below();
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(soil).add(0, .99, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, soil) || hit.getDirection() != Direction.UP) return false;
        var base = p.level().getBlockState(soil);
        return (base.is(Blocks.DIRT) || base.is(Blocks.GRASS_BLOCK)) && p.level().getBlockState(feet).isAir()
                && !Place.occupied(p, feet);
    }

    // Eight rays per tick, at most 32 witnessed sources and four orientations per source.
    private Outcome survey(EntityPlayerMPFake p) {
        if (origin == null) origin = BlockPos.containing(p.getX(), Math.round(p.getY()), p.getZ());
        for (int budget = 8; budget > 0 && site == null; budget--) {
            if (!candidates.isEmpty()) {
                site = candidates.removeFirst();
                checked = 0;
                break;
            }
            if (ray >= 11 * 11 || witnessed.size() >= 32) return fail("no open 5x5 bank in view");
            int dx = ray % 11 - 5, dz = ray / 11 - 5;
            ray++;
            var target = origin.offset(dx, -1, dz);
            var point = Vec3.atBottomCenterOf(target).add(Math.signum(dx) * .34, .84, Math.signum(dz) * .34);
            var hit = Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP)
                continue;
            var water = hit.getBlockPos();
            var state = p.level().getBlockState(water);
            if (!state.is(Blocks.WATER) || !state.getFluidState().isSource() || !witnessed.add(water)) continue;
            var options = new ArrayList<Site>();
            for (var river : Direction.Plane.HORIZONTAL) options.add(new Site(water.above().relative(river, -3), river));
            options.sort(java.util.Comparator.comparingDouble(s -> origin.distSqr(s.center)));
            candidates.addAll(options);
        }
        if (site == null) return Outcome.RUNNING;
        for (int i = 0; i < 5 && checked < GardenLayout.TILES.size(); i++) {
            if (!dry(p, site.at(GardenLayout.TILES.get(checked++)))) {
                site = null;
                return Outcome.RUNNING;
            }
        }
        if (checked == GardenLayout.TILES.size()) walk = new Walk(site.center, .18);
        return Outcome.RUNNING;
    }

    private boolean reserve(EntityPlayerMPFake p) {
        var slab = trim(p);
        if (seeds(p) < GardenLayout.SEEDS || slab == null || Cultivate.tool(p, true, GardenLayout.HOE) < 0
                || Cultivate.tool(p, false, GardenLayout.SHOVEL) < 0 || !site.irrigated(p, claims)
                || !claims.acquire(p, site.water(), this)) return false;
        // Fresh full-footprint check and all leases before the first click. Each
        // child already holds its own soil and air when the normal action runs.
        for (var tile : GardenLayout.TILES) {
            var pos = site.at(tile);
            if (!dry(p, pos) || !p.isWithinBlockInteractionRange(pos.below(), 0)) return false;
            Skill action = switch (tile.kind()) {
                case TRIM -> new Place(claims, slab, pos).timber(false);
                case PATH, WHEAT -> new Cultivate(claims, pos.below(), tile.kind() == GardenLayout.Kind.WHEAT);
                case GRASS -> this;
            };
            if (action != this) orders.add(new Step(pos, tile.kind(), action));
            if (!claims.acquire(p, pos, action) || !claims.acquire(p, pos.below(), action)) return false;
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 700 || !Farm.ready(p) || p.level() != p.level().getServer().overworld()) return fail("unsafe garden");
        if (walk == null && orders.isEmpty()) return survey(p);
        if (walk != null) {
            var result = walk.tick(p);
            if (result == Outcome.RUNNING) return result;
            walk.stop(p);
            walk = null;
            if (result != Outcome.SUCCESS || !reserve(p)) return fail("bank or supplies changed");
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var step = orders.get(done);
        if (!allowed(p, claims, step.pos) || !site.irrigated(p, claims)
                || p.position().distanceToSqr(Vec3.atBottomCenterOf(site.center)) > .25
                || seeds(p) < 1 + Math.min(GardenLayout.HOE, orders.size() - done)) return fail("garden changed");
        if (step.kind == GardenLayout.Kind.WHEAT && !site.established(p, claims)) return fail("missing garden path");
        detail = "laying out the river garden " + done + "/" + orders.size();
        var action = step.action.tick(p);
        if (action == Outcome.FAILED) return fail(step.action.detail());
        if (action == Outcome.RUNNING) return action;
        if (++done < orders.size()) return Outcome.RUNNING;
        finished.accept(site);
        detail = "planted six wheat beside water";
        return Outcome.SUCCESS;
    }

    private Outcome fail(String why) { detail = "river garden " + why; return Outcome.FAILED; }
    @Override public String detail() { return walk == null ? detail : walk.detail(); }
    @Override public String skillName() { return "garden"; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        for (var order : orders) order.action.stop(p);
        claims.release(this);
    }
}
