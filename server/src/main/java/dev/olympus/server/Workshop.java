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

    static BlockPos withinReach(EntityPlayerMPFake p, Block type, java.util.function.Predicate<BlockPos> eligible) {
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
        return null;
    }

    static BlockPos visible(EntityPlayerMPFake p, Block type, java.util.function.Predicate<BlockPos> eligible) {
        var close = withinReach(p, type, eligible);
        if (close != null || type != Blocks.CRAFTING_TABLE && type != Blocks.FURNACE) return close;
        var here = p.blockPosition();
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

    static Skill rockPick(Tasks tasks, EntityPlayerMPFake p, Direction forward, MineTrail trail) {
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, "stone_pickaxe", 1, trail);
        job.rockPick = true;
        return job;
    }

    /** Procurement specifically needs stone for ore. */
    static Skill escapePick(Tasks tasks, EntityPlayerMPFake p, Direction forward) {
        return p.getHealth() > 6 ? portablePick(tasks, p, forward, "stone_pickaxe", false) : null;
    }

    /** A wounded miner can use wood to get back out of a stone stair.
     * Only use the bench, sticks and materials already in the pack. */
    static Skill rescuePick(Tasks tasks, EntityPlayerMPFake p, Direction forward, boolean allowSpace) {
        var stone = portablePick(tasks, p, forward, "stone_pickaxe", allowSpace);
        return stone != null ? stone : portablePick(tasks, p, forward, "wooden_pickaxe", allowSpace);
    }

    /** The bench and the sticks a pickaxe is still short of, one craft at a time and out of carried wood. Null when nothing is or can be. */
    static Skill handle(Tasks tasks, EntityPlayerMPFake p) {
        var bag = p.getInventory();
        boolean bench = bag.countItem(Items.CRAFTING_TABLE) > 0, sticks = bag.countItem(Items.STICK) >= 2;
        if (bench && sticks) return null;
        int logs = 0, planks = 0;
        for (var stack : bag.getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) planks = Math.max(planks, stack.getCount());
            else if (stack.is(net.minecraft.tags.ItemTags.LOGS) && CraftPlan.logFamily(FieldTools.id(stack)) != null) logs += stack.getCount();
        }
        int need = (bench ? 0 : 4) + (sticks ? 0 : 2);
        if (planks < need) return logs * 4 + planks >= need && logs > 0 ? tasks.craft("planks", 1) : null;
        return bench ? tasks.craft("sticks", 1) : tasks.craft("crafting_table", 1);
    }

    /** A hungry resident cannot chase a distant table. Borrow a verified
     * bench at hand or place a paid one on the adjacent dry tile. */
    static Skill rescueBread(Tasks tasks, EntityPlayerMPFake p) {
        var bag = p.getInventory();
        if (bag.countItem(Items.WHEAT) < 3 || bag.getFreeSlot() < 0
                && !(bag.countItem(Items.WHEAT) == 3 && bag.countItem(Items.CRAFTING_TABLE) == 1)) return null;
        var close = withinReach(p, Blocks.CRAFTING_TABLE, ignored -> true);
        if (close != null) return new Workbench(tasks.claims(), new Craft("bread", 1), close, null);
        if (p.getInventory().countItem(Items.CRAFTING_TABLE) == 0
                && CraftPlan.prepare("crafting_table", 1, 2, MenuActions.inventory(p)).isEmpty()) return null;
        var spot = temporaryBench(tasks, p, p.getDirection());
        if (spot == null) return null;
        var job = new BenchJob(tasks, p.blockPosition().immutable(), p.getDirection(), "bread", 1, null);
        job.fixedSpot = spot;
        job.emergency = true;
        return job;
    }

    private static Skill portablePick(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, boolean allowSpace) {
        var bag = p.getInventory();
        if (bag.countItem(Items.CRAFTING_TABLE) == 0 || bag.countItem(Items.STICK) < 2
                || FieldTools.redundant(p, recipe)
                || CraftPlan.prepare(recipe, 1, 3, MenuActions.inventory(p)).isEmpty()) return null;
        var cell = temporaryBench(tasks, p, forward);
        if (cell == null) return null;
        // Only make space after verifying both the recipe and a dry place
        // for the bench. Outside an urgent climb an ordinary full pack waits.
        boolean packed = bag.getFreeSlot() < 0;
        if (packed && (!allowSpace || !new MineSpace().clearForPick(p, tasks))) return null;
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, recipe, 1, null);
        job.fixedSpot = cell;
        job.emergency = true;
        if (packed) job.waitForToss = 10;
        return job;
    }

    private static BlockPos temporaryBench(Tasks tasks, EntityPlayerMPFake p, Direction forward) {
        // A one-wide stair has no level side alcove. The previous, lower
        // tread often has a visible top face. Only borrow a dry empty cell.
        for (var side : new Direction[]{forward.getClockWise(), forward.getCounterClockWise(), forward.getOpposite(), forward}) {
            // A snapped pick during descent leaves the previous tread one block higher.
            for (int down : new int[]{0, 1, -1}) {
                var cell = p.blockPosition().relative(side).below(down);
                if (tasks.claims().building(cell) || tasks.claims().inYard(cell) || !Protection.permits(p, cell)
                        || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(cell))
                        || Place.support(p, cell, true) == null || !p.level().getBlockState(cell).isAir()
                        || Place.occupied(p, cell)) continue;
                return cell;
            }
        }
        return null;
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
        private boolean rockPick;
        private BlockPos fixedSpot;
        private boolean emergency;
        private int waitForToss;
        private BlockPos cacheTable, cacheChest;
        private boolean chestPlaced;
        private EntityPlayerMPFake owner;
        private BlockPos placed;
        private BlockPos candidate;
        private boolean crafted;
        private boolean recovered;
        private boolean returned;
        private int preparations;
        private MineSpace baySpace;
        private boolean benchReady;
        private boolean banked;

        boolean banked() { return banked; }

        /** The casting job has already witnessed a dry empty spot. Borrow
         * exactly that cell and pack the table again, with no recess cut. */
        static Skill bucket(Tasks tasks, BlockPos home, BlockPos spot) {
            var job = new BenchJob(tasks, home, Direction.NORTH, "bucket", 1, null);
            job.fixedSpot = spot;
            return job;
        }

        /** Two verified recesses let a miner with a shield install a newly
         * crafted chest before picking the table back up into its freed slot. */
        static Skill cache(Tasks tasks, BlockPos home, Direction forward, MineTrail trail,
                           BlockPos table, BlockPos chest) {
            return cache(tasks, home, forward, trail, table, chest, null);
        }

        /** Same paid chest and bench sequence, limited to a table the
         * injured resident can pack without walking to a distant station. */
        static Skill pantry(Tasks tasks, BlockPos home, BlockPos table, BlockPos chest) {
            if (home.distSqr(table) > 2) throw new IllegalArgumentException("Distant recovery bench");
            var job = new BenchJob(tasks, home, Direction.NORTH, "chest", 1, null);
            job.cacheTable = table;
            job.fixedSpot = table;
            job.cacheChest = chest;
            job.emergency = true;
            return job;
        }

        static Skill cache(Tasks tasks, BlockPos home, Direction forward, MineTrail trail,
                           BlockPos table, BlockPos chest, MineSpace baySpace) {
            var job = new BenchJob(tasks, home, forward, "chest", 1, trail);
            job.baySpace = baySpace;
            job.cacheTable = table;
            job.cacheChest = chest;
            return job;
        }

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

        boolean escaping() { return emergency; }

        boolean owns(EntityPlayerMPFake actor, BlockPos pos) {
            return actor == owner && pos.equals(placed) && !recovered
                    && !tasks.claims().building(pos) && !tasks.claims().inYard(pos);
        }

        @Override Skill next(EntityPlayerMPFake actor) {
            if (waitForToss > 0) {
                waitForToss--;
                return new BuildRow.Settle();
            }
            if (cacheTable != null && (placed == null || crafted && !chestPlaced)) {
                var target = crafted ? cacheChest : cacheTable;
                if (!actor.blockPosition().equals(home) || tasks.claims().building(target)
                        || tasks.claims().inYard(target) || Place.support(actor, target, true) == null
                        || !actor.level().getBlockState(target).isAir()) return fail("mine bay no longer clear");
                if (crafted) return tasks.place("chest", cacheChest);
                if (actor.getInventory().countItem(Items.CRAFTING_TABLE) == 0)
                    return tasks.craft("crafting_table", 1);
                candidate = cacheTable;
                return tasks.place("crafting_table", candidate);
            }
            if (baySpace != null && !benchReady) {
                benchReady = true;
                return baySpace.prepare(home);
            }
            if (baySpace != null && chestPlaced) {
                var deposit = baySpace.deposit(actor, tasks, cacheChest);
                baySpace = null;
                if (deposit != null) return deposit;
            }
            if (escaping() && recovered && !returned && actor.getBlockY() < home.getY() - 1) {
                returned = true;
                return Walk.climbToSafety(fixedSpot);
            }
            if (crafted && placed == null && !returned && actor.blockPosition().distSqr(home) > 4) {
                returned = true;
                return new Walk(home, 1.25);
            }
            if (crafted) return placed != null && !recovered ? Gather.pack(tasks.claims(), placed, this) : null;
            if (++preparations > 8) return fail("cannot prepare portable workbench");
            if (fixedSpot != null && placed == null) {
                candidate = fixedSpot;
                if (!actor.blockPosition().equals(home) || tasks.claims().building(candidate)
                        || tasks.claims().inYard(candidate) || Place.support(actor, candidate, true) == null
                        || !actor.level().getBlockState(candidate).isAir()) return fail("portable bench lost its footing");
                return tasks.place("crafting_table", candidate);
            }
            var table = placed != null ? placed : visible(actor, Blocks.CRAFTING_TABLE);
            if (table != null) return new Workbench(tasks.claims(),
                    exact != null ? new Craft(exact) : gift ? Craft.gift(recipe)
                            : rockPick ? Craft.rockPick() : new Craft(recipe, times), table, this);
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
            if (child instanceof Place && crafted && cacheChest != null) {
                chestPlaced = true;
                if (!tasks.storage().owns(actor, cacheChest)) fail("missing chest receipt");
            } else if (child instanceof AtBlock && chestPlaced) {
                banked = true;
            } else if (child instanceof Place && candidate != null) {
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

    record Installation(Skill action, BlockPos placement) {}

    static Installation fieldOven(Tasks tasks, EntityPlayerMPFake p) {
        return installation(tasks, p, p.getDirection(), true, null);
    }

    static Skill furnace(Tasks tasks, EntityPlayerMPFake p, Direction forward, MineTrail trail) {
        return installation(tasks, p, forward, true, trail).action();
    }

    // A furnace flush with the yard leaves a one-block pit when packed.
    // Keep portable stations out from under visible low wooden eaves.
    private static boolean underEave(EntityPlayerMPFake p, BlockPos spot) {
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(spot).add(0, 3.1, 0), 5);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN)
            return false;
        var cap = hit.getBlockPos();
        if (!cap.equals(spot.above(2)) && !cap.equals(spot.above(3)) || !Protection.permits(p, cap)) return false;
        var state = p.level().getBlockState(cap);
        return state.is(net.minecraft.tags.BlockTags.WOODEN_SLABS) || state.is(net.minecraft.tags.BlockTags.PLANKS);
    }

    private static Installation installation(Tasks tasks, EntityPlayerMPFake p, Direction forward, boolean furnace, MineTrail trail) {
        String item = furnace ? "furnace" : "crafting_table";
        if (p.getInventory().countItem(furnace ? Items.FURNACE : Items.CRAFTING_TABLE) == 0)
            return new Installation(tasks.craft(item, 1), null);
        Excavate recess = null;
        BlockPos drift = null;
        for (var side : new Direction[]{forward.getClockWise(), forward.getCounterClockWise(), forward, forward.getOpposite()}) {
            if (furnace && side.getAxis() == forward.getAxis()) continue;
            var pos = p.blockPosition().relative(side);
            // A mine can turn. The nominal heading alone cannot identify the stairs we came down.
            // Protect the support, feet and head of every recorded step from a permanent kiln.
            if (trail != null && (trail.tread(pos) || trail.tread(pos.above())
                    || furnace && (trail.tread(pos.below()) || trail.tread(pos.below(2))))) continue;
            if (!Protection.permits(p, pos) || tasks.claims().building(pos) || tasks.claims().inYard(pos)
                    || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos))
                    || furnace && underEave(p, pos)) continue;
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
            if (!Place.occupied(p, pos) && (hit.getType() == HitResult.Type.MISS && p.level().getBlockState(pos).isAir()
                    && Place.support(p, pos, true) != null || Place.stationSnow(p, pos) != null))
                return new Installation(furnace ? tasks.place(item, pos).portableKiln() : tasks.place(item, pos), pos);
            if (Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, .06, 0)), pos)
                    && p.level().getBlockState(pos).is(Blocks.SNOW) && !Place.occupied(p, pos)) drift = pos;
            // Keep the return route clear. Only side walls may be excavated.
            if (side.getAxis() == forward.getAxis()) continue;
            if (!Sight.hits(hit, pos)) continue;
            var state = p.level().getBlockState(pos);
            if (Excavate.allowed(state)
                    && (Excavate.brush(state) || Excavate.soil(state) || Excavate.pick(p, state) >= 0)) {
                recess = new Excavate(tasks.claims(), pos, state, point);
            }
        }
        if (!furnace || recess == null) {
            // A worker can be squeezed between trees or standing at the edge of a yard.
            // Check dry diagonals and the next tread before excavating a new alcove.
            var terrain = new NavigationTerrain(p);
            for (var side : Direction.Plane.HORIZONTAL) {
                for (var cell : new BlockPos[]{p.blockPosition().relative(side).relative(side.getClockWise()),
                        p.blockPosition().relative(side, 2)}) {
                    var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
                    if (!floor.usable() || floor.y() != Math.floor(floor.y())) continue;
                    var spot = new BlockPos(cell.getX(), (int) floor.y(), cell.getZ());
                    if (furnace) {
                        // Keep kilns outside the tunnel and every recorded return step, even on a bend.
                        if (spot.getX() == p.getBlockX() || spot.getZ() == p.getBlockZ() || underEave(p, spot)
                                || trail != null && (trail.tread(spot) || trail.tread(spot.above())
                                || trail.tread(spot.below()) || trail.tread(spot.below(2)))) continue;
                    }
                    if (!tasks.claims().inYard(spot) && !tasks.claims().building(spot)
                            && Protection.permits(p, spot) && !Place.occupied(p, spot)
                            && (Place.support(p, spot, true) != null && p.level().getBlockState(spot).isAir()
                            || Place.stationSnow(p, spot) != null))
                        return new Installation(furnace ? tasks.place(item, spot).portableKiln() : tasks.place(item, spot), spot);
                }
            }
        }
        // A drift needs a real cut first. On the next pass the installer
        // rechecks the exposed support and its permission before placing.
        if (drift != null) return new Installation(new SchematicBreak(tasks.claims(), drift).snowOnly(), null);
        if (recess != null) return new Installation(recess, null);
        // Once a stone pick breaks, a miner may have no tool to cut the
        // recess. A portable bench can borrow the dry stair for one craft
        // and be packed before movement resumes. Never leave a kiln here.
        if (!furnace && trail != null && trail.active() && p.getInventory().getFreeSlot() >= 0) {
            var step = temporaryBench(tasks, p, forward);
            if (step != null) return new Installation(tasks.place(item, step), step);
        }
        return new Installation(new JobSteps() {
            @Override String name() { return "installing " + item; }
            @Override public String skillName() { return "workshop"; }
            @Override Skill next(EntityPlayerMPFake actor) { return fail("no safe side alcove"); }
        }, null);
    }
}
