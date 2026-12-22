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
    record Site(BlockPos center, Direction river, boolean rainFed) {
        List<GardenLayout.Tile> tiles() { return rainFed ? GardenLayout.RAIN_BED : GardenLayout.TILES; }
        BlockPos water() { return center.relative(river, 3).below(); }
        BlockPos at(GardenLayout.Tile t) {
            return center.relative(river, t.forward()).relative(river.getClockWise(), t.right());
        }
        List<BlockPos> plots() { return GardenLayout.ROWS.stream().map(this::at).toList(); }

        static Site restore(List<FieldNotes.Point> saved, boolean rainFed) {
            // Legacy isolated plots are never authority to plant outside a complete layout.
            if (saved.size() != GardenLayout.HOE) return null;
            var positions = saved.stream().map(p -> new BlockPos(p.x(), p.y(), p.z())).toList();
            var first = positions.getFirst();
            for (var dir : Direction.Plane.HORIZONTAL) {
                var site = new Site(first.relative(dir.getOpposite()).relative(dir.getClockWise()), dir, rainFed);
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

        /** A later building reservation can close an aisle. Check permission
         * before choosing a destination, without reading any remote blocks. */
        boolean accessible(EntityPlayerMPFake p, Claims claims) {
            int end = rainFed ? 1 : 2;
            return allowed(p, claims, center) && allowed(p, claims, center.relative(river, end))
                    && allowed(p, claims, center.relative(river, -end))
                    && (rainFed || allowed(p, claims, water().above()));
        }

        boolean established(EntityPlayerMPFake p, Claims claims) {
            if (!rainFed && !irrigated(p, claims)) return false;
            int end = rainFed ? 1 : 2;
            for (int along : new int[]{0, end, -end}) {
                var path = center.relative(river, along).below();
                if (!allowed(p, claims, path.above()) || !Sight.hits(Sight.ray(p,
                        Vec3.atBottomCenterOf(path).add(0, .92, 0)), path)
                        || !p.level().getBlockState(path).is(Blocks.DIRT_PATH)) return false;
            }
            return true;
        }

        /** Once on the established aisle, repair only vacant, witnessed
         * cells in the original rows. A trampled square costs a real hoe use. */
        Cultivate repair(EntityPlayerMPFake p, Claims claims) {
            if (Farm.slot(p, Items.WHEAT_SEEDS) < 0) return null;
            for (var at : plots()) {
                if (!allowed(p, claims, at)) continue;
                var hit = Sight.ray(p, Vec3.atBottomCenterOf(at).add(0, -.08, 0), Sight.RANGE, ClipContext.Fluid.ANY);
                if (!Sight.hits(hit, at.below()) || hit.getDirection() != Direction.UP
                        || !p.level().getBlockState(at).isAir() || Place.occupied(p, at)) continue;
                var base = p.level().getBlockState(at.below());
                if (base.is(Blocks.FARMLAND) || (base.is(Blocks.DIRT) || base.is(Blocks.GRASS_BLOCK))
                        && Cultivate.tool(p, true, 1) >= 0) return Cultivate.reseed(claims, at, this);
            }
            return null;
        }
    }

    private record Step(BlockPos pos, GardenLayout.Kind kind, Skill action) {}
    private final Claims claims;
    private final TerraceGuide.MapView map;
    private WheatScout scout;
    private Walk scouting;
    private boolean relocated;
    private record Tuft(BlockPos at, Excavate cut, Skill next) {}
    private final ArrayDeque<Tuft> grass = new ArrayDeque<>();
    private final Consumer<Site> finished;
    private final boolean inland;
    private final ArrayDeque<Site> candidates = new ArrayDeque<>();
    private final Set<BlockPos> witnessed = new HashSet<>();
    private final List<Step> orders = new ArrayList<>();
    private Site site;
    private Walk walk;
    private int ray, checked, done, ticks;
    private BlockPos origin;
    private String detail = "surveying for a clear irrigated 5x5 garden";

    RiversideGarden(Tasks tasks, Consumer<Site> finished, boolean inland) {
        this.claims = tasks.claims();
        this.map = tasks::seen;
        this.finished = finished;
        this.inland = inland;
        if (inland) detail = "looking for a 3x3 wheat terrace";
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
        var top = Vec3.atBottomCenterOf(soil).add(0, .99, 0);
        var hit = inland ? Sight.soil(p,top) : Sight.ray(p, top, Sight.RANGE, ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, soil) || hit.getDirection() != Direction.UP) return false;
        var base = p.level().getBlockState(soil);
        var plant = p.level().getBlockState(feet);
        return (base.is(Blocks.DIRT) || base.is(Blocks.GRASS_BLOCK)) && !Place.occupied(p, feet)
                && (plant.isAir() || inland && (plant.is(Blocks.SHORT_GRASS) || plant.is(Blocks.FERN)
                || plant.is(Blocks.LEAF_LITTER)) && NavigationTerrain.cover(plant));
    }

    private Outcome seekTerrace(EntityPlayerMPFake p) {
        if (relocated) return fail("no clear 3x3 terrace in view");
        if (scout == null) scout = new WheatScout(map,
                new FieldNotes.Point(origin.getX(),origin.getY(),origin.getZ()));
        detail = "checking the crew's sightings for level grass";
        if (!scout.ready(pt -> {
            var pos = new BlockPos(pt.x(),pt.y(),pt.z());
            return claims.outsideFrontage(pos,6) && allowed(p,claims,pos);
        })) return Outcome.RUNNING;
        var lead = scout.lead();
        if (lead == null) return fail("no level grass reported nearby");
        if (scouting == null) scouting = new Walk(new BlockPos(lead.x(),lead.y(),lead.z()),1.25);
        var result = scouting.tick(p);
        if (result == Outcome.RUNNING) return result;
        scouting.stop(p);
        scouting = null;
        if (result == Outcome.FAILED) return fail("could not approach reported terrace");
        origin = null;
        relocated = true;
        return Outcome.RUNNING;
    }

    // Eight rays per tick, at most 32 witnessed sources and four orientations per source.
    private Outcome survey(EntityPlayerMPFake p) {
        if (origin == null) {
            origin = BlockPos.containing(p.getX(), Math.round(p.getY()), p.getZ());
            if (inland) {
                // Try nearby level ground first. Every tile must be witnessed
                // from here, then rechecked after walking to the aisle.
                // Look beyond the first four blocks even when the crew's
                // map is still sparse (for example after reconnecting).
                for (int radius = 0; radius <= (relocated ? 3 : 7); radius++)
                    for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++)
                        if (Math.max(Math.abs(x), Math.abs(z)) == radius)
                            candidates.add(new Site(origin.offset(x,0,z), Direction.NORTH, true));
            }
        }
        for (int budget = 8; budget > 0 && site == null; budget--) {
            if (!candidates.isEmpty()) {
                site = candidates.removeFirst();
                if (inland && !claims.outsideFrontage(site.center, 6)) { site = null; continue; }
                checked = 0;
                break;
            }
            if (inland) return seekTerrace(p);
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
            for (var river : Direction.Plane.HORIZONTAL) options.add(new Site(water.above().relative(river, -3), river, false));
            options.sort(java.util.Comparator.comparingDouble(s -> origin.distSqr(s.center)));
            candidates.addAll(options);
        }
        if (site == null) return Outcome.RUNNING;
        for (int i = 0; i < 5 && checked < site.tiles().size(); i++) {
            if (!dry(p, site.at(site.tiles().get(checked++)))) {
                site = null;
                return Outcome.RUNNING;
            }
        }
        if (checked == site.tiles().size()) walk = new Walk(site.center, .18);
        return Outcome.RUNNING;
    }

    private boolean reserve(EntityPlayerMPFake p) {
        var slab = trim(p);
        if (seeds(p) < GardenLayout.SEEDS || Cultivate.tool(p, true, GardenLayout.HOE) < 0
                || Cultivate.tool(p, false, inland ? 3 : GardenLayout.SHOVEL) < 0) return false;
        if (inland ? !claims.outsideFrontage(site.center, 6) : slab == null || !site.irrigated(p, claims)
                || !claims.acquire(p, site.water(), this)) return false;
        // Fresh full-footprint check and all leases before the first click. Each
        // child already holds its own soil and air when the normal action runs.
        for (var tile : site.tiles()) {
            var pos = site.at(tile);
            if (!dry(p, pos) || !p.isWithinBlockInteractionRange(pos.below(), 0)) return false;
            Skill action = switch (tile.kind()) {
                case TRIM -> new Place(claims, slab, pos).timber(false);
                case PATH, WHEAT -> new Cultivate(claims, pos.below(), tile.kind() == GardenLayout.Kind.WHEAT);
                case GRASS -> this;
            };
            if (action != this) orders.add(new Step(pos, tile.kind(), action));
            Skill first = action;
            if (inland && !p.level().getBlockState(pos).isAir()) {
                // Leaf litter can occupy only one quarter of the tile.
                // Confirm an actual visible part of its outline before reserving.
                var cover = p.level().getBlockState(pos);
                Vec3 point = null;
                for (var part : cover.getShape(p.level(), pos).toAabbs()) {
                    var aim = part.getCenter().add(pos.getX(), pos.getY(), pos.getZ());
                    if (Sight.hits(Sight.ray(p, aim), pos)) { point = aim; break; }
                }
                if (point == null) return false;
                var cut = new Excavate(claims,pos,cover,point);
                grass.add(new Tuft(pos,cut,action));
                first = cut;
            }
            if (!claims.acquire(p, pos, first) || !claims.acquire(p, pos.below(), action)) return false;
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
            if (result != Outcome.SUCCESS) return fail("could not reach the aisle");
            if (orders.isEmpty() && !reserve(p)) return fail("bank or supplies changed");
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (!grass.isEmpty()) {
            var tuft = grass.getFirst();
            detail = "clearing grass from the wheat beds";
            if (!allowed(p,claims,tuft.at) || Place.occupied(p,tuft.at)
                    || !claims.outsideFrontage(site.center,6)) return fail("terrace occupied");
            // Never try to excavate at our own feet. The next aisle cell
            // has already been inspected, leased and cleared in path order.
            if (tuft.at.equals(site.center) && p.blockPosition().equals(site.center)) {
                var side = site.center.relative(site.river);
                if (!dry(p, side)) return fail("aisle changed");
                walk = new Walk(side, .18);
                return Outcome.RUNNING;
            }
            var result = tuft.cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            grass.removeFirst();
            tuft.cut.stop(p);
            if (result != Outcome.SUCCESS) return fail("clearing brush · " + tuft.cut.detail());
            if (!claims.acquire(p,tuft.at,tuft.next)) return fail("grass changed");
            if (tuft.at.equals(site.center)) walk = new Walk(site.center, .18);
            return Outcome.RUNNING;
        }
        var step = orders.get(done);
        if (!allowed(p, claims, step.pos) || !inland && !site.irrigated(p, claims)
                || p.position().distanceToSqr(Vec3.atBottomCenterOf(site.center)) > .25
                || seeds(p) < 1 + Math.min(GardenLayout.HOE, orders.size() - done)) return fail("garden changed");
        if (step.kind == GardenLayout.Kind.WHEAT && !site.established(p, claims)) return fail("missing garden path");
        detail = (inland ? "sowing a wheat terrace " : "laying out the river garden ") + done + "/" + orders.size();
        var action = step.action.tick(p);
        if (action == Outcome.FAILED) return fail(step.action.detail());
        if (action == Outcome.RUNNING) return action;
        if (++done < orders.size()) return Outcome.RUNNING;
        finished.accept(site);
        detail = inland ? "planted six wheat on a terrace" : "planted six wheat beside water";
        return Outcome.SUCCESS;
    }

    private Outcome fail(String why) { detail = (inland ? "wheat terrace " : "river garden ") + why; return Outcome.FAILED; }
    @Override public String detail() { return scouting != null ? scouting.detail() : walk == null ? detail : walk.detail(); }
    @Override public String skillName() { return "garden"; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (scouting != null) scouting.stop(p);
        for (var tuft : grass) tuft.cut.stop(p);
        if (walk != null) walk.stop(p);
        for (var order : orders) order.action.stop(p);
        claims.release(this);
    }
}
