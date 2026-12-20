package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Cut a walkable staircase one tread at a time. No coordinates for veins, no mining below our feet. */
final class Prospect extends JobSteps {
    enum Goal { STONE, IRON, DIAMOND }
    private static final java.util.List<BlockPos> VEIN = veinOffsets();

    private static java.util.List<BlockPos> veinOffsets() {
        var nearby = new java.util.ArrayList<BlockPos>();
        for (var dir : Direction.Plane.HORIZONTAL) {
            var along = BlockPos.ZERO.relative(dir);
            for (int y : new int[]{0, 1, -1, 2}) nearby.add(along.above(y));
            var corner = along.relative(dir.getClockWise());
            nearby.add(corner);
            nearby.add(corner.above());
        }
        nearby.add(BlockPos.ZERO.above(2));
        return java.util.List.copyOf(nearby);
    }

    private int value(EntityPlayerMPFake p, net.minecraft.world.item.Item product, boolean returning) {
        if (product == Items.DIAMOND) return 7;
        if (returning) return 0;
        int carried = p.getInventory().countItem(product);
        if (product == Items.RAW_IRON) return carried < 27 ? 6 : 0;
        if (product == Items.COAL) return carried < 12 ? 3 : 0;
        if (goal == Goal.IRON || carried >= 64) return 0;
        if (product == Items.RAW_COPPER) return carried < 24 ? 1 : 0;
        return product == Items.RAW_GOLD ? 5 : 4;
    }

    private final Claims claims;
    private final Tasks tasks;
    private final MineTrail trail;
    private final Goal goal;
    private boolean marker;
    private BlockPos repairedFrom;
    private boolean raised;
    private boolean cuttingRoof;
    private int roofCuts;
    private final Direction forward;
    private final boolean detour;
    private int strides;
    private int cuts;
    private int firstDiamonds = -1;
    private int firstIron;
    private int firstStone;
    private int age;
    private int settling;
    private int depth;
    private BlockPos lastOre;
    private boolean collecting;
    private Direction passage;
    private Direction attempted;
    private int caveSteps;

    Prospect(Tasks tasks, Direction forward, boolean detour, MineTrail trail) {
        this(tasks, forward, detour, trail, Goal.STONE);
    }

    Prospect(Tasks tasks, Direction forward, boolean detour, MineTrail trail, Goal goal) {
        this.goal = goal;
        this.trail = trail;
        this.tasks = tasks;
        this.detour = detour;
        this.claims = tasks.claims();
        this.forward = forward;
    }

    @Override String name() {
        return (passage == null ? "prospecting " + forward.getName() : "following a visible cave " + passage.getName()) + (firstDiamonds < 0 ? "" : " at Y " + depth) + " · " + cuts + " mined, " + strides + " steps";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++age > 2400) { fail("expedition timeout"); return Outcome.FAILED; }
        if (settling > 0) {
            settling--;
            return Outcome.RUNNING;
        }
        var result = super.tick(p);
        if (result == Outcome.FAILED && p.onGround() && !p.isInLiquid()) trail.blocked(p.blockPosition(), attempted == null ? forward : attempted);
        return result;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Place && raised) {
            raised = false;
            // Only an isolated first tread can be raised. Start the route on the new footing.
            trail.reset();
            settling = 12;
        }
        if (child instanceof Excavate dug) {
            cuts++;
            // Wait out falling blocks and the ordinary pickup delay. A wall recess
            // at foot level may have no headroom to walk into for the drop.
            if (dug.maySettle() || cuttingRoof || lastOre != null && lastOre.getY() == p.getBlockY()) settling = 12;
            cuttingRoof = false;
        }
        if (child instanceof BridgeReach) {
            trail.crossed(repairedFrom.relative(forward));
            strides++;
        }
        if (child instanceof Walk && !collecting) strides++;
        collecting = false;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        depth = p.getBlockY();
        if (firstDiamonds < 0) {
            firstDiamonds = inv.countItem(Items.DIAMOND);
            firstStone = stone(p);
            firstIron = inv.countItem(Items.RAW_IRON);
        }
        if (!p.onGround() || p.isInLiquid() || p.getHealth() <= 6) return fail("need footing and health");
        trail.record(p.blockPosition());
        trail.departure(firstDiamonds);
        boolean iron = goal != Goal.IRON && FieldKit.advancedPick(p);
        boolean upgraded = FieldKit.advancedPick(p) || inv.countItem(Items.STONE_PICKAXE) > 0;
        if (strides >= 8 && !marker && depth < 55 && inv.countItem(Items.TORCH) > 0) {
            marker = true;
            var floor = p.blockPosition();
            if (!claims.building(floor) && !claims.inYard(floor) && Place.support(p, floor, true) != null)
                return tasks.place("torch", floor);
        }
        if (strides >= 8 || cuts >= 32
                || !upgraded && stone(p) >= 3 && stone(p) > firstStone
                || !iron && inv.countItem(Items.RAW_IRON) > firstIron && inv.countItem(Items.RAW_IRON) >= 3) return null;
        if (Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0) return fail("pickaxe worn out");
        var here = p.blockPosition();
        var offset = p.position().subtract(Vec3.atBottomCenterOf(here));
        if (Math.max(Math.abs(offset.x), Math.abs(offset.z)) > 0.19) {
            collecting = true;
            return new Center();
        }
        if (lastOre != null) {
            var pos = lastOre;
            lastOre = null;
            var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            if (floor.usable() && floor.y() <= depth && depth - floor.y() <= 1) {
                collecting = true;
                return new Walk(new BlockPos(pos.getX(), (int) floor.y(), pos.getZ()), 0.45);
            }
        }
        // Finish the exposed vein before leaving with the first gem. Never cut a known return tread.
        // Iron, copper and coal remain useful after making the first iron pick.
        BlockPos best = null;
        Vec3 bestFace = null;
        int priority = 0;
        boolean returning = inv.countItem(Items.DIAMOND) > firstDiamonds;
        if (iron && goal == Goal.DIAMOND) {
            var reserve = FieldKit.reserve(p, trail);
            // Check after pickup, before each new cut. A route can become much longer
            // than planned, especially after a detour or a gap in the original stairs.
            if (returning && (reserve.gemCuts() <= 4 || reserve.stopCutting())
                    || !returning && (reserve.stopCutting() && trail.length() > 1
                    || reserve.protectPick() && stone(p) >= 3)) return null;
        }
        // Include the exposed ceiling and the diagonal faces of an opened
        // vein. Every candidate must be the first solid hit from the eyes.
        for (var side : VEIN) {
            var pos = here.offset(side);
            if (pos.getY() < -54 || trail.tread(pos) || claims.inYard(pos) || claims.building(pos)
                    || !Protection.permits(p, pos)) continue;
            var face = side.getY() == 2 ? Vec3.atBottomCenterOf(pos).add(0, 0.006, 0) : Vec3.atCenterOf(pos);
            if (!Sight.hits(Sight.ray(p, face), pos)) {
                // The block over a foot-level vein often hides its centre
                // while leaving its near face exposed.
                if (side.getY() != 0) continue;
                face = face.add(-0.48 * side.getX(), 0, -0.48 * side.getZ());
                if (!Sight.hits(Sight.ray(p, face), pos)) continue;
            }
            var state = p.level().getBlockState(pos);
            if (!Excavate.ore(state) || Excavate.pick(p, state) < 0
                    || inv.getFreeSlot() < 0 && !ExposedOre.canStack(p, state)) continue;
            int value = value(p, ExposedOre.product(state), returning);
            if (value > priority) {
                best = pos;
                bestFace = face;
                priority = value;
            }
        }
        if (best != null) {
            lastOre = best;
            return new Excavate(claims, best, p.level().getBlockState(best), bestFace);
        }
        if (returning || packHeavy(p)) return null;
        attempted = null;
        if (goal != Goal.STONE && upgraded && !trail.nearBridge(here)) {
            var route = CaveRoute.next(p, trail, claims, passage == null ? forward : passage, goal == Goal.IRON);
            if (route != null && (route.ore() || trail.length() < 90)) {
                attempted = passage = route.heading();
                if (++caveSteps == 1 || route.ore())
                    Olympus.LOG.info("event=cave_route agent={} target={} visibleOre={}", p.getScoreboardName(),
                            route.feet().toShortString(), route.ore());
                return new Walk(route.feet(), 0.32, true);
            }
        }
        passage = null;
        if (trail.avoidReturn(here, forward)) return fail("previously exhausted branch");
        var ahead = here.relative(forward);
        if (claims.inYard(ahead)) return fail("reserving the town work area");
        // A previously witnessed dry rise is preferable to reopening a water pocket or ravine.
        if (detour) {
            var view = new NavigationTerrain(p, false, true);
            var rise = view.at(new NavigationRoute.Cell(ahead.getX(), ahead.getZ()));
            if (rise.y() == depth + 1 && !claims.building(ahead)
                    && rise.reachableFrom(view.at(new NavigationRoute.Cell(here.getX(), here.getZ())), depth + 1))
                return new Walk(ahead.above(), 0.4, true);
        }
        // Cross level for a few steps beyond the last span. Cutting into the first
        // solid block of the far bank would open another gap under the landing.
        // A grass field is not a mine. Above the lowlands keep to exposed vertical rock
        // faces until a natural ceiling is actually visible over the miner's head.
        boolean exposed = depth >= 48 && !underRock(p);
        boolean descend = !exposed && !(detour && strides < 3) && !trail.nearBridge(here) && depth > (iron ? -53 : 16);
        for (int y = 1; y >= (descend ? -1 : 0); y--) {
            var pos = ahead.above(y);
            if (y == -1 && water(p, pos)) return riseOverWater(p, here, ahead);
            var point = Vec3.atCenterOf(pos).add(0, y == -1 ? 0.43 : 0, 0);
            var hit = Sight.ray(p, point);
            if (hit == null || claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)) return fail("protected or unloaded");
            if (hit.getType() == HitResult.Type.MISS) {
                var clear = p.level().getBlockState(pos);
                if (clear.isAir()) continue;
                if (exposed) return fail("no exposed working face");
                if (Excavate.brush(clear)) {
                    // Thin vegetation can miss the centre ray. Aim for the actual visible outline.
                    for (double x : new double[]{0, -0.32, 0.32}) for (double z : new double[]{0, -0.32, 0.32}) {
                        var tuft = Vec3.atBottomCenterOf(pos).add(x, 0.01, z);
                        if (Sight.hits(Sight.ray(p, tuft), pos)) return new Excavate(claims, pos, clear, tuft);
                    }
                }
                return fail("obstructed by " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(clear.getBlock()).getPath());
            }
            if (!Sight.hits(hit, pos)) return fail("lost sight of the next step");
            var state = p.level().getBlockState(pos);
            if (exposed && !CaveRoute.natural(state)) return fail("no exposed working face");
            // Walk across a previously built bridge instead of trying to mine its floor.
            // The two clear cells above were checked this tick. Revalidate the landing below.
            if (y == -1 && (state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE))) {
                descend = false;
                break;
            }
            if (trail.tread(pos)) return fail("keeping the return stairs intact");
            if (!Excavate.allowed(state) || !Excavate.brush(state) && !Excavate.soil(state) && !Excavate.loose(state) && Excavate.pick(p, state) < 0)
                return fail("cannot mine " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
            return new Excavate(claims, pos, state, point);
        }
        var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(ahead.getX(), ahead.getZ()));
        if (exposed && (cuts == 0 || !floor.level(depth))) return fail("look for a new entrance");
        var landing = descend ? ahead.below() : ahead;
        if (!floor.usable() || floor.y() != landing.getY()) {
            if (water(p, ahead.below())) return riseOverWater(p, here, ahead);
            // A dry step onto a visible bank is preferable to extending a bridge over it.
            if (!descend && floor.usable() && floor.y() == depth - 1 && trail.nearBridge(here))
                return new Walk(ahead.below(), 0.4, true);
            // Repair one missing step from solid ground. A supported click, consumption and a fresh
            // view of the new floor are all required before taking the step. Never jump into a shaft.
            var step = landing.below();
            String repair = inv.countItem(Items.COBBLESTONE) > 0 ? "cobblestone"
                    : inv.countItem(Items.COBBLED_DEEPSLATE) > 0 ? "cobbled_deepslate" : null;
            // Only one repair per stance. From a new, validated anchor the next
            // gap can be spanned without turning away from the far bank.
            boolean overWater = water(p, ahead.below(2));
            if (here.equals(repairedFrom)) return fail("previous repair has no safe landing");
            if (floor == NavigationRoute.Surface.DANGER && !overWater) return fail("hazard below next tread");
            if (claims.building(step) || claims.inYard(step) || !Protection.permits(p, step))
                return fail("protected landing");
            if (repair == null) return fail("need cobblestone for a landing");
            if (!overWater && Place.support(p, step, false) != null && p.level().getBlockState(step).isAir()) {
                repairedFrom = here;
                return tasks.place(repair, step);
            }
            // If there is no lower support, crouch to expose the side of our own tread.
            // The bridge skill verifies the anchor at every step and checks the target again at click time.
            var span = ahead.below();
            var view = new NavigationTerrain(p);
            if (depth >= 48 || !trail.canSpan() || !Protection.permits(p, span) || claims.building(span)
                    || claims.inYard(span) || claims.building(here.below()) || claims.inYard(here.below())
                    || !view.clear(ahead.getX() + 0.5, depth - 0.15, ahead.getZ() + 0.5)
                    || !p.level().getBlockState(span).isAir()
                    || !view.at(new NavigationRoute.Cell(here.getX(), here.getZ())).usable())
                return fail("no dry bridge approach");
            repairedFrom = here;
            return new BridgeReach(claims, span, forward, repair);
        }
        return new Walk(landing, 0.4);
    }

    static Vec3 nearFace(BlockPos target, Direction heading) {
        return Vec3.atCenterOf(target).add(-0.48 * heading.getStepX(), 0, -0.48 * heading.getStepZ());
    }

    private boolean underRock(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, p.getEyePosition().add(0, 7, 0), Sight.RANGE, net.minecraft.world.level.ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN) return false;
        var pos = hit.getBlockPos();
        return Protection.permits(p, pos) && !claims.inYard(pos) && !claims.building(pos)
                && CaveRoute.natural(p.level().getBlockState(pos));
    }

    private static boolean water(EntityPlayerMPFake p, BlockPos pos) {
        if (!Protection.permits(p, pos)) return false;
        var hit = Sight.ray(p, Vec3.atCenterOf(pos), 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
        return Sight.hits(hit, pos) && hit.getDirection() == Direction.UP
                && p.level().getBlockState(pos).is(Blocks.WATER);
    }

    private Skill riseOverWater(EntityPlayerMPFake p, BlockPos here, BlockPos ahead) {
        if (depth >= 47 || trail.length() != 1 || !trail.canSpan() || claims.building(here)
                || claims.inYard(here) || claims.building(here.below()) || claims.inYard(here.below())
                || !Protection.permits(p, here) || !Protection.permits(p, here.below()) || stone(p) < 2)
            return fail("water at the lip, seeking a different branch");
        var terrain = new NavigationTerrain(p, false, true);
        var origin = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        if (!origin.usable() || !p.level().getBlockState(here).isAir()) return fail("occupied bridge start");
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = here.relative(side);
            var ground = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (ground.reachableFrom(origin, ground.y())) return fail("prefer the dry bank");
        }
        // Preserve even flowing water. The second stone will be placed into dry air one
        // block above the water after the miner has landed and checked the gap again.
        for (int y = 0; y <= 2; y++) {
            var pos = ahead.above(y);
            if (claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos))
                return fail("reserved water approach");
            if (!terrain.clear(pos.getX() + 0.5, pos.getY() + (y == 2 ? 0.03 : 0.5), pos.getZ() + 0.5)
                    || !p.level().getBlockState(pos).isAir())
                return y == 2 ? openRoof(p, pos) : fail("no dry clearance above water");
        }
        if (!origin.jumpClear()) return openRoof(p, here.above(2));
        raised = true;
        return tasks.place(p.getInventory().countItem(Items.COBBLESTONE) > 0
                ? "cobblestone" : "cobbled_deepslate", here).raiseSpan();
    }

    // Only the exposed underside of the landing, then the takeoff. Never drill a shaft.
    private Skill openRoof(EntityPlayerMPFake p, BlockPos pos) {
        if (roofCuts >= 2 || claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)
                || trail.tread(pos)) return fail("cannot widen the bridge approach");
        var face = Vec3.atBottomCenterOf(pos).add(0, 0.01, 0);
        var hit = Sight.ray(p, face, 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, pos) || hit.getDirection() != Direction.DOWN) return fail("no exposed roof to trim");
        var rock = p.level().getBlockState(pos);
        if (!(rock.is(Blocks.STONE) || rock.is(Blocks.DEEPSLATE) || rock.is(Blocks.ANDESITE)
                || rock.is(Blocks.DIORITE) || rock.is(Blocks.GRANITE) || rock.is(Blocks.TUFF)
                || rock.is(Blocks.DIRT))) return fail("unsafe or built roof");
        for (var side : Direction.Plane.HORIZONTAL) {
            var edge = pos.relative(side);
            var seen = Sight.ray(p, Vec3.atBottomCenterOf(edge).add(0, 0.01, 0), 4,
                    net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (!Sight.hits(seen, edge)) continue;
            var state = p.level().getBlockState(edge);
            if (!state.getFluidState().isEmpty() || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)
                return fail("unstable edge above water");
        }
        cuttingRoof = true;
        roofCuts++;
        return new Excavate(claims, pos, rock, face);
    }

    /** Center the feet on the current visible tread, keeping movement entirely on that support.
     * A route search across a dangerous adjacent cell would reject even this inward correction. */
    private static final class Center implements Skill {
        private int ticks;
        @Override public Outcome tick(EntityPlayerMPFake p) {
            Survival.inputs(p).stopMovement();
            if (++ticks > 32 || !p.onGround() || p.isInLiquid()) return Outcome.FAILED;
            var here = p.blockPosition();
            var terrain = new NavigationTerrain(p);
            var cell = new NavigationRoute.Cell(here.getX(), here.getZ());
            // The body center may already hang over the next lower tread, with the heels
            // still on the old one. Walk back onto that witnessed support before turning.
            if (Navigator.recoverEdge(p, terrain, cell)) return Outcome.RUNNING;
            if (!terrain.at(cell).usable() || Math.abs(terrain.at(cell).y() - p.getY()) > 0.01)
                return Outcome.FAILED;
            return Navigator.align(p, terrain, cell) || p.getDeltaMovement().horizontalDistance() >= 0.03
                    ? Outcome.RUNNING : Outcome.SUCCESS;
        }
        @Override public String detail() { return "finding a firm footing"; }
        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
    }

    static boolean packHeavy(EntityPlayerMPFake p) {
        return p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(3).count() <= 2;
    }

    static int stone(EntityPlayerMPFake p) {
        return p.getInventory().countItem(Items.COBBLESTONE) + p.getInventory().countItem(Items.COBBLED_DEEPSLATE);
    }
}
