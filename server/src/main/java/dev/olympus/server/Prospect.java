package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Cut a walkable staircase one tread at a time. No coordinates for veins, no mining below our feet. */
final class Prospect extends JobSteps {
    enum Goal { STONE, IRON, DIAMOND, LAVA }
    static final int DIAMOND_LEVEL = -58;
    private static final String HOME_GROUND = "no mine beside a house or in a crater";
    private static final java.util.List<BlockPos> VEIN = veinOffsets();
    private static final java.util.List<BlockPos> DEEP_SAMPLE = sampleOffsets();

    private static java.util.List<BlockPos> sampleOffsets() {
        var nearby = new java.util.ArrayList<>(VEIN);
        for (var dir : Direction.Plane.HORIZONTAL) {
            for (int n = 3; n <= 4; n++) {
                var end = BlockPos.ZERO.relative(dir, n);
                nearby.add(end);
                nearby.add(end.above(2));
                nearby.add(end.above().relative(dir));
                nearby.add(end.above().relative(dir.getClockWise()));
                nearby.add(end.above().relative(dir.getCounterClockWise()));
            }
        }
        return java.util.List.copyOf(nearby);
    }

    private static java.util.List<BlockPos> veinOffsets() {
        var nearby = new java.util.ArrayList<BlockPos>();
        for (var dir : Direction.Plane.HORIZONTAL) {
            var along = BlockPos.ZERO.relative(dir);
            for (int y : new int[]{0, 1, -1, 2}) nearby.add(along.above(y));
            var corner = along.relative(dir.getClockWise());
            nearby.add(corner);
            nearby.add(corner.above());
            // A face at the back of a short sample hole or behind the first ore.
            nearby.add(along.relative(dir));
            nearby.add(along.relative(dir).above());
            nearby.add(along.relative(dir).above(2));
            nearby.add(along.relative(dir).below());
            // Inspect the far end and both walls through an open sample.
            // Each target still requires a first-hit ray from this stance.
            nearby.add(along.relative(dir, 2).above());
            nearby.add(along.relative(dir).relative(dir.getClockWise()).above());
            nearby.add(along.relative(dir).relative(dir.getCounterClockWise()).above());
            nearby.add(along.above(3));
            nearby.add(corner.above(2));
            nearby.add(corner.below());
        }
        nearby.add(BlockPos.ZERO.above(2));
        nearby.add(BlockPos.ZERO.above(3));
        return java.util.List.copyOf(nearby);
    }

    /** A diamond that this miner has begun with, or has not picked up yet. */
    boolean gem() { return lastProduct == Items.DIAMOND; }

    private int value(EntityPlayerMPFake p, Item product, boolean returning) {
        if (product == Items.DIAMOND) return 7;
        if (returning || goal == Goal.LAVA) return 0;
        int carried = p.getInventory().countItem(product);
        if (product == requested && product != Items.RAW_IRON) return carried < 64 ? 6 : 0;
        if (product == Items.RAW_IRON) {
            int limit = goal == Goal.DIAMOND && p.getBlockY() < 0 ? FieldKit.advancedPick(p) ? 0 : 3 : 27;
            return carried < limit ? 6 : 0;
        }
        if (product == Items.COAL) return carried < (goal == Goal.IRON ? 8 : 6) ? 3 : 0;
        // Leave distracting seams alone during the entire descent, including
        // the first iron search. Explicit material orders still take priority.
        if (goal != Goal.STONE || carried >= 64) return 0;
        // Copper only slows the way to iron. Leave it in the wall until the iron pick is made.
        if (product == Items.RAW_COPPER) return carried < 24 && FieldKit.advancedPick(p) ? 1 : 0;
        return product == Items.RAW_GOLD ? 5 : 4;
    }

    private final Claims claims;
    private final Tasks tasks;
    private final MineTrail trail;
    private final Goal goal;
    private final Item requested;
    private boolean marker;
    private BlockPos repairedFrom;
    private boolean raised;
    private boolean cuttingRoof;
    private boolean cuttingHeadroom;
    private int roofCuts;
    private Direction forward;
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
    private final java.util.ArrayList<BlockPos> seam = new java.util.ArrayList<>(8);
    private int borderCuts;
    private Item lastProduct;
    private final java.util.Set<java.util.UUID> swept = new java.util.HashSet<>();
    private int beforeOre;
    private boolean collecting;
    private Direction passage;
    private Direction attempted;
    private boolean deeperStair;
    private int caveSteps;
    /** The last step went along a cave, and the body may still be on the move. */
    private boolean striding;
    private int sampled;
    private BlockPos sampleOrigin;
    private BlockPos stairhead;
    // The face we just exposed and the dry hole we can still patch.
    private BlockPos fleeing;
    private java.util.function.Predicate<EntityPlayerMPFake> found = p -> false;
    private BlockPos breach;
    private BlockPos source;
    private Place patch;
    private String threat = "lava";

    Prospect(Tasks tasks, Direction forward, boolean detour, MineTrail trail) {
        this(tasks, forward, detour, trail, Goal.STONE);
    }

    Prospect(Tasks tasks, Direction forward, boolean detour, MineTrail trail, Goal goal) {
        this(tasks, forward, detour, trail, goal, null);
    }

    Prospect(Tasks tasks, Direction forward, boolean detour, MineTrail trail, Goal goal, Item requested) {
        this.requested = requested;
        this.goal = goal;
        this.trail = trail;
        this.tasks = tasks;
        this.detour = detour;
        this.claims = tasks.claims();
        this.forward = forward;
    }

    /** Stop digging, content, as soon as this holds. */
    Prospect seeking(java.util.function.Predicate<EntityPlayerMPFake> found) {
        this.found = found;
        return this;
    }

    /** Lava under the level of the floor cannot run up into the tunnel, and is what a lava miner is after. */
    private int lowestLava() { return goal == Goal.LAVA ? depth : Integer.MIN_VALUE; }

    private BlockPos visibleLava(EntityPlayerMPFake p, BlockPos center) { return LavaWatch.visible(p, center, 2, lowestLava()); }

    @Override String name() {
        return (passage == null ? "prospecting " + forward.getName() : "following a visible cave " + passage.getName()) + (firstDiamonds < 0 ? "" : " at Y " + depth) + " · " + cuts + " mined, " + strides + " steps";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++age > 2400) { fail("expedition timeout"); return Outcome.FAILED; }
        if (settling > 0) {
            // A cut can open a lava pocket. Lava spreads one block per 30 ticks, so react before the settle wait ends.
            if (age % 3 == 0 && p.onGround() && visibleLava(p, p.blockPosition()) != null) settling = 0;
            else {
                settling--;
                return Outcome.RUNNING;
            }
        }
        var result = super.tick(p);
        if (result == Outcome.FAILED && p.onGround() && !p.isInLiquid()) {
            var side = attempted == null ? forward : attempted;
            if (deeperStair) trail.ironTurn(p.blockPosition(), side);
            else trail.blocked(p.blockPosition(), side);
        }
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
            trail.mined();
            // The third cut into a wall can expose lava outside the
            // walking scan. Check the new opening before stepping past it.
            source = LavaWatch.exposed(p, dug.target(), lowestLava());
            if (source != null) {
                breach = dug.target();
                trail.hazard(source);
            }
            if (lastOre != null && lastProduct == Items.DIAMOND && seam.size() < 8) seam.add(lastOre);
            // Wait out falling blocks and the ordinary pickup delay. A wall recess
            // at foot level may have no headroom to walk into for the drop.
            if (dug.maySettle() || cuttingRoof || lastOre != null) settling = 12;
            // The first rock under a gravel seam is solid too. Give gravity
            // time to start before committing to the newly opened square.
            else if (cuttingHeadroom) settling = 5;
            if (source != null) settling = 0;
            cuttingRoof = false;
            cuttingHeadroom = false;
        }
        if (child == patch) {
            Olympus.LOG.info("event=prospect_sealed agent={} opening={} lava={}", p.getScoreboardName(),
                    breach.toShortString(), source.toShortString());
            patch = null;
            breach = null;
        }
        if (child instanceof BridgeReach) {
            trail.crossed(repairedFrom.relative(forward));
            strides++;
        }
        if (child instanceof Walk && !collecting) {
            if (goal == Goal.DIAMOND) trail.explored(p.getBlockY());
            if (goal == Goal.DIAMOND && tasks.landmarks != null && p.onGround() && !p.isInLiquid()
                    && p.level() == p.level().getServer().overworld()) {
                var feet = p.blockPosition();
                tasks.landmarks.lanes.report(feet.getX(), feet.getY(), feet.getZ());
            }
            if (stairhead != null) tasks.landmarks.descended(p, stairhead);
            stairhead = null;
            strides++;
        }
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
        if (striding) {
            striding = false;
            var on = onward(p);
            if (on != null) return on;
            // Whatever comes instead of the next step is aimed from a body at rest.
            if (p.onGround() && !p.isInLiquid() && p.getDeltaMovement().horizontalDistance() >= 0.03) {
                collecting = true;
                return new Center();
            }
        }
        if (fleeing != null) return fail(threat + " beside the face at " + fleeing.toShortString());
        // Whoever has just filled a crater or left a house still stands there.
        if (cuts == 0 && strides == 0 && Craters.homeGround(p.level(), p.blockPosition())) return fail(HOME_GROUND);
        if (!p.onGround() || p.isInLiquid() || p.getHealth() <= 6) return fail("need footing and health");
        if (found.test(p)) {
            trail.record(p, p.blockPosition());
            return null;
        }
        // Only close the dry hole this job just dug, using an actual
        // support and paid stone. Even a sealed branch is abandoned.
        if (breach != null) {
            String stone = Farm.slot(p, Items.COBBLED_DEEPSLATE) >= 0 ? "cobbled_deepslate"
                    : Farm.slot(p, Items.COBBLESTONE) >= 0 ? "cobblestone" : null;
            if (stone != null && !claims.building(breach) && !claims.inYard(breach)
                    && Protection.permits(p, breach) && !Place.occupied(p, breach)
                    && !p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(breach))
                    && Place.support(p, breach, false) != null) {
                patch = tasks.place(stone, breach);
                return patch;
            }
        }
        // Remember the source after closing the hole. Retreat along
        // witnessed treads and mark this heading as a dead end.
        var lava = source != null ? source : visibleLava(p, p.blockPosition());
        if (lava != null) {
            fleeing = lava;
            trail.hazard(lava);
            Olympus.LOG.info("event=lava_seen agent={} lava={} feet={} cuts={}", p.getScoreboardName(),
                    lava.toShortString(), p.blockPosition().toShortString(), cuts);
            var back = trail.retreat(tasks, p.blockPosition(), lava, LavaClearance.blocks(
                    p.level().dimension() == net.minecraft.world.level.Level.NETHER));
            if (back != null) return back;
            return fail("lava beside the face at " + lava.toShortString());
        }
        trail.record(p, p.blockPosition());
        trail.departure(firstDiamonds);
        trail.miningOre(goal != Goal.STONE);
        // The player can feel a shrieker's Darkness through a tunnel roof.
        // Back off on an actual warning. A whole biome can span the mine.
        if (depth < 0 && trail.length() >= 12 && (goal == Goal.DIAMOND || goal == Goal.LAVA)
                && p.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS)) {
            var at = p.blockPosition();
            var back = trail.leaveDark(tasks, at, at);
            if (back != null) {
                fleeing = at;
                threat = "Deep Dark";
                trail.rejectBranch(12);
                Olympus.LOG.info("event=deep_dark_turn agent={} feet={}", p.getScoreboardName(), at.toShortString());
                return back;
            }
        }
        boolean iron = goal != Goal.IRON && FieldKit.advancedPick(p);
        boolean upgraded = FieldKit.advancedPick(p) || inv.countItem(Items.STONE_PICKAXE) > 0;
        if (strides >= 8 && !marker && depth < 55 && inv.countItem(Items.TORCH) > 0) {
            marker = true;
            var floor = p.blockPosition();
            if (!claims.building(floor) && !claims.inYard(floor) && Place.support(p, floor, true) != null)
                return tasks.place("torch", floor);
        }
        if (cuts >= 32) return sweepOre(p);
        if (!upgraded && stone(p) >= 3 && stone(p) > firstStone) return null;
        if (Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0) return fail("pickaxe worn out");
        var here = p.blockPosition();
        int targetLevel = goal == Goal.LAVA ? LavaMine.LEVEL : iron ? trail.branchLevel(here) : 16;
        var offset = p.position().subtract(Vec3.atBottomCenterOf(here));
        if (Math.max(Math.abs(offset.x), Math.abs(offset.z)) > 0.19) {
            collecting = true;
            return new Center();
        }
        if (lastOre != null) {
            var pos = lastOre;
            lastOre = null;
            var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            // Check around the corner of an opened diamond pocket, even
            // when the drop has already rolled toward the miner.
            boolean inspect = lastProduct == Items.DIAMOND && floor.level(depth)
                    && pos.atY(depth).distManhattan(here) == 1 && Protection.canWalk(p, pos.atY(depth))
                    && !claims.building(pos.atY(depth)) && !claims.inYard(pos.atY(depth))
                    && LavaWatch.visible(p, pos.atY(depth), 2) == null;
            if ((inspect || inv.countItem(lastProduct) <= beforeOre)
                    && floor.usable() && floor.y() <= depth && depth - floor.y() <= 1) {
                collecting = true;
                return new Walk(new BlockPos(pos.getX(), (int) floor.y(), pos.getZ()), 0.45);
            }
        }
        // Finish the exposed vein before leaving with the first gem. Never cut a known return tread.
        BlockPos best = null;
        Vec3 bestFace = null;
        int priority = 0;
        boolean returning = inv.countItem(Items.DIAMOND) > firstDiamonds;
        if (iron && goal == Goal.DIAMOND) {
            var reserve = FieldKit.reserve(p, trail);
            // Check after pickup, before each new cut. A route can become much longer
            // than planned, especially after a detour or a gap in the original stairs.
            if (returning && (reserve.gemCuts() <= 4 || reserve.stopCutting())
                    || !returning && !reserve.canWorkBranch() && (trail.length() > 1 || stone(p) >= 3)) return null;
        }
        // Include the exposed ceiling and the diagonal faces of an opened
        // vein. Every candidate must be the first solid hit from the eyes.
        // Keep checking the far end as we enter the sample. A vein in
        // the fourth side wall is still three cells away after one step.
        boolean lookingIn = sampled >= 5 && here.distManhattan(sampleOrigin) <= 1;
        for (var side : lookingIn ? DEEP_SAMPLE : VEIN) {
            var pos = here.offset(side);
            if (pos.getY() < DIAMOND_LEVEL - 1 || trail.tread(pos) || claims.inYard(pos) || claims.building(pos)
                    || !Protection.permits(p, pos)) continue;
            var face = seen(p, side, pos);
            if (face == null) continue;
            var state = p.level().getBlockState(pos);
            if (depth < 0 && (state.is(Blocks.SCULK) || state.is(Blocks.SCULK_VEIN)
                    || state.is(Blocks.SCULK_SHRIEKER) || state.is(Blocks.SCULK_SENSOR))) {
                threat = "sculk";
                fleeing = pos;
                trail.hazard(pos);
                Olympus.LOG.info("event=sculk_seen agent={} at={}", p.getScoreboardName(), pos.toShortString());
                var back = trail.leaveDark(tasks, here, pos);
                return back != null ? back : fail("sculk at " + pos.toShortString());
            }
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
            // A vein behind a sample hole is visible before its drops are within reach.
            // Open the lower half and take one checked step before swinging at the vein.
            var side = best.subtract(here);
            if (Math.abs(side.getX()) >= 2 || Math.abs(side.getZ()) >= 2) {
                var approach = here.offset(Integer.signum(side.getX() / 2), 0, Integer.signum(side.getZ() / 2));
                if (!claims.inYard(approach) && !claims.building(approach) && Protection.permits(p, approach)
                        && !trail.tread(approach) && !trail.tread(approach.above())) {
                    for (var cell : java.util.List.of(approach.above(), approach)) {
                        var point = Vec3.atCenterOf(cell);
                        if (!Sight.hits(Sight.ray(p, point), cell)) continue;
                        var wall = p.level().getBlockState(cell);
                        if (Excavate.stairRock(wall) && Excavate.pick(p, wall) >= 0
                                && !claims.building(cell) && Protection.permits(p, cell))
                            return new Excavate(claims, cell, wall, point).tunnelCut();
                    }
                    var cell = new NavigationRoute.Cell(approach.getX(), approach.getZ());
                    if (new NavigationTerrain(p).at(cell).level(depth) && LavaWatch.visible(p, approach, 2) == null) {
                        collecting = true;
                        return new Walk(approach, 0.4, true);
                    }
                }
            }
            lastOre = best;
            lastProduct = ExposedOre.product(p.level().getBlockState(best));
            beforeOre = inv.countItem(lastProduct);
            return new Excavate(claims, best, p.level().getBlockState(best), bestFace).tunnelCut();
        }
        var pickup = sweepOre(p);
        if (pickup != null) return pickup;
        if (!seam.isEmpty() && goal == Goal.DIAMOND && borderCuts < 5 && cuts < 30
                && !packHeavy(p) && FieldKit.reserve(p, trail).canWorkBranch()) {
            var follow = exposeBorder(p, here);
            if (follow != null) { borderCuts++; return follow; }
        }
        if (enough(p, iron, returning)) return null;
        attempted = null;
        Direction bank = null;
        if (goal != Goal.STONE && upgraded && !blind && !trail.nearBridge(here)) {
            var route = CaveRoute.next(p, trail, claims, passage == null ? forward : passage,
                    product -> value(p, product, false));
            // A stone pick can follow a short covered shelf into a chamber,
            // including the level approach to a ravine. Keep the trip bounded.
            // A shared diamond stair can continue for another 74 levels
            // below the iron landing. Follow a visible vein a few steps,
            // then turn out of the stair instead of following it to bedrock.
            bank = bank(p, route, targetLevel);
            if (bank != null) {
                if (passage != bank) Olympus.LOG.info("event=cave_bank agent={} lip={} along={}",
                        p.getScoreboardName(), here.toShortString(), bank);
                attempted = passage = forward = bank;
            } else if (leads(route, here, iron, targetLevel)) return stride(p, route);
        }
        if (bank == null) passage = null;
        if (bank == null && (depth <= targetLevel + 1 && goal == Goal.DIAMOND && iron
                || Math.abs(depth - 16) <= 2 && goal != Goal.STONE && !iron && upgraded)) {
            var test = sample(p, here);
            if (test != null) return test;
        }
        if (trail.avoidReturn(here, forward)) return fail("previously exhausted branch");
        var ahead = here.relative(forward);
        // The cave may bend back across the planned heading. Starting the
        // next survey here lets branch() turn into fresh ground. Walking back
        // over our own tread would erase the bend and repeat it indefinitely.
        if (strides > 0 && (trail.tread(ahead.below()) || trail.tread(ahead) || trail.tread(ahead.below(2))))
            return null;
        if (claims.inYard(ahead)) return fail("reserving the town work area");
        // Its stair is the way out for others.
        if (strides == 0 && p.level() == p.level().getServer().overworld() && claims.pits.owns(ahead)) return fail("no mine out of a stone pit");
        if (Craters.homeGround(p.level(), ahead)) return fail(HOME_GROUND);
        // A previously witnessed dry rise is preferable to reopening a water pocket or ravine.
        if (detour && bank == null) {
            var view = new NavigationTerrain(p, false, true);
            var rise = view.at(new NavigationRoute.Cell(ahead.getX(), ahead.getZ()));
            if (rise.y() == depth + 1 && !claims.building(ahead)
                    && rise.reachableFrom(view.at(new NavigationRoute.Cell(here.getX(), here.getZ())), depth + 1))
                return new Walk(ahead.above(), 0.4, true);
        }
        // Cross level for a few steps beyond the last span. Cutting into the first
        // solid block of the far bank would open another gap under the landing.
        // On open ground a player with a pick digs a three-block staircase straight down through
        // turf and soil to the rock below, never a shaft. Yards, buildings and protected ground are
        // refused cell by cell below. Keep away from visible water at the lip.
        boolean exposed = depth >= 48 && !underRock(p);
        if (exposed && cuts == 0 && wet(p, ahead)) return fail("water beside the stair site");
        if (exposed && claims.nearSettlement(ahead)) {
            // A rim below a nearby house is still part of the ravine. A miner who has walked
            // through that verified mouth may cut along its bank, clear of the actual grounds.
            // Never grant this exception to a fresh shaft originating beside a house.
            if (!trail.reachesRavine() || !claims.outsideFrontage(ahead, 8)
                    || !onBank(p, here)) return fail("no stair pits beside the settlement");
        }
        boolean descend = !(bank == null && detour && !exposed && strides < 3) && !trail.nearBridge(here)
                && depth > targetLevel;
        if (descend && depth <= -53 && (wet(p, ahead) || visibleLava(p, ahead.below()) != null)) descend = false;
        for (int y = 1; y >= (descend ? -1 : 0); y--) {
            var pos = ahead.above(y);
            if (y == -1 && water(p, pos)) return riseOverWater(p, here, ahead);
            var point = Vec3.atCenterOf(pos).add(0, y == -1 ? 0.43 : 0, 0);
            var hit = Sight.ray(p, point);
            if (hit == null || claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)) return fail("protected or unloaded");
            if (hit.getType() == HitResult.Type.MISS) {
                var clear = p.level().getBlockState(pos);
                if (clear.isAir()) continue;
                if (Excavate.brush(clear) || clear.is(Blocks.SNOW)) {
                    // Thin vegetation and thin snow can miss the centre ray. Aim for the actual visible outline.
                    for (double x : new double[]{0, -0.32, 0.32}) for (double z : new double[]{0, -0.32, 0.32}) {
                        var tuft = Vec3.atBottomCenterOf(pos).add(x, 0.01, z);
                        if (Sight.hits(Sight.ray(p, tuft), pos)) return new Excavate(claims, pos, clear, tuft);
                    }
                }
                return fail("obstructed by " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(clear.getBlock()).getPath());
            }
            if (!Sight.hits(hit, pos)) return fail("lost sight of the next step");
            var state = p.level().getBlockState(pos);
            // Walk across a previously built bridge instead of trying to mine its floor.
            // The two clear cells above were checked this tick. Revalidate the landing below.
            if (y == -1 && (state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE))) {
                descend = false;
                break;
            }
            if (trail.tread(pos)) return fail("keeping the return stairs intact");
            if (goal == Goal.DIAMOND && requested == null && Excavate.ore(state)
                    && (ExposedOre.product(state) == Items.RAW_COPPER || ExposedOre.product(state) == Items.RAW_GOLD)
                    && FieldKit.reserve(p, trail).gemCuts() <= MiningReserve.ORE_RESERVE)
                return fail("turning around a seam to save the pick for diamonds");
            if (!Excavate.allowed(p, pos, state) || !Excavate.brush(state) && !state.is(Blocks.SNOW) && !Excavate.soil(state) && !Excavate.loose(state) && !state.is(Blocks.CLAY) && Excavate.pick(p, state) < 0)
                return fail("cannot mine " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
            cuttingHeadroom = y == 1;
            return new Excavate(claims, pos, state, point).tunnelCut();
        }
        // A falling block has no block collision until it lands. Never walk
        // or bridge into its column during that interval.
        if (!p.level().getEntities(p, new net.minecraft.world.phys.AABB(ahead).expandTowards(0, 3, 0),
                e -> e instanceof net.minecraft.world.entity.item.FallingBlockEntity).isEmpty())
            return fail("unstable landing");
        var floor = new NavigationTerrain(p).at(new NavigationRoute.Cell(ahead.getX(), ahead.getZ()));
        if (exposed && !descend && (cuts == 0 || !floor.level(depth))) return fail("look for a new entrance");
        var landing = descend ? ahead.below() : ahead;
        if (!floor.usable() || floor.y() != landing.getY()) {
            if (!iron && goal != Goal.STONE && depth <= targetLevel && floor.usable()
                    && floor.y() < depth && floor.y() >= depth - 3) {
                deeperStair = floor.level(depth - 1);
                return fail("turning off a deeper stair for iron");
            }
            if (water(p, ahead.below())) return riseOverWater(p, here, ahead);
            // Underground, a stair that opens onto a cave floor two or three blocks lower is followed down the
            // way a player would: an ordinary safe drop onto witnessed natural rock with no lava in view. The
            // stairs behind now have a climb in them, so the return route starts again from the cave floor.
            // (Benchmark: a diamond order at Y 41 failed 20 times on "no dry bridge approach" at such a ledge.)
            if (goal != Goal.STONE && !exposed && depth < 48 && floor.usable() && floor.y() == Math.rint(floor.y())
                    && floor.y() < landing.getY() && depth - floor.y() >= 2 && depth - floor.y() <= 3
                    && floor.y() >= (iron || goal == Goal.LAVA ? targetLevel : targetLevel - 3)) {
                var drop = new BlockPos(ahead.getX(), (int) floor.y(), ahead.getZ());
                var origin = new NavigationTerrain(p).at(new NavigationRoute.Cell(here.getX(), here.getZ()));
                if (floor.reachableFrom(origin, floor.y()) && CaveRoute.natural(p.level().getBlockState(drop.below()))
                        && Protection.permits(p, drop) && !claims.building(drop) && !water(p, drop.below())
                        && LavaWatch.visible(p, drop, 2) == null) {
                    Olympus.LOG.info("event=cave_drop agent={} from={} to={}", p.getScoreboardName(),
                            here.toShortString(), drop.toShortString());
                    trail.reset();
                    return new Walk(drop, 0.4);
                }
            }
            // A dry step onto a visible bank is preferable to extending a bridge over it.
            if (!descend && floor.usable() && floor.y() == depth - 1 && depth > targetLevel
                    && (trail.nearBridge(here) || !exposed && goal != Goal.STONE)
                    && LavaWatch.visible(p, ahead.below(), 2) == null)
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
            if (floor == NavigationRoute.Surface.DANGER && !overWater) {
                trail.hazard(ahead.below());
                return fail("hazard below next tread: " + terrainHazard(p, ahead, landing));
            }
            if (claims.building(step) || claims.inYard(step) || !Protection.permits(p, step))
                return fail("protected landing");
            if (repair == null) return fail("need cobblestone for a landing");
            if (!overWater && Place.support(p, step, false) != null && p.level().getBlockState(step).isAir()) {
                repairedFrom = here;
                return tasks.place(repair, step).toStepOn();
            }
            // If there is no lower support, crouch to expose the side of our own tread.
            // The bridge skill verifies the anchor at every step and checks the target again at click time.
            var span = ahead.below();
            var view = new NavigationTerrain(p);
            // Before iron, avoid long, undefended spans into empty space.
            // A short repair toward a witnessed bank remains worthwhile.
            if (!iron && goal != Goal.STONE && !overWater && !bankAhead(p, view, ahead))
                return fail("no bank in sight, turning into rock");
            if (exposed || !trail.canSpan() || !Protection.permits(p, span) || claims.building(span)
                    || claims.inYard(span) || claims.building(here.below()) || claims.inYard(here.below())
                    || !view.clear(ahead.getX() + 0.5, depth - 0.15, ahead.getZ() + 0.5)
                    || !p.level().getBlockState(span).isAir()
                    || !view.at(new NavigationRoute.Cell(here.getX(), here.getZ())).usable())
                return fail("no dry bridge approach");
            repairedFrom = here;
            return new BridgeReach(claims, span, forward, repair);
        }
        // Loose ground over a cave holds only until the next cut beside it. Take it out and lay a stone instead.
        var tread = landing.below();
        var ground = p.level().getBlockState(tread);
        if (!exposed && ground.getBlock() instanceof net.minecraft.world.level.block.FallingBlock && Excavate.loose(ground)
                && stone(p) > 0 && !trail.tread(tread) && !claims.building(tread) && !claims.inYard(tread)
                && Protection.permits(p, tread))
            return new Excavate(claims, tread, ground, Vec3.atBottomCenterOf(landing).subtract(0, 0.01, 0));
        if (exposed && descend && cuts > 0 && (trail.length() == 1 || trail.reachesRavine() && trail.length() <= 12))
            stairhead = here.immutable();
        return new Walk(landing, 0.4);
    }

    /** Dig straight on and take no notice of caves, for a miner who has been going round in one. */
    Prospect blind(boolean on) {
        blind = on;
        return this;
    }
    private boolean blind;

    // A vein often bends behind one ordinary block. Sample exposed rock
    // next to an actual diamond cut, then inspect the newly visible faces.
    // No guessing below our feet, mining ceilings or checking behind walls.
    private Skill exposeBorder(EntityPlayerMPFake p, BlockPos here) {
        for (var ore : seam.reversed()) {
            if (ore.distSqr(here) > 10) continue;
            for (var side : Direction.Plane.HORIZONTAL) {
                var cell = ore.relative(side);
                if (cell.getY() < depth || cell.getY() > depth + 1 || trail.tread(cell)
                        || claims.inYard(cell) || claims.building(cell) || !Protection.permits(p, cell)) continue;
                var point = nearFace(cell, side);
                if (!Sight.hits(Sight.ray(p, point, 4, net.minecraft.world.level.ClipContext.Fluid.ANY), cell)) continue;
                var rock = p.level().getBlockState(cell);
                if (Excavate.stairRock(rock) && Excavate.pick(p, rock) >= 0)
                    return new Excavate(claims, cell, rock, point).tunnelCut();
            }
        }
        return null;
    }

    // A later swing can collect the previous drop while the newest one rolls
    // into a far corner. Check the open seam before treating a count increase
    // as proof everything was collected. Only take a visible, level step.
    private Skill sweepOre(EntityPlayerMPFake p) {
        if (lastProduct == null || swept.size() >= 6) return null;
        var nearby = new java.util.ArrayList<ItemEntity>();
        p.level().getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(ItemEntity.class),
                p.getBoundingBox().inflate(2.5, 1, 2.5), ItemEntity::isAlive, nearby, 16);
        for (var drop : nearby) {
            var pos = drop.blockPosition();
            int distance = pos.atY(depth).distManhattan(p.blockPosition());
            boolean raisedGem = lastProduct == Items.DIAMOND && pos.getY() == depth + 1 && !seam.isEmpty();
            if (!drop.getItem().is(lastProduct) || drop.hasPickUpDelay() || swept.contains(drop.getUUID())
                    || distance < 1 || distance > 3 || pos.getY() != depth && !raisedGem
                    || claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos)
                    || !Salvage.unclaimed(drop) || drop.isInvisibleTo(p) || !p.hasLineOfSight(drop)
                    || !claims.salvage.safe(p, drop)
                    || !MenuActions.hasRoom(p, drop.getItem())) continue;
            // A drop can roll diagonally across an open seam. Close one
            // cardinal step at a time, checking sight and footing again.
            var view = new NavigationTerrain(p);
            for (var side : Direction.Plane.HORIZONTAL) {
                var step = p.blockPosition().relative(side);
                if (pos.atY(depth).distManhattan(step) >= distance || claims.inYard(step) || claims.building(step)
                        || !Protection.canWalk(p, step) || !claims.salvage.safePath(p, Vec3.atCenterOf(step))
                        || LavaWatch.visible(p, step, 2) != null) continue;
                if (!view.at(new NavigationRoute.Cell(step.getX(), step.getZ())).level(depth)) {
                    // A gem can settle at eye level in a sample slit. Open
                    // only the lower face of our own freshly mined pocket.
                    // Reassess the drop and footing after every paid cut.
                    if (!raisedGem || !seam.contains(step.above()) || cuts >= 32 || trail.tread(step)
                            || !Protection.permits(p, step) || packHeavy(p) || !FieldKit.reserve(p, trail).canWorkBranch())
                        continue;
                    var aim = Vec3.atCenterOf(step);
                    if (!Sight.hits(Sight.ray(p, aim, 3, net.minecraft.world.level.ClipContext.Fluid.ANY), step)) continue;
                    var rock = p.level().getBlockState(step);
                    if (Excavate.stairRock(rock) && Excavate.pick(p, rock) >= 0)
                        return new Excavate(claims, step, rock, aim).tunnelCut();
                    continue;
                }
                if (distance == 1) swept.add(drop.getUUID());
                collecting = true;
                return new Walk(step, 0.28, true);
            }
        }
        lastProduct = null;
        return null;
    }

    static Vec3 nearFace(BlockPos target, Direction heading) {
        return Vec3.atCenterOf(target).add(-0.48 * heading.getStepX(), 0, -0.48 * heading.getStepZ());
    }

    /** Open a small sight line on each side every third tread of a level branch. A normal
     * eye-height swing reveals back, side, floor and ceiling faces. Inspect them afresh above.
     * Skip gaps, ores, loose soil, wet rock, return treads and any part of a building. */
    private Skill sample(EntityPlayerMPFake p, BlockPos here) {
        if (Math.floorMod(forward.getAxis() == Direction.Axis.X ? here.getX() : here.getZ(), 3) != 0) return null;
        if (!here.equals(sampleOrigin)) { sampleOrigin = here; sampled = 0; }
        int samples = here.getY() < 0 ? 8 : 2;
        while (sampled < samples) {
            int pass = sampled++;
            var dir = pass % 2 == 0 ? forward.getClockWise() : forward.getCounterClockWise();
            // Extend sideways at eye level. This exposes five new faces
            // without opening the ceiling under a possible lava lake.
            var pos = here.relative(dir, 1 + pass / 2).above();
            var point = nearFace(pos, dir);
            if (claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos) || trail.tread(pos)
                    || !Sight.hits(Sight.ray(p, point, 4, net.minecraft.world.level.ClipContext.Fluid.ANY), pos)) continue;
            var state = p.level().getBlockState(pos);
            if (Excavate.stairRock(state) && !Excavate.ore(state) && Excavate.pick(p, state) >= 0) {
                return new Excavate(claims, pos, state, point).tunnelCut();
            }
        }
        return null;
    }

    private boolean bankAhead(EntityPlayerMPFake p, NavigationTerrain view, BlockPos ahead) {
        int length = Math.min(stone(p), trail.remainingSpans());
        for (int i = 1; i <= length; i++) {
            var bank = ahead.relative(forward, i);
            var surface = view.at(new NavigationRoute.Cell(bank.getX(), bank.getZ()));
            if (surface.usable() && Math.abs(surface.y() - depth) <= 1) return true;
        }
        // A vertical wall has no walkable upper surface to see. Its exposed
        // natural rock at tread height can still support the far end of a
        // short bridge. Check the first hit and reacquire it after every step.
        if (length > 0) {
            var hit = Sight.soil(p, Vec3.atCenterOf(ahead.relative(forward, length).below()));
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == forward.getOpposite()) {
                var face = hit.getBlockPos();
                if (face.getY() >= depth - 1 && face.getY() <= depth + 1 && !claims.inYard(face)
                        && !claims.building(face) && Protection.permits(p, face)
                        && CaveRoute.natural(p.level().getBlockState(face))) return true;
            }
        }
        return false;
    }

    private boolean onBank(EntityPlayerMPFake p, BlockPos here) {
        for (var side : Direction.Plane.HORIZONTAL)
            if (CaveRoute.ravine(p, claims, here, side)) return true;
        var support = here.below();
        return Sight.hits(Sight.soil(p, Vec3.atCenterOf(support)), support)
                && CaveRoute.natural(p.level().getBlockState(support));
    }

    private boolean underRock(EntityPlayerMPFake p) {
        var hit = Sight.ray(p, p.getEyePosition().add(0, 7, 0), Sight.RANGE, net.minecraft.world.level.ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN) return false;
        var pos = hit.getBlockPos();
        return Protection.permits(p, pos) && !claims.inYard(pos) && !claims.building(pos)
                && CaveRoute.natural(p.level().getBlockState(pos));
    }

    // Visible water within a block of the next three cuts: a surface stair there would flood.
    private static boolean wet(EntityPlayerMPFake p, BlockPos ahead) {
        for (var pos : BlockPos.betweenClosed(ahead.offset(-1, -2, -1), ahead.offset(1, 1, 1))) {
            var hit = Sight.ray(p, Vec3.atCenterOf(pos), 6, net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (Sight.hits(hit, pos) && p.level().getBlockState(pos).is(Blocks.WATER)) return true;
        }
        return false;
    }

    /** What a refused tread shows, for the log. */
    private static String terrainHazard(EntityPlayerMPFake p, BlockPos ahead, BlockPos landing) {
        var text = new StringBuilder();
        for (var pos : new BlockPos[]{ahead, landing, landing.below()}) {
            if (!text.isEmpty()) text.append(", ");
            text.append(Sight.sees(p, pos) || p.level().getBlockState(pos).isAir()
                    ? net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(pos).getBlock()).getPath() : "unseen");
        }
        return text.toString();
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

    /**
     * The next cell of the cave for somebody who is still walking, chosen after the same looks as from a stand. Null as soon as there may
     * be anything else to do: the miner then comes to rest, and everything is looked at again from there. One look at the near rock and
     * one at the four neighbours for each cell, as before.
     */
    private Walk onward(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        var here = p.blockPosition();
        if (blind || fleeing != null || source != null || breach != null || lastOre != null || lastProduct != null || !seam.isEmpty()
                || !p.onGround() || p.isInLiquid() || p.getHealth() <= 6 || found.test(p) || visibleLava(p, here) != null) return null;
        trail.record(p, here);
        boolean iron = goal != Goal.IRON && FieldKit.advancedPick(p);
        boolean torch = strides >= 8 && !marker && depth < 55 && inv.countItem(Items.TORCH) > 0;
        if (torch || cuts >= 32 || enough(p, iron, inv.countItem(Items.DIAMOND) > firstDiamonds)
                || !FieldKit.advancedPick(p) && inv.countItem(Items.STONE_PICKAXE) == 0
                || Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0
                || p.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS)
                || iron && goal == Goal.DIAMOND && !FieldKit.reserve(p, trail).canWorkBranch()) return null;
        var offset = p.position().subtract(Vec3.atBottomCenterOf(here));
        if (Math.max(Math.abs(offset.x), Math.abs(offset.z)) > 0.19 || trail.nearBridge(here)) return null;
        for (var side : VEIN) {
            var pos = here.offset(side);
            if (trail.tread(pos) || seen(p, side, pos) == null) continue;
            var state = p.level().getBlockState(pos);
            if (Excavate.ore(state) && value(p, ExposedOre.product(state), false) > 0 || state.is(Blocks.SCULK) || state.is(Blocks.SCULK_VEIN)
                    || state.is(Blocks.SCULK_SHRIEKER) || state.is(Blocks.SCULK_SENSOR)) return null;
        }
        int targetLevel = goal == Goal.LAVA ? LavaMine.LEVEL : iron ? trail.branchLevel(here) : 16;
        var route = CaveRoute.next(p, trail, claims, passage == null ? forward : passage, product -> value(p, product, false));
        return leads(route, here, iron, targetLevel) && bank(p, route, targetLevel) == null ? stride(p, route) : null;
    }

    /** Rubble is no reason to climb home without the obsidian. It only has to leave room for one more stack. */
    private boolean enough(EntityPlayerMPFake p, boolean iron, boolean returning) {
        int raw = p.getInventory().countItem(Items.RAW_IRON);
        return strides >= 8 || returning || goal != Goal.LAVA && packHeavy(p) || !iron && raw > firstIron && raw >= 3;
    }

    private Direction bank(EntityPlayerMPFake p, CaveRoute.Choice route, int targetLevel) {
        return depth > targetLevel && (depth < 48 || trail.reachesRavine() || underRock(p))
                && (route == null || !route.ore() && route.feet().getY() == depth)
                ? CaveRoute.bankStep(p, trail, claims, passage == null ? forward : passage) : null;
    }

    private boolean leads(CaveRoute.Choice route, BlockPos here, boolean iron, int targetLevel) {
        return route != null && route.feet().getY() >= Math.min(targetLevel - (!iron && route.ore() ? 3 : 0), depth)
                && (route.ore() || route.feet().getY() < depth && depth > targetLevel
                || route.chamber() && caveSteps < 8 && !trail.nearLimit()
                || trail.length() < 90 && (iron || caveSteps < 4
                || caveSteps < 16 && claims.nearSettlement(here)));
    }

    /** One cell on. The walk ends just before the middle while the body still moves, so that the next step can follow without a stop. */
    private Walk stride(EntityPlayerMPFake p, CaveRoute.Choice route) {
        attempted = passage = route.heading();
        if (++caveSteps == 1 || route.ore())
            Olympus.LOG.info("event=cave_route agent={} target={} visibleOre={}", p.getScoreboardName(),
                    route.feet().toShortString(), route.ore());
        striding = true;
        return new Walk(route.feet(), 0.3, true).through();
    }

    /** The point through which a block near the stance is seen, or null while something hides it. */
    private Vec3 seen(EntityPlayerMPFake p, BlockPos side, BlockPos pos) {
        var face = side.getY() >= 2 ? Vec3.atBottomCenterOf(pos).add(0, 0.006, 0)
                : side.getY() < 0 ? Vec3.atCenterOf(pos).add(0, 0.47, 0) : Vec3.atCenterOf(pos);
        if (side.getY() == 1 && Math.abs(side.getX() * side.getZ()) == 1 && !seam.isEmpty()) {
            var x = face.add(-0.48 * side.getX(), 0, 0);
            face = Sight.hits(Sight.ray(p, x), pos) ? x : face.add(0, 0, -0.48 * side.getZ());
        } else if (side.getY() == 1 && Math.abs(side.getX() * side.getZ()) >= 2) {
            // Through a sample slit the near edge is visible. Around
            // a corner opened by a vein the opposite edge can be visible.
            var edge = new Vec3(Math.abs(side.getX()) == 1 ? 0.48 * side.getX() : 0, 0,
                    Math.abs(side.getZ()) == 1 ? 0.48 * side.getZ() : 0);
            face = !seam.isEmpty() && Sight.hits(Sight.ray(p, face.add(edge)), pos)
                    ? face.add(edge) : face.subtract(edge);
        }
        if (Sight.hits(Sight.ray(p, face), pos)) return face;
        // The block over a foot-level vein often hides its centre
        // while leaving its near face exposed.
        if (side.getY() != 0) return null;
        face = face.add(-0.48 * Integer.signum(side.getX()), 0, -0.48 * Integer.signum(side.getZ()));
        return Sight.hits(Sight.ray(p, face), pos) ? face : null;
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
