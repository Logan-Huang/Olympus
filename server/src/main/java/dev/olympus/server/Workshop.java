package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Reuse reachable stations, or create a small side alcove off the line of travel. */
final class Workshop {
    private Workshop() {}

    static BlockPos visible(EntityPlayerMPFake p, Block type) {
        return visible(p, type, pos -> true);
    }

    static BlockPos visible(EntityPlayerMPFake p, Block type, java.util.function.Predicate<BlockPos> eligible) {
        var here = p.blockPosition();
        int reach = type == Blocks.CRAFTING_TABLE ? 2 : 4;
        for (int radius = 0; radius <= reach; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy : HEIGHTS) {
                        var pos = here.offset(dx, dy, dz);
                        if (p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > 4.3 * 4.3) continue;
                        if (Sight.sees(p, pos) && p.level().getBlockState(pos).is(type)
                                && Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0)
                                && eligible.test(pos)) return pos;
                    }
                }
            }
        }
        if (type != Blocks.CRAFTING_TABLE && type != Blocks.FURNACE) return null;
        // Search the horizon at several angles. Inspect only the first exposed block on each
        // ray, including tables left by earlier crews. Workbench will walk into reach.
        var eye = p.getEyePosition();
        BlockPos best = null;
        double nearest = 8.5 * 8.5;
        for (int pitch : BEARINGS) {
            for (int yaw = 0; yaw < 360; yaw += pitch >= 30 ? 12 : 6) {
                var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(9)));
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var pos = hit.getBlockPos();
                if (Math.abs(pos.getY() - here.getY()) > (type == Blocks.FURNACE ? 3 : 1)
                        || !p.level().getBlockState(pos).is(type)) continue;
                var distance = eye.distanceToSqr(Vec3.atCenterOf(pos));
                if (distance < nearest && Protection.permits(p, pos) && Sight.sees(p, pos) && eligible.test(pos)) {
                    best = pos.immutable();
                    nearest = distance;
                }
            }
        }
        return best;
    }

    private static final int[] BEARINGS = {1, 10, 18, 30, 42};
    private static final int[] HEIGHTS = {0, -1, 1};

    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, int times) {
        return craft(tasks, p, forward, recipe, times, null);
    }

    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, int times, MineTrail trail) {
        if (!Craft.needsTable(recipe)) return new Craft(recipe, times);
        return new BenchJob(tasks, p.blockPosition().immutable(), forward, recipe, times, trail);
    }

    /** Requests: craft one tool for a player, at a visible or portable table. See {@link Craft#gift}. */
    static Skill gift(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, MineTrail trail) {
        if (!Craft.needsTable(recipe)) return Craft.gift(recipe);
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, recipe, 1, trail);
        job.gift = true;
        return job;
    }

    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, FrameKit.Batch batch) {
        if (!Craft.needsTable(batch.recipe())) return new Craft(batch);
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, batch.recipe(), batch.times(), null);
        job.exact = batch;
        return job;
    }

    /** A table may be packed only by the same uninterrupted job that placed it. */
    static final class BenchJob extends JobSteps {
        private final Tasks tasks;
        private final BlockPos home;
        private final Direction forward;
        private final String recipe;
        private final int times;
        private final MineTrail trail;
        private FrameKit.Batch exact;
        private boolean gift;
        private EntityPlayerMPFake owner;
        private BlockPos placed;
        private BlockPos candidate;
        private boolean crafted;
        private boolean recovered;
        private boolean returned;
        private int preparations;

        private BenchJob(Tasks tasks, BlockPos home, Direction forward, String recipe, int times, MineTrail trail) {
            this.trail = trail;
            this.tasks = tasks;
            this.home = home;
            this.forward = forward;
            this.recipe = recipe;
            this.times = times;
        }

        @Override String name() { return crafted && !recovered && placed != null ? "packing workbench" : "crafting " + recipe; }
        @Override public String skillName() { return "craft"; }

        /** A table this job placed and did not pack up, for example after a failed craft. */
        BlockPos left() { return placed != null && !recovered ? placed : null; }

        boolean owns(EntityPlayerMPFake actor, BlockPos pos) {
            return actor == owner && pos.equals(placed) && !recovered
                    && !tasks.claims().building(pos) && !tasks.claims().inYard(pos);
        }

        @Override Skill next(EntityPlayerMPFake actor) {
            if (crafted && placed == null && !returned && actor.blockPosition().distSqr(home) > 4) {
                returned = true;
                return new Walk(home, 1.25);
            }
            if (crafted) return placed != null && !recovered ? Gather.pack(tasks.claims(), placed, this) : null;
            if (++preparations > 8) return fail("cannot prepare portable workbench");
            var table = placed != null ? placed : visible(actor, Blocks.CRAFTING_TABLE);
            if (table != null) return new Workbench(tasks.claims(),
                    exact != null ? new Craft(exact) : gift ? Craft.gift(recipe) : new Craft(recipe, times), table, this);
            var step = installation(tasks, actor, forward, false, trail);
            candidate = step.placement();
            if (candidate != null) {
                var stock = MenuActions.inventory(actor);
                if (CraftPlan.prepare(recipe, times, 3, exact == null ? stock : exact.inputs(stock)).isEmpty())
                    return fail("insufficient ingredients for " + recipe);
            }
            return step.action();
        }

        @Override void completed(EntityPlayerMPFake actor, Skill child) {
            if (child instanceof Place && candidate != null) {
                // Place confirms both the resulting block and the one-item inventory debit.
                if (!tasks.claims().acquire(actor, candidate, this)) {
                    fail("new workbench claimed");
                    return;
                }
                owner = actor;
                placed = candidate;
            } else if (child instanceof Workbench) {
                crafted = true;
                if (placed == null) tasks.claims().release(this);
            } else if (child instanceof Gather) {
                recovered = true;
                Olympus.LOG.info("event=workbench_packed agent={} recipe={}", actor.getScoreboardName(), recipe);
            }
        }

        @Override public void stop(EntityPlayerMPFake actor) {
            super.stop(actor);
            tasks.claims().release(this);
            owner = null;
        }
    }

    private record Installation(Skill action, BlockPos placement) {}

    static Skill furnace(Tasks tasks, EntityPlayerMPFake p, Direction forward, MineTrail trail) {
        return installation(tasks, p, forward, true, trail).action();
    }

    private static Installation installation(Tasks tasks, EntityPlayerMPFake p, Direction forward, boolean furnace, MineTrail trail) {
        String item = furnace ? "furnace" : "crafting_table";
        if (p.getInventory().countItem(furnace ? Items.FURNACE : Items.CRAFTING_TABLE) == 0)
            return new Installation(tasks.craft(item, 1), null);
        Excavate recess = null;
        for (var side : new Direction[]{forward.getClockWise(), forward.getCounterClockWise(), forward, forward.getOpposite()}) {
            if (furnace && side.getAxis() == forward.getAxis()) continue;
            var pos = p.blockPosition().relative(side);
            // A mine can turn. The nominal heading alone cannot identify the stairs we came down.
            // Protect the support, feet and head of every recorded step from a permanent kiln.
            if (trail != null && (trail.tread(pos) || trail.tread(pos.above())
                    || furnace && (trail.tread(pos.below()) || trail.tread(pos.below(2))))) continue;
            if (!Protection.permits(p, pos) || tasks.claims().building(pos) || tasks.claims().inYard(pos)
                    || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos))) continue;
            var upper = pos.above();
            if (Sight.sees(p, upper)) {
                if (side.getAxis() == forward.getAxis()) continue;
                var cap = p.level().getBlockState(upper);
                if (!tasks.claims().building(upper) && Protection.permits(p, upper)
                        && Excavate.allowed(cap)
                        && (Excavate.brush(cap) || Excavate.soil(cap) || Excavate.pick(p, cap) >= 0)) {
                    recess = new Excavate(tasks.claims(), upper, cap, Vec3.atCenterOf(upper));
                }
                continue;
            }
            var point = Vec3.atCenterOf(pos);
            var hit = Sight.ray(p, point);
            if (hit == null) continue;
            if (hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir()
                    && !Place.occupied(p, pos) && Place.support(p, pos, true) != null)
                return new Installation(furnace ? tasks.place(item, pos).portableKiln() : tasks.place(item, pos), pos);
            // Keep the return route clear. Only side walls may be excavated.
            if (side.getAxis() == forward.getAxis()) continue;
            if (!Sight.hits(hit, pos)) continue;
            var state = p.level().getBlockState(pos);
            if (Excavate.allowed(state)
                    && (Excavate.brush(state) || Excavate.soil(state) || Excavate.pick(p, state) >= 0)) {
                recess = new Excavate(tasks.claims(), pos, state, point);
            }
        }
        if (!furnace) {
            // A worker can be squeezed between trees or standing at the edge of a yard.
            // Check dry diagonals and the next tread before excavating a new alcove.
            var terrain = new NavigationTerrain(p);
            for (var side : Direction.Plane.HORIZONTAL) {
                for (var cell : new BlockPos[]{p.blockPosition().relative(side).relative(side.getClockWise()),
                        p.blockPosition().relative(side, 2)}) {
                    var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
                    if (!floor.usable() || floor.y() != Math.floor(floor.y())) continue;
                    var spot = new BlockPos(cell.getX(), (int) floor.y(), cell.getZ());
                    if (!tasks.claims().inYard(spot) && !tasks.claims().building(spot)
                            && Protection.permits(p, spot) && !Place.occupied(p, spot)
                            && Place.support(p, spot, true) != null && p.level().getBlockState(spot).isAir())
                        return new Installation(tasks.place(item, spot), spot);
                }
            }
        }
        if (recess != null) return new Installation(recess, null);
        return new Installation(new JobSteps() {
            @Override String name() { return "installing " + item; }
            @Override public String skillName() { return "workshop"; }
            @Override Skill next(EntityPlayerMPFake actor) { return fail("no safe side alcove"); }
        }, null);
    }
}
