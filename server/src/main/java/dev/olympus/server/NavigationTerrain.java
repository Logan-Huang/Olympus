package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A one-tick view. Sample only exposed surfaces reached by an unobstructed ray from the eyes. */
final class NavigationTerrain {
    private static final double[] LEVELS = {0, 1, 0.5, -1.0 / 16, -0.5, -1};
    private static final double[] DESCENDING = {0, 1, 0.5, -1.0 / 16, -0.5, -1, -2, -3};
    /**
     * So far off the side of a wall is looked at where another piece hides its middle. From farther away the ends of a long shore would
     * count as well, and who stands in a closed bay would go and look at them before they swim.
     */
    static final double FACES = 14;
    private final EntityPlayerMPFake player;
    private final ServerLevel level;
    private final Vec3 eye;
    private final boolean descending;
    private final boolean mineStairs;
    private final boolean passing;
    private boolean survey;
    private boolean surfaceOnly;
    private boolean roof;
    void roofTrip() { roof = true; }
    private BlockPos bound;

    /** Where this way leads, see {@link Doorways}. Without it every open door is a way, as for somebody who flees. */
    NavigationTerrain bound(Vec3 goal) {
        bound = BlockPos.containing(goal);
        return this;
    }

    // Only walking opts in. Building sites, sprint-jump lanes and emergency landings
    // still need ordinary traction. This view lasts for one movement decision.
    private boolean allowIce, allowDrifts;
    private boolean sawIce;

    NavigationTerrain onFoot() {
        allowIce = true;
        return overDrifts();
    }

    /** Thin snow carries a short step to a drop as well, also where ice stays closed. */
    NavigationTerrain overDrifts() {
        allowDrifts = true;
        return this;
    }

    /** Snow of two to five layers, at most half a block high. A walker steps on and off it without a jump, as the
     * router of a building site expects. Deeper snow, building checks and drops keep asking for a full block. */
    private boolean drift(BlockState state) {
        return allowDrifts && passing && !survey && state.is(Blocks.SNOW) && state.getValue(SnowLayerBlock.LAYERS) >= 2
                && state.getValue(SnowLayerBlock.LAYERS) <= 5;
    }

    private static double driftTop(BlockPos pos, BlockState state) {
        return pos.getY() + (state.getValue(SnowLayerBlock.LAYERS) - 1) / 8.0;
    }

    boolean sawIce() { return sawIce; }

    static boolean solidIce(BlockState floor) {
        return floor.is(Blocks.ICE) || floor.is(Blocks.PACKED_ICE) || floor.is(Blocks.BLUE_ICE);
    }

    /** When feet straddle two treads, finish a descent toward the lower one
     * or step onto the verified high half to resume a climb. */
    boolean crossTread(Vec3 goal) {
        if (Math.abs(player.getY() - player.getBlockY() - 0.5) > 0.01) return false;
        var box = player.getBoundingBox();
        for (int x = (int)Math.floor(box.minX + 0.001); x < box.maxX - 0.001; x++) {
            for (int z = (int)Math.floor(box.minZ + 0.001); z < box.maxZ - 0.001; z++) {
                var top = at(new Cell(x,z));
                if (!top.usable() || Math.abs(top.y() - player.getY() - 0.5) > 0.01) continue;
                var pos = new BlockPos(x,player.getBlockY(),z);
                var stair = level.getBlockState(pos);
                if (!stair.is(BlockTags.STAIRS)) continue;
                var down = stair.getValue(net.minecraft.world.level.block.StairBlock.FACING).getOpposite();
                var low = pos.relative(down);
                var center = Vec3.atBottomCenterOf(pos);
                if (goal.y < player.getY() && goal.subtract(center).dot(down.getUnitVec3()) > 0.3) {
                    var landing = at(new Cell(low.getX(),low.getZ()));
                    if (landing.usable() && Math.abs(landing.y() - player.getY() + 0.5) < 0.01)
                        center = Vec3.atBottomCenterOf(low);
                }
                Navigator.steer(player, center.subtract(player.position()), true);
                return true;
            }
        }
        return false;
    }

    private Boolean tilled;

    /** Whoever works in a field walks on its wet earth. Everybody else goes round it, but one who stands on it already gets out again. */
    NavigationTerrain overFields() {
        tilled = true;
        return this;
    }

    private boolean tilled() {
        if (tilled == null) tilled = onField(player);
        return tilled;
    }

    static boolean onField(EntityPlayerMPFake p) {
        return p.onGround() && p.level().getBlockState(BlockPos.containing(p.getX(), p.getY() - 0.01, p.getZ())).is(Blocks.FARMLAND);
    }

    NavigationTerrain surfaceTrip() {
        surfaceOnly = true;
        return this;
    }
    /** Farther off than this whoever stands in the way will have gone on by the time a runner gets there. */
    private double crowd = Double.POSITIVE_INFINITY;
    private Surface met;

    NavigationTerrain onTheMove() {
        crowd = 5;
        rays = new HashMap<>();
        scenery = new Scenery(level);
        return this;
    }

    private Cell occupiedLip, vineHeel;
    private final Map<Cell, Surface> observations = new HashMap<>();

    NavigationTerrain(EntityPlayerMPFake player) {
        // Surveys and construction checks must still reject planted flowers.
        this(player, false, false, false);
    }

    // Mobile occupants do not change the shape of the land. All movement, mining
    // and placement checks still use ordinary terrain and their own occupancy vetoes.
    static NavigationTerrain site(EntityPlayerMPFake player) {
        var terrain = grade(player);
        terrain.survey = true;
        return terrain;
    }

    /** The lip of a three-block bank can see the lower level. Preserve full occupancy
     * and plant checks during execution, and never use this to authorize a drop. */
    static NavigationTerrain grade(EntityPlayerMPFake player) {
        return new NavigationTerrain(player, true, false, false);
    }

    NavigationTerrain(EntityPlayerMPFake player, boolean descending) {
        this(player, descending, false);
    }

    NavigationTerrain(EntityPlayerMPFake player, boolean descending, boolean mineStairs) {
        this(player, descending, mineStairs, true);
    }

    private NavigationTerrain(EntityPlayerMPFake player, boolean descending, boolean mineStairs, boolean passing) {
        this.passing = passing;
        this.mineStairs = mineStairs;
        this.player = player;
        this.level = player.level();
        this.eye = player.getEyePosition();
        this.descending = descending;
    }

    Surface at(Cell cell) {
        var surface = observations.computeIfAbsent(cell, this::observe);
        if (surface.usable() && surface.y() < player.getY() - 0.4 && HoleWatch.trap(player, cell.x(), cell.z(), surface.y())) return Surface.UNKNOWN;
        if (!lavaMargin || !surface.usable() || cell.x() == player.getBlockX() && cell.z() == player.getBlockZ()) return surface;
        return margins.computeIfAbsent(cell, this::besideHazard) ? Surface.UNKNOWN : surface;
    }

    // Nether jobs opt in. A floor with a seen hazard on any of its eight sides, or a seen drop onto lava,
    // is never a step, so a route keeps one cell between the body and lava. The occupied cell is exempt.
    private boolean lavaMargin;
    private final Map<Cell, Boolean> margins = new HashMap<>();

    NavigationTerrain lavaMargin() {
        lavaMargin = true;
        return this;
    }

    private boolean besideHazard(Cell cell) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            var side = new Cell(cell.x() + dx, cell.z() + dz);
            var near = observations.computeIfAbsent(side, this::observe);
            if (near == Surface.DANGER) return true;
            if (near.usable()) continue;
            // An unseen floor may be the lip of a lava lake. Look down past it.
            var hit = cast(side.x() + 0.5, player.getY() - 8, side.z() + 0.5);
            if (hit.getType() == HitResult.Type.BLOCK
                    && level.getBlockState(hit.getBlockPos()).is(Blocks.LAVA)) return true;
        }
        return false;
    }

    /** A dry player's toes can hang over water while their heels are still on shore. */
    boolean waterBelowFeet() {
        if (!player.onGround() || player.isInLiquid()) return false;
        var feet = player.blockPosition();
        if (!Protection.permits(player, feet) || !Protection.permits(player, feet.below())) return false;
        var hit = cast(player.getX(), player.getY() - 0.99, player.getZ());
        return hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP
                && hit.getBlockPos().equals(feet.below()) && level.getBlockState(feet.below()).is(Blocks.WATER);
    }

    boolean ice(Cell cell) {
        var floor = at(cell);
        return floor.usable() && solidIce(level.getBlockState(BlockPos.containing(cell.x(), floor.y() - 0.01, cell.z())));
    }

    /** On something that was built and not on the ground, over the house of a crew. */
    boolean onHouse(List<Roofs.House> houses, Cell cell, double y) {
        for (var house : houses) if (house.over(cell.x() + 0.5, y, cell.z() + 0.5)) {
            var state = level.getBlockState(BlockPos.containing(cell.x(), y - 0.01, cell.z()));
            return !Excavate.soil(state) && !Excavate.stairRock(state) && !state.is(BlockTags.SAND) && !state.is(Blocks.GRAVEL);
        }
        return false;
    }

    boolean leaves(Cell cell) {
        var floor = at(cell);
        return floor.usable() && level.getBlockState(BlockPos.containing(cell.x(), floor.y() - 0.01, cell.z()))
                .is(BlockTags.LEAVES);
    }

    // Guard the entire ray, including intervening chunks on a diagonal.
    static boolean loaded(ServerLevel level, BlockPos from, BlockPos to) {
        for (int x = Math.min(from.getX(), to.getX()) >> 4; x <= Math.max(from.getX(), to.getX()) >> 4; x++) {
            for (int z = Math.min(from.getZ(), to.getZ()) >> 4; z <= Math.max(from.getZ(), to.getZ()) >> 4; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    /** A long walk through woods climbs a block under a branch three blocks up, as any player does. */
    private boolean country;

    NavigationTerrain country() {
        country = true;
        return this;
    }

    /**
     * One look at a column for someone who would step into it from height {@code from}, taken with the player's own
     * eyes from where it stands now. A long walk uses this to read a hillside before climbing it.
     */
    LandRoute.Look across(Cell cell, double from) {
        met = null;
        var floor = observe(cell, from, true);
        if (met != null) return LandRoute.Look.taken(met);
        double x = cell.x() + 0.5, z = cell.z() + 0.5;
        if (floor.usable()) return level.getBlockState(BlockPos.containing(x, floor.y() - 0.01, z)).is(BlockTags.LEAVES)
                ? LandRoute.Look.BARRIER : LandRoute.Look.floor(floor);
        if (floor == Surface.DANGER) {
            for (int down = 1; down <= 2; down++) {
                var pos = BlockPos.containing(x, from - down + 0.01, z);
                var hit = cast(x, pos.getY() + 0.85, z);
                if (Sight.hits(hit, pos) && WaterCrossing.safeWater(player, pos, level.getBlockState(pos)))
                    return LandRoute.Look.water(pos.getY() + 1);
            }
            return LandRoute.Look.HAZARD;
        }
        var shut = obstructed(cell, from);
        if (shut != null) return shut;
        // Level ground would show. Where the eyes meet nothing at all it goes down, where they meet the side of a step it goes up.
        return cast(x, from - 0.005, z).getType() == HitResult.Type.MISS ? LandRoute.Look.BELOW : LandRoute.Look.UNSEEN;
    }

    /**
     * Whether water or lava lies level with the ground here. Its surface is a ninth lower, so from a few steps off a look down
     * into the column meets it nearer by, and only one that skims it meets it in the column itself. One more look.
     */
    boolean awash(Cell cell, double from) {
        var hit = cast(cell.x() + 0.5, from - 0.14, cell.z() + 0.5);
        return column(hit, cell) && !level.getFluidState(hit.getBlockPos()).isEmpty();
    }

    /** The ground in this column lies too low to be seen over the edge before it. Whether what shows first behind that edge lies on a slope. One look. */
    boolean slopes(Cell cell, double from) {
        double dx = cell.x() + 0.5 - eye.x, dz = cell.z() + 0.5 - eye.z, gap = Math.hypot(dx, dz), far = LandRoute.entry(eye.x, eye.z, cell);
        if (far < 0.05 || eye.y <= from) return false;
        double out = far + LandRoute.BEHIND;
        var hit = cast(eye.x + dx / gap * out, eye.y + (from + 0.02 - eye.y) * out / far, eye.z + dz / gap * out);
        var at = hit.getLocation();
        return hit.getType() == HitResult.Type.BLOCK && level.getFluidState(hit.getBlockPos()).isEmpty()
                && LandRoute.slope(Math.hypot(at.x - eye.x, at.z - eye.z) - far, from - at.y);
    }

    /** What keeps this column from being walkable, when it is itself in view and not something that hides the column. Null otherwise. */
    private LandRoute.Look obstructed(Cell cell, double from) {
        double x = cell.x() + 0.5, z = cell.z() + 0.5;
        var low = cast(x, from + 0.5, z);
        var high = cast(x, from + 1.5, z);
        // A bank or trunk two blocks high shows its side at both heights. Nobody walks up that.
        if (column(low, cell) && column(high, cell)) return LandRoute.Look.BARRIER;
        // Along the front of a house one piece of the wall hides the middle of the next. The face of that one is in view all the same.
        if (hidden(low, cell) && (low.getBlockPos().getX() == cell.x() || low.getBlockPos().getZ() == cell.z())
                && cell.distance(eye.x, eye.z) <= FACES && faced(cell, from)) return LandRoute.Look.BARRIER;
        for (double offset : DESCENDING) {
            var floor = cast(x, from + offset - 0.005, z);
            if (!column(floor, cell) || floor.getDirection() != Direction.UP) continue;
            // Floor in view, and no room to stand on it: a branch, a fence or an animal in this very column.
            double y = floor.getLocation().y;
            for (double body : new double[]{0.2, 1.1, 1.85}) if (hidden(cast(x, y + body, z), cell)) return null;
            return LandRoute.Look.BARRIER;
        }
        // Looking right down into it, past the depth anyone would jump.
        return !hidden(low, cell) && !hidden(high, cell) && !hidden(cast(x, from - 3.4, z), cell) ? LandRoute.Look.GAP : null;
    }

    /** Whether a side of this column that is turned to the eyes shows two blocks high. At most four looks. */
    private boolean faced(Cell cell, double from) {
        double x = Math.clamp(eye.x, cell.x() + 0.01, cell.x() + 0.99), z = Math.clamp(eye.z, cell.z() + 0.01, cell.z() + 0.99);
        return x != eye.x && wall(x, cell.z() + 0.5, cell, from) || z != eye.z && wall(cell.x() + 0.5, z, cell, from);
    }

    private boolean wall(double x, double z, Cell cell, double from) {
        return column(cast(x, from + 0.5, z), cell) && column(cast(x, from + 1.5, z), cell);
    }

    private static boolean hidden(BlockHitResult hit, Cell cell) {
        return hit.getType() == HitResult.Type.BLOCK && !column(hit, cell);
    }

    private static boolean column(BlockHitResult hit, Cell cell) {
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().getX() == cell.x() && hit.getBlockPos().getZ() == cell.z();
    }

    private Surface observe(Cell cell) { return observe(cell, player.getY(), descending); }

    private Surface observe(Cell cell, double from, boolean descending) {
        BlockPos pos = new BlockPos(cell.x(), (int) Math.floor(from), cell.z());
        if (!loaded(level, player.blockPosition(), pos) || !level.getWorldBorder().isWithinBounds(pos)) {
            return Surface.UNKNOWN;
        }
        double x = cell.x() + 0.5;
        double z = cell.z() + 0.5;
        double[] levels = descending ? DESCENDING : LEVELS;
        // At most two more looks for each cell: from a drift down to the ground it lies on, and at the top
        // of a drift of which another look has met the side.
        double ground = from > pos.getY() && drift(level.getBlockState(player.blockPosition())) ? pos.getY() - from : 0;
        double crest = 0;
        for (int i = 0; i < levels.length + 2; i++) {
            double offset = i < levels.length ? levels[i] : i == levels.length ? ground : crest;
            if (i >= levels.length && offset == 0) continue;
            // The near lip can hide the center of a lower landing. Look at its far edge first.
            double px = offset <= -2 ? x + Math.signum(cell.x() - player.getBlockX()) * 0.48 : x;
            double pz = offset <= -2 ? z + Math.signum(cell.z() - player.getBlockZ()) * 0.48 : z;
            var hit = cast(px, from + offset - 0.005, pz);
            if (hit.getType() != HitResult.Type.BLOCK) continue;
            // From the back of a tread even the next one-block step down can hide behind
            // our own feet. Confirm a full support on its exposed far side. Leave the body
            // and clearance checks at the centre, and never infer a landing through a wall.
            boolean lip = offset == -1 && passing && player.onGround() && player.getY() == pos.getY()
                    && Math.abs(cell.x() - player.getBlockX()) + Math.abs(cell.z() - player.getBlockZ()) == 1
                    && hit.getDirection() == Direction.UP && hit.getBlockPos().equals(player.blockPosition().below());
            if (lip) {
                double farX = x + (cell.x() - player.getBlockX()) * 0.4;
                double farZ = z + (cell.z() - player.getBlockZ()) * 0.4;
                hit = cast(farX, player.getY() - 1.005, farZ);
                if (hit.getType() != HitResult.Type.BLOCK) continue;
            }
            var support = hit.getBlockPos();
            if (support.getX() != cell.x() || support.getZ() != cell.z()) continue;
            if (Protection.blocked(level, support)) return Surface.DANGER;
            var block = level.getBlockState(support);
            boolean ice = allowIce && solidIce(block);
            if (!ice && dangerous(block)) return Surface.DANGER;
            if (hit.getDirection() != Direction.UP) {
                if (drift(block)) crest = driftTop(support, block) - from;
                continue;
            }
            if (lip && (!support.equals(pos.below(2)) || !block.isCollisionShapeFullBlock(level, support))) {
                return Surface.UNKNOWN;
            }
            // Paths sit one sixteenth below grass and soul sand two. Use the ray's actual contact point for the
            // step and headroom tests. They still cannot serve as long-drop landing pads.
            boolean tread = roof && !survey && block.is(BlockTags.STAIRS) && block.getFluidState().isEmpty()
                    && block.getValue(net.minecraft.world.level.block.StairBlock.SHAPE)
                    == net.minecraft.world.level.block.state.properties.StairsShape.STRAIGHT
                    && block.getValue(net.minecraft.world.level.block.StairBlock.HALF)
                    == net.minecraft.world.level.block.state.properties.Half.BOTTOM;
            if (tread) {
                // A ray down the center can touch the half tread. Only walk the full,
                // dry top after confirming it directly on the high side of the step.
                var facing=block.getValue(net.minecraft.world.level.block.StairBlock.FACING);
                var high=cast(x+0.10*facing.getStepX(),support.getY()+0.995,z+0.10*facing.getStepZ());
                if(!Sight.hits(high,support) || high.getDirection()!=Direction.UP
                        || Math.abs(high.getLocation().y-support.getY()-1)>0.01) continue;
                hit=high;
            }
            if (!tread && !block.isCollisionShapeFullBlock(level, support) && !block.is(BlockTags.SLABS)
                    && !block.is(Blocks.DIRT_PATH) && !block.is(Blocks.SOUL_SAND) && !bedUnderfoot(support,block)
                    && !drift(block) && !(block.is(Blocks.FARMLAND) && tilled())) {
                return Surface.UNKNOWN;
            }
            double y = hit.getLocation().y;
            boolean vine = false;
            if (!clear(px, y + 0.2, pz) || !clear(px, y + 1.1, pz) || !clear(px, y + 1.85, pz)) {
                // A recovery can finish inside a vine. Only leave from a witnessed full tread
                // already under the body. Never count the vine as support or a takeoff.
                if (offset != 0 || !passing || !surfaceOnly || mineStairs || roof || survey
                        || y != pos.getY() || y != player.getY() || !player.onGround() || player.isInLiquid()
                        || !player.getBoundingBox().intersects(new AABB(pos)) || ice
                        || !block.isCollisionShapeFullBlock(level, support) || !dryVine(pos)) return Surface.UNKNOWN;
                vine = true;
            }
            var space = new AABB(x - 0.33, y, z - 0.33, x + 0.33, y + 1.8, z + 0.33);
            if (!survey && (cell.x() != player.getBlockX() || cell.z() != player.getBlockZ())
                    && (crowd == Double.POSITIVE_INFINITY ? occupied(space) : comes(cell, space))) {
                met = new Surface(y, false);
                // Keep the cell impassable. Remember only a witnessed, level tread for edge recovery.
                if (!vine && Math.abs(y - player.getY()) <= 0.01) occupiedLip = cell;
                return Surface.UNKNOWN;
            }
            boolean here = offset == 0 && player.getBlockX() == cell.x() && player.getBlockZ() == cell.z();
            if (vine) {
                if (here) return new Surface(y, false);
                vineHeel = cell;
                return Surface.UNKNOWN;
            }
            boolean takeoff = mineStairs && here;
            boolean above = clear(px, y + 2.1, pz, takeoff);
            // Across country the space for a jump at the lower level is enough. More is only asked for before a step down.
            boolean headroom = above && (country && offset > -1 || clear(px, y + 3.1, pz, takeoff));
            // A surface route may skirt a bank. Don't step down beneath the
            // visible stone or soil roof of a shaft to take a shortcut.
            if (surfaceOnly && offset <= -1 && !headroom) {
                var cap = cast(px, y + 3.1, pz);
                if (cap.getType() == HitResult.Type.BLOCK && cap.getDirection() == Direction.DOWN
                        && Protection.permits(player, cap.getBlockPos())
                        && CaveAscent.passageWall(level.getBlockState(cap.getBlockPos()))) return Surface.UNKNOWN;
            }
            // A one-block jump also fits under a low porch when leaving a
            // recessed workstation. Require the underside of a dry eave
            // over this walker's own feet. Never relax the drop test.
            boolean porch = here && passing && !survey && y == pos.getY();
            if (!headroom && (takeoff || porch) && above && clear(px, y + 2.99, pz, takeoff)) {
                var cap = cast(px, y + 3.1, pz);
                var top = pos.above(3);
                boolean solidCap = cap.getType() == HitResult.Type.BLOCK && cap.getDirection() == Direction.DOWN
                        && cap.getBlockPos().equals(top);
                if ((solidCap || cap.getType() == HitResult.Type.MISS) && Protection.permits(player, top)) {
                    var roof = level.getBlockState(top);
                    // A narrow hanging tip can sit beside or above the sample ray.
                    // It leaves at least the same three blocks of vertical clearance
                    // as a dry full ceiling. Never jump onto a spike or cut its base.
                    boolean hanging = roof.is(Blocks.POINTED_DRIPSTONE)
                            && roof.getValue(PointedDripstoneBlock.TIP_DIRECTION) == Direction.DOWN
                            && roof.getFluidState().isEmpty() && y == pos.getY();
                    boolean eave = roof.is(BlockTags.WOODEN_SLABS) || roof.is(BlockTags.PLANKS);
                    headroom = takeoff && hanging || solidCap && !dangerous(roof)
                            && (takeoff && roof.isCollisionShapeFullBlock(level, top) || porch && eave);
                }
            }
            if (ice) sawIce = true;
            boolean drop = !ice && offset <= -2 && headroom && block.isCollisionShapeFullBlock(level, support)
                    && from - y <= player.getAttributeValue(Attributes.SAFE_FALL_DISTANCE)
                    && clear(px, y + 3.85, pz) && (offset > -3 || clear(px, y + 4.85, pz));
            return new Surface(y, headroom || country && above, drop, leaf(cell, y));
        }
        return Surface.UNKNOWN;
    }

    /** What stands beside the free middle of a cell that has just been seen, like an open door. Reads the two blocks the body would be in. */
    private NavigationRoute.Leaf leaf(Cell cell, double y) {
        double minX = 1, minZ = 1, maxX = 0, maxZ = 0;
        for (int up = 0; up < 2; up++) {
            var pos = new BlockPos(cell.x(), (int) Math.floor(y + 0.01) + up, cell.z());
            var state = (scenery == null ? level : scenery).getBlockState(pos);
            if (state.isAir()) continue;
            var shape = state.getCollisionShape(level, pos);
            // The floor itself, a slab or a carpet, is no obstacle.
            if (shape.isEmpty() || pos.getY() + shape.max(Direction.Axis.Y) <= y + 0.01) continue;
            minX = Math.min(minX, shape.min(Direction.Axis.X));
            minZ = Math.min(minZ, shape.min(Direction.Axis.Z));
            maxX = Math.max(maxX, shape.max(Direction.Axis.X));
            maxZ = Math.max(maxZ, shape.max(Direction.Axis.Z));
        }
        if (minX >= maxX || minX < 0.5 && maxX > 0.5 && minZ < 0.5 && maxZ > 0.5) return null;
        return new NavigationRoute.Leaf(cell.x() + minX, cell.z() + minZ, cell.x() + maxX, cell.z() + maxZ);
    }

    private boolean dryVine(BlockPos feet) {
        var head = feet.above();
        if (!Protection.permits(player, feet) || !Protection.permits(player, head)) return false;
        double x = feet.getX() + .5, y = feet.getY(), z = feet.getZ() + .5;
        return cast(x, y + .2, z).getType() == HitResult.Type.MISS
                && cast(x, y + 1.1, z).getType() == HitResult.Type.MISS
                && cast(x, y + 1.85, z).getType() == HitResult.Type.MISS
                && vineColumn(level, feet);
    }

    static boolean vineColumn(ServerLevel level, BlockPos feet) {
        boolean vine = false;
        for (int i = 0; i < 2; i++) {
            var pos = feet.above(i);
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            if (!state.is(Blocks.VINE) || dangerous(state) || !state.getCollisionShape(level, pos).isEmpty()) return false;
            vine = true;
        }
        return vine;
    }

    // After crossing the edge the heels can still overlap the vine. The next sweep
    // may shed that overlap, but the route planner must never select it as a step.
    boolean leavingVine(Cell cell, Vec3 direction) {
        return cell.equals(vineHeel) && movingAway(player.blockPosition(), cell, direction);
    }

    static boolean movingAway(BlockPos feet, Cell heel, Vec3 direction) {
        double x = (feet.getX() - heel.x()) * direction.x, z = (feet.getZ() - heel.z()) * direction.z;
        return x >= 0 && z >= 0 && x + z > 0;
    }

    /** Only for the last stride off a porch. Confirm both exposed halves again
     * while the heels are still on them. A sideways stair is not a descent. */
    boolean porchTread(BlockPos feet, Direction out) {
        var support = feet.below();
        if (!loaded(level, player.blockPosition(), support) || !Protection.canWalk(player, support)) return false;
        var center = Vec3.atBottomCenterOf(feet);
        var side = out.getUnitVec3().scale(.25);
        var top = center.subtract(side);
        var high = cast(top.x, top.y - .005, top.z);
        if (!Sight.hits(high, support) || high.getDirection() != Direction.UP
                || Math.abs(high.getLocation().y - top.y) > .01) return false;
        var state = level.getBlockState(support);
        if (dangerous(state)) return false;
        boolean stair = TimberExit.downhill(state, out);
        if (!stair && !state.isCollisionShapeFullBlock(level, support)) return false;
        var toe = center.add(side).add(0, stair ? -.5 : 0, 0);
        var low = cast(toe.x, toe.y - .005, toe.z);
        return Sight.hits(low, support) && low.getDirection() == Direction.UP
                && Math.abs(low.getLocation().y - toe.y) < .01
                && (player.getY() == top.y || player.getY() == toe.y)
                && clear(top.x, top.y + .2, top.z) && clear(top.x, top.y + 1.85, top.z)
                && !occupied(new AABB(feet).expandTowards(0, 1, 0));
    }

    /** A flat path in daylight, one stair below. Never add this edge to the normal route graph. */
    double porchLanding(BlockPos feet, Direction out) {
        var support = feet.below();
        if (!loaded(level, player.blockPosition(), support) || !Protection.canWalk(player, support)) return Double.NaN;
        var point = Vec3.atBottomCenterOf(feet).add(out.getUnitVec3().scale(.25));
        var hit = cast(point.x, point.y - .07, point.z);
        if (!Sight.hits(hit, support) || hit.getDirection() != Direction.UP) return Double.NaN;
        var state = level.getBlockState(support);
        double y = hit.getLocation().y;
        if (dangerous(state) || !(state.is(Blocks.DIRT_PATH) || state.isCollisionShapeFullBlock(level, support))
                || y > point.y || y < point.y - 1.0 / 16) return Double.NaN;
        double x = feet.getX() + .5, z = feet.getZ() + .5;
        if (!clear(x, y + .2, z) || !clear(x, y + 1.1, z) || !clear(x, y + 1.85, z)
                || !clear(x, y + 2.95, z) || !level.canSeeSky(feet.above())
                || occupied(new AABB(x - .49, y, z - .49, x + .49, point.y + 3, z + .49))) return Double.NaN;
        return y;
    }

    /** Emergency route only. Require the exposed top of a full natural block and
     * recheck the entire drop column, including liquids and mobile occupants. */
    boolean landing(BlockPos feet, Direction side) { return landing(feet, side, 6); }

    /** @param height how much of the column above has to be open and in view */
    boolean landing(BlockPos feet, Direction side, int height) { return landing(feet, side, height, false); }

    /** @param floor whether the floor of a house will do as well as natural ground */
    boolean landing(BlockPos feet, Direction side, int height, boolean floor) {
        var support = feet.below();
        if (!loaded(level, player.blockPosition(), support) || !level.getWorldBorder().isWithinBounds(support)
                || Protection.blocked(level, support)) return false;
        double x = feet.getX() + 0.5, z = feet.getZ() + 0.5;
        double px = x + side.getStepX() * 0.47, pz = z + side.getStepZ() * 0.47;
        var hit = cast(px, feet.getY() - 0.005, pz);
        if (!Sight.hits(hit, support) || hit.getDirection() != Direction.UP) return false;
        var state = level.getBlockState(support);
        if (!(state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.STONE)
                || floor && state.isCollisionShapeFullBlock(level, support)) || dangerous(state)) return false;
        for (int i = 0; i < height; i++) {
            if (!clear(px, feet.getY() + i + 0.4, pz)) return false;
        }
        return !occupied(new AABB(x - .46, feet.getY(), z - .46, x + .46, feet.getY() + height, z + .46));
    }

    private boolean occupied(AABB space) {
        return !level.getEntities(player, space, e -> e.isPushable() && e.isAlive()
                && !e.isInvisibleTo(player) && player.hasLineOfSight(e)).isEmpty();
    }

    /** In how many ticks somebody who runs is this far on. */
    static double soon(double distance) { return Math.clamp((distance - 0.6) / 0.28, 0, 12); }

    /** Whether somebody will stand there by the time a runner gets there, if they go on as they do now. */
    private boolean comes(Cell cell, AABB space) {
        double distance = cell.distance(player.getX(), player.getZ()), soon = soon(distance);
        if (distance >= crowd) return false;
        for (var other : bodies()) {
            var box = other.getBoundingBox();
            if (box.move((other.getX() - other.xo) * soon, 0, (other.getZ() - other.zo) * soon).intersects(space) && !yields(other)) return true;
        }
        return false;
    }

    private Map<Entity, Boolean> yielding;

    /** From here on residents who can be pushed aside without harm are no longer in the way. */
    void press() {
        if (yielding != null) return;
        yielding = new HashMap<>();
        // Among what was looked at in this tick before may be cells that somebody filled.
        observations.clear();
    }

    /**
     * Bodies give way when somebody walks into them, and are pushed on by some of it. That is all right between residents where
     * neither can be pushed off anything: level, dry ground or a wall is in view in the nine columns around both.
     */
    private boolean yields(Entity other) {
        return yielding != null && other instanceof EntityPlayerMPFake
                && yielding.computeIfAbsent(player, this::steady) && yielding.computeIfAbsent(other, this::steady);
    }

    /** At most eighteen rays. */
    private boolean steady(Entity body) {
        if (!body.onGround()) return false;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var cell = new Cell(body.getBlockX() + dx, body.getBlockZ() + dz);
            var hit = cast(cell.x() + 0.5, body.getY() - 0.005, cell.z() + 0.5);
            // A path lies a sixteenth lower than the grass beside it.
            if (hit.getType() == HitResult.Type.MISS) hit = cast(cell.x() + 0.5, body.getY() - 0.07, cell.z() + 0.5);
            if (hit.getType() == HitResult.Type.MISS) return false;
            var at = hit.getBlockPos();
            // A wall beside the body keeps it here, whatever lies behind that wall.
            boolean wall = hit.getDirection().getAxis().isHorizontal() && Math.max(Math.abs(at.getX() - body.getBlockX()), Math.abs(at.getZ() - body.getBlockZ())) <= 1;
            if (!column(hit, cell) && !wall || dangerous(level.getBlockState(at))
                    || !wall && dangerous(level.getBlockState(BlockPos.containing(cell.x(), body.getY() + 0.1, cell.z())))) return false;
        }
        return true;
    }

    /** Whether nobody is about to stand on ground that was free a moment ago. */
    boolean free(Cell cell, double y) {
        double x = cell.x() + 0.5, z = cell.z() + 0.5;
        return !comes(cell, new AABB(x - 0.33, y, z - 0.33, x + 0.33, y + 1.8, z + 0.33));
    }

    boolean company() { return !bodies().isEmpty(); }

    /** Whether somebody stood in the way in one of the looks of this tick. */
    boolean met() { return met != null; }

    /** Whether the body meets somebody within this many ticks at {@code step} a tick, if everybody goes on as they do now. */
    boolean meets(Vec3 step, int ticks) {
        double far = ticks * 0.57;
        return !level.getEntities(player, player.getBoundingBox().inflate(far, 2, far), e -> e.isPushable() && e.isAlive()
                && Stride.meet(e.getX() - player.getX(), e.getZ() - player.getZ(), e.getX() - e.xo - step.x, e.getZ() - e.zo - step.z, ticks, 1)
                && !e.isInvisibleTo(player) && player.hasLineOfSight(e)).isEmpty();
    }

    /** Everybody near enough to matter, looked up once a tick. */
    private List<Entity> bodies;

    private List<Entity> bodies() {
        if (bodies == null) bodies = level.getEntities(player, player.getBoundingBox().inflate(crowd + 3.5, 4, crowd + 3.5), e -> e.isPushable() && e.isAlive()
                && !e.isInvisibleTo(player) && player.hasLineOfSight(e));
        return bodies;
    }

    /** Only finish a one-block step into our own column when another body prevents
     * recentering on the single visible tread under our heels. Never enter that tread. */
    boolean canLeaveCrowdedLip(Cell here, Cell lip) {
        if (!passing || mineStairs || !lip.equals(occupiedLip) || here.blocks(lip) != 1
                || !player.onGround() || player.isInLiquid() || player.isCrouching()
                || player.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) < 1) return false;
        var floor = at(here);
        if (!floor.level(player.getY() - 1) || !floor.jumpClear()) return false;
        var support = BlockPos.containing(here.x(), floor.y() - 0.01, here.z());
        // observe() has already checked the protected areas. Walking off a spawn
        // block does not require breaking or placing permission there.
        if (!level.getBlockState(support).isCollisionShapeFullBlock(level, support)) return false;
        var sweep = player.getBoundingBox().expandTowards(here.x() + 0.5 - player.getX(), -1,
                here.z() + 0.5 - player.getZ());
        return level.getWorldBorder().isWithinBounds(sweep) && !occupied(sweep);
    }

    /** A recent terrain report may be used only when another column now hides its surface. */
    boolean hiddenBehindBank(Cell cell, double y) {
        var top = BlockPos.containing(cell.x(), y - 0.01, cell.z());
        if (!loaded(level, player.blockPosition(), top) || !Protection.permits(player, top)) return false;
        var hit = cast(cell.x() + 0.5, y - 0.005, cell.z() + 0.5);
        var wall = hit.getBlockPos();
        return hit.getType() == HitResult.Type.BLOCK && (wall.getX() != cell.x() || wall.getZ() != cell.z())
                && !Protection.blocked(level, wall) && !dangerous(level.getBlockState(wall));
    }

    boolean clear(double x, double y, double z) {
        return clear(x, y, z, false);
    }

    private boolean clear(double x, double y, double z, boolean takeoff) {
        BlockPos pos = BlockPos.containing(x, y, z);
        if (Protection.blocked(level, pos)) return false;
        if (cast(x, y, z).getType() != HitResult.Type.MISS) return false;
        var state = level.getBlockState(pos);
        // These dry attachments can line a whole lit stair, including its
        // landings. Keep them out of building surveys and all placement checks.
        if ((passing || takeoff) && (state.is(Blocks.GLOW_LICHEN) || state.is(Blocks.SCULK_VEIN)
                || state.is(Blocks.WALL_TORCH) || state.is(Blocks.SOUL_WALL_TORCH)
                || passing && state.is(Blocks.RAIL))) {
            return !dangerous(state) && state.getCollisionShape(level, pos).isEmpty()
                    && Protection.permits(player, pos);
        }
        // Walking into a patch does not authorize a builder to replace or break it.
        // A thin dusting has no collision. Keep the actual dry, witnessed
        // support checks. Never grant a building site or snow removal here.
        // Field workers and anyone already standing in a planted row may walk through
        // a dry crop. It remains occupied for surveys, building and clearing.
        return state.isAir() || state.is(Blocks.TORCH) || cover(state)
                || passing && !survey && state.getBlock() instanceof net.minecraft.world.level.block.CropBlock
                    && tilled() && !dangerous(state) && state.getCollisionShape(level, pos).isEmpty()
                || passing && !survey && state.is(Blocks.SNOW) && !dangerous(state)
                    && state.getCollisionShape(level, pos).isEmpty()
                || passing && (state.is(Blocks.WILDFLOWERS) || state.is(Blocks.PINK_PETALS) || state.is(Blocks.SUGAR_CANE)
                || GardenStock.flower(state) || state.getBlock() instanceof net.minecraft.world.level.block.SaplingBlock || underfoot(state))
                && !dangerous(state) && state.getCollisionShape(level, pos).isEmpty()
                || state.is(BlockTags.WOODEN_DOORS) && state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)
                    && (bound == null || !Doorways.barred(player, pos, bound))
                || (state.is(BlockTags.SLABS) && pos.getY() + 0.5 <= y)
                || drift(state) && driftTop(pos, state) <= y
                || bedUnderfoot(pos,state) && y >= player.getY() || rung(pos, state);
    }

    // A builder who is called off the way up to a roof stands in the cell of the ladder. Let the body step
    // out of its own column only. No route leads through another ladder and nobody builds in its cell.
    private boolean rung(BlockPos pos, BlockState state) {
        return passing && !survey && state.is(Blocks.LADDER) && state.getFluidState().isEmpty()
                && pos.getX() == player.getBlockX() && pos.getZ() == player.getBlockZ();
    }

    // A player can step sideways onto a mattress while fitting furniture.
    // Allow an exit from its observed 9/16 top without routing across other beds.
    private boolean bedUnderfoot(BlockPos pos,BlockState state) {
        return passing && !survey && state.is(BlockTags.BEDS) && player.onGround()
                && Math.abs(player.getY()-pos.getY()-9.0/16)<0.01
                && player.getBoundingBox().intersects(new AABB(pos)) && !dangerous(state);
    }

    /** Flowers, mushrooms and saplings: a walker goes through them, a builder leaves them alone. */
    private static boolean underfoot(BlockState state) {
        return (state.is(BlockTags.SMALL_FLOWERS) || state.is(BlockTags.SAPLINGS) || state.is(Blocks.BROWN_MUSHROOM)
                || state.is(Blocks.RED_MUSHROOM) || state.is(Blocks.SUNFLOWER) || state.is(Blocks.LILAC)
                || state.is(Blocks.PEONY) || state.is(Blocks.ROSE_BUSH)) && !dangerous(state);
    }

    /** Ordinary dry, replaceable undergrowth. Exclude crops, berry bushes and planted saplings. */
    static boolean cover(BlockState state) {
        return state.getFluidState().isEmpty() && state.canBeReplaced() && (state.is(Blocks.SHORT_GRASS)
                || state.is(Blocks.TALL_GRASS) || state.is(Blocks.LEAF_LITTER) || state.is(Blocks.FERN)
                || state.is(Blocks.LARGE_FERN) || state.is(Blocks.SHORT_DRY_GRASS)
                || state.is(Blocks.TALL_DRY_GRASS) || state.is(Blocks.DEAD_BUSH) || state.is(Blocks.BUSH));
    }

    /** Rays of this tick, for somebody on the move. The plan and the feet ask for much the same ones, all from the same eyes. */
    private Map<Vec3, BlockHitResult> rays;
    private Scenery scenery;

    private BlockHitResult cast(double x, double y, double z) {
        var to = new Vec3(x, y, z);
        return rays == null ? ray(to) : rays.computeIfAbsent(to, this::ray);
    }

    private BlockHitResult ray(Vec3 to) {
        return (scenery == null ? level : scenery).clip(new ClipContext(eye, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, player));
    }

    private static boolean dangerous(BlockState state) {
        return !state.getFluidState().isEmpty() || state.getBlock().getFriction() > 0.65F
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.SLIME_BLOCK)
                || state.is(BlockTags.ICE) || state.is(BlockTags.CAMPFIRES)
                || PathType.DAMAGING.isForState(state) || PathType.FIRE.isForState(state);
    }
}
