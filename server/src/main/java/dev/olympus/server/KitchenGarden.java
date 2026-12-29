package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Save loose seeds for a complete garden. Only a witnessed pair of rows may be tended. */
final class KitchenGarden {
    private static final List<String> STEPS = List.of("Save seven wheat seeds", "Prepare tools and any river edging",
            "Lay out two wheat beds", "Tend the wheat", "Harvest and replant", "Bake bread");
    private RiversideGarden.Site field;
    private int missed;
    private int baked;
    private BlockPos unreachable;
    private int revisit;
    private int nextMealCheck;
    private int nextHelper;
    private int failedReturns;
    private int nextSurvey;
    private int nextSeedTrip;
    private int nextGrass;
    private int nextPantry;
    private int fieldMisses;
    private boolean triedTerrace;
    private int nextDrop;
    private int nextFeed;
    private BlockPos scanned;
    private int covered;
    private final List<BlockPos> explored = new ArrayList<>();

    Skill gatherSeeds(Claims claims) { return new SeedSearch(claims); }

    // Nearest first, including exposed tufts a step up or down the slope.
    private record Offset(int x, int y, int z) {}
    private static final List<Offset> GRASS = grassOffsets();

    private static List<Offset> grassOffsets() {
        var offsets = new ArrayList<Offset>();
        for (int radius = 1; radius <= 10; radius++) for (int y : new int[]{0, 1, -1})
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++)
                if (Math.max(Math.abs(x), Math.abs(z)) == radius) offsets.add(new Offset(x, y, z));
        return List.copyOf(offsets);
    }

    /** Seed collecting can start when the first tool is affordable. Keep the wood until the batch is ready. */
    static boolean canBegin(EntityPlayerMPFake p, int boards, int logs) {
        if (p.getInventory().getFreeSlot() < 0) return false;
        int spare = boards + 4 * logs - (p.getInventory().countItem(Items.STICK) >= 2 ? 2 : 4);
        return spare >= 4 || spare >= 0 && (p.getInventory().countItem(Items.CRAFTING_TABLE) > 0
                || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null);
    }

    List<BlockPos> sown() { return field == null ? List.of() : field.plots(); }
    RiversideGarden.Site site() { return field; }

    void restore(List<FieldNotes.Point> saved, boolean rainFed) { field = RiversideGarden.Site.restore(saved, rainFed); }

    boolean rainFed() { return field != null && field.rainFed(); }

    // The location alone is not proof of food. Limit speculative trips
    // across the whole crew, including right after planting or a visit.
    boolean available(int tick) { return field != null && tick >= nextHelper; }
    boolean worthChecking(int tick) { return available(tick) && tick >= nextMealCheck; }
    void checking(int tick) { nextMealCheck = tick + 3600; }

    // Do not send another helper to this aisle before the first takes
    // the actual lease. A different field can be worked in the meantime.
    void dispatch(int tick) {
        nextHelper = tick + 200;
        checking(tick);
    }

    RiversideGarden plant(EntityPlayerMPFake p, Tasks tasks, boolean terrace) {
        return new RiversideGarden(tasks, completed -> {
            field = completed;
            checking(p.level().getServer().getTickCount());
        }, terrace);
    }

    void loaf() { baked++; }

    // A long failed visit can consume the entire original retry interval.
    // Give the grower a shift elsewhere before another distant attempt.
    void returned(int tick, boolean success, boolean worked) {
        checking(tick);
        failedReturns = success ? 0 : Math.min(3, failedReturns + 1);
        revisit = tick + (success ? worked ? 400 : 800 : failedReturns * 1200);
    }

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, int turns) {
        var inv = p.getInventory();
        int wheat = Progression.count(p, Items.WHEAT);
        int seeds = RiversideGarden.seeds(p);
        int tick = p.level().getServer().getTickCount();
        if (tick >= nextPantry && wheat < 3) {
            nextPantry = tick + 120;
            Skill visit = field == null ? Pantry.collect(agent, p, tasks, GardenLayout.SEEDS - seeds, true) : null;
            if (visit == null) visit = Pantry.share(agent, p, tasks, 0,
                    MealPolicy.seedGift(seeds, field != null, missed >= 3));
            if (visit != null) {
                nextPantry = tick + 600;
                return decision(0, visit, seeds, wheat);
            }
        }
        if (baked > 0 && Provisions.count(p) >= 3) return decision(STEPS.size(), null, seeds, wheat);
        if (field == null && wheat < 3 && seeds < GardenLayout.SEEDS) {
            if (tick < nextSeedTrip) return decision(0, null, seeds, wheat);
            if (missed < 3) return decision(0, new SeedSearch(tasks.claims()), seeds, wheat);
            missed = 0;
            unreachable = null;
            if (tick >= nextGrass) {
                var patch = SeedPatch.find(p, tasks);
                if (patch != null) {
                    nextGrass = tick + 1200;
                    covered = 0;
                    return decision(0, patch, seeds, wheat);
                }
            }
            nextSeedTrip = tick + 1200;
            if (agent.slot().equals("Artemis")) return decision(0, null, seeds, wheat);
            return decision(0, new FieldWalk(tasks.claims(), true), seeds, wheat);
        }
        boolean inland = fieldMisses > 0 && Pantry.established(p, tasks)
                || !tasks.settlement.completed().isEmpty() || inv.countItem(Items.BONE) > 0
                || inv.countItem(Items.BONE_MEAL) > 0;
        boolean noTrim = field == null && RiversideGarden.trim(p) == null;
        // Try the smaller plot before sending an equipped grower out to
        // chop a tree solely for edging. Keep the river option on a miss.
        boolean terraceFirst = inland && noTrim && (fieldMisses % 3 == 0
                || inv.getNonEquipmentItems().stream().noneMatch(s -> !s.isEmpty()
                        && (s.is(net.minecraft.tags.ItemTags.LOGS) || s.is(net.minecraft.tags.ItemTags.PLANKS))));
        String recipe = wheat >= 3 ? "bread" : field != null ? null
                : Cultivate.tool(p, true, GardenLayout.HOE) < 0 ? "wooden_hoe"
                : Cultivate.tool(p, false, terraceFirst ? 3 : GardenLayout.SHOVEL) < 0 ? "wooden_shovel"
                : noTrim && !terraceFirst ? "slab" : null;
        if (recipe != null) {
            int step = wheat >= 3 ? 5 : 1;
            int cost = switch (recipe) {
                case "bread" -> 0;
                case "wooden_hoe" -> 2;
                case "wooden_shovel" -> 1;
                default -> 3;
            };
            boolean handles = recipe.startsWith("wooden_") && inv.countItem(Items.STICK) < 2;
            if (handles) cost += 2;
            if (inv.countItem(Items.CRAFTING_TABLE) == 0 && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) cost += 4;
            int logs = 0, boards = 0;
            for (var s : inv.getNonEquipmentItems()) {
                if (s.is(net.minecraft.tags.ItemTags.LOGS)) logs += s.getCount();
                if (s.is(net.minecraft.tags.ItemTags.PLANKS)) boards += s.getCount();
            }
            if (recipe.equals("slab") && cost <= boards
                    && CraftPlan.prepare(recipe, 1, 3, MenuActions.inventory(p)).isEmpty()) cost = boards + 1;
            if (cost > boards) {
                int batches = Math.ceilDiv(cost - boards, 4);
                return decision(step, logs < batches ? tasks.forage(agent, p, batches - logs, missed)
                        : tasks.craft("planks", batches), seeds, wheat);
            }
            if (handles) return decision(1, tasks.craft("sticks", 1), seeds, wheat);
            if (step == 1) return decision(1, Workshop.craft(tasks, p, Civilization.heading(agent, turns),
                    recipe, 1), seeds, wheat);
            return decision(5, new JobSteps() {
                private int loaves;
                @Override String name() { return "baking bread"; }
                @Override public String skillName() { return "craft"; }
                @Override Skill next(EntityPlayerMPFake actor) {
                    loaves = Math.min(8, Progression.count(actor, Items.WHEAT) / 3);
                    return loaves == 0 ? null : Workshop.craft(tasks, actor, Civilization.heading(agent, turns), "bread", loaves);
                }
                @Override void completed(EntityPlayerMPFake actor, Skill child) { baked += loaves; }
            }, seeds, wheat);
        }
        if (field == null) {
            if (tick < nextSurvey) return decision(2, null, seeds, wheat);
            if (fieldMisses % 3 == 0) triedTerrace = false;
            if (++fieldMisses % (inland ? 3 : 2) == 0) {
                nextSurvey = tick + 1200;
                return decision(2, new FieldWalk(tasks.claims(), false), seeds, wheat);
            }
            boolean terrace = terraceFirst || inland && !triedTerrace && fieldMisses % 3 == 2;
            triedTerrace |= terrace;
            return decision(2, plant(p, tasks, terrace), seeds, wheat);
        }
        // Saved locations guide travel. Require fresh evidence of the source and path.
        if (!field.accessible(p, tasks.claims())) return decision(3, null, seeds, wheat);
        var center = field.center();
        if (!available(tick) || !tasks.claims().availableStation(p, center)) return decision(3, null, seeds, wheat);
        if (p.position().distanceToSqr(Vec3.atBottomCenterOf(center)) > 0.64) {
            if (tick >= revisit && p.blockPosition().distSqr(center) < 128 * 128) {
                checking(tick);
                revisit = tick + 400;
                return decision(3, new FieldHelp(tasks, field, true, this), seeds, wheat);
            }
            return decision(3, null, seeds, wheat);
        }
        if (!field.established(p, tasks.claims())) return decision(3, null, seeds, wheat);
        var repair = field.repair(p, tasks.claims());
        if (repair != null) return decision(4, repair, seeds, wheat);
        // Young plants without bone meal won't be ready again after a
        // four-second stroll. Give the grower a real shift for other work.
        revisit = tick + (Farm.slot(p, Items.BONE_MEAL) >= 0 || Farm.slot(p, Items.BONE) >= 0 ? 80 : 600);
        BlockPos young = null;
        for (var plot : field.plots()) {
            if (tasks.claims().inYard(plot) || tasks.claims().building(plot) || tasks.claims().building(plot.below())
                    || !Protection.permits(p, plot) || !Protection.permits(p, plot.below())) continue;
            if (Farm.cropAim(p, plot) == null) continue;
            var state = p.level().getBlockState(plot);
            if (!state.is(Blocks.WHEAT)) continue;
            if (((CropBlock) state.getBlock()).isMaxAge(state)) {
                revisit = tick;
                return decision(4, Farm.ownWheat(tasks.claims(), plot, field), seeds, wheat);
            }
            young = plot;
        }
        if (young != null && tick >= nextFeed) {
            if (Farm.slot(p, Items.BONE_MEAL) >= 0) {
                nextFeed = tick + 10;
                return decision(3, new TendWheat(tasks.claims(), young), seeds, wheat);
            }
            if (Farm.slot(p, Items.BONE) >= 0 && inv.getFreeSlot() >= 0) {
                nextFeed = tick + 10;
                return decision(3, tasks.craft("bone_meal", 1), seeds, wheat);
            }
        }
        return decision(3, null, seeds, wheat);
    }

    private Civilization.Decision decision(int step, Skill work, int seeds, int wheat) {
        var goal = new Civilization.Goal("Grow wheat and bake bread", STEPS, step,
                (field == null ? seeds + "/7 seeds saved" : (rainFed() ? "Rain-fed beds · " : "Two irrigated rows · ")
                        + seeds + " seeds")
                        + " · " + wheat + " wheat · " + baked + " loaves", "");
        return new Civilization.Decision(goal, work);
    }

    /** Look for exposed farmland, not another tree. Avoid repeating the last eight searches. */
    private final class FieldWalk extends JobSteps {
        private final Claims claims;
        private final boolean seeds;
        private BlockPos best;
        private double score = Double.NEGATIVE_INFINITY;
        private int sample;
        private boolean moved;
        private boolean checked;

        FieldWalk(Claims claims, boolean seeds) { this.claims = claims; this.seeds = seeds; }
        @Override String name() { return seeds ? "looking for grass in a new clearing" : "looking for a riverbank"; }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (sample >= 48) return super.tick(p);
            if (!Farm.ready(p)) return Outcome.FAILED;
            if (sample == 0) remember(p.blockPosition());
            var view = new NavigationTerrain(p, true);
            for (int i = 0; i < 3; i++, sample++) {
                var offset = Vec3.directionFromRotation(0, (sample * 22.5f) % 360).scale(12 - 4 * (sample / 16));
                int x = p.getBlockX() + (int) Math.round(offset.x);
                int z = p.getBlockZ() + (int) Math.round(offset.z);
                boolean shore = false;
                if (!seeds) {
                    // Look for the first visible water surface, then inspect the dry approach.
                    var hit = Sight.ray(p, new Vec3(x + .5, p.getY() - .25, z + .5), Sight.RANGE,
                            net.minecraft.world.level.ClipContext.Fluid.ANY);
                    if (hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
                            && p.level().getBlockState(hit.getBlockPos()).is(Blocks.WATER)) {
                        var bank = Vec3.atCenterOf(hit.getBlockPos()).subtract(offset.normalize().scale(3));
                        x = (int) Math.floor(bank.x);
                        z = (int) Math.floor(bank.z);
                        shore = true;
                    }
                }
                var cell = new NavigationRoute.Cell(x, z);
                var floor = view.at(cell);
                if (!floor.usable() || floor.y() != Math.floor(floor.y()) || view.leaves(cell)
                        || p.getY() - floor.y() > 1 && !floor.dropClear()) continue;
                var pos = new BlockPos(x, (int) floor.y(), z);
                if (claims.inYard(pos) || claims.building(pos) || claims.building(pos.below())
                        || !Protection.permits(p, pos) || !Protection.permits(p, pos.below())) continue;
                double merit = explored.stream().mapToDouble(pos::distSqr).min().orElse(0);
                if (merit < 9) continue;
                var soil = p.level().getBlockState(pos.below());
                if (soil.is(Blocks.GRASS_BLOCK) || soil.is(Blocks.DIRT)) merit += 100;
                if (shore) merit += 500;
                if (seeds && Sight.sees(p, pos)) {
                    var tuft = p.level().getBlockState(pos);
                    if (tuft.is(Blocks.SHORT_GRASS) || tuft.is(Blocks.TALL_GRASS)) merit += 300;
                }
                if (merit > score) { best = pos; score = merit; }
            }
            return Outcome.RUNNING;
        }
        private void remember(BlockPos pos) {
            explored.add(pos.immutable());
            if (explored.size() > 8) explored.removeFirst();
        }
        @Override Skill next(EntityPlayerMPFake p) {
            if (moved) {
                // Search the new clearing before accepting another errand back in town.
                if (!seeds || checked || RiversideGarden.seeds(p) >= GardenLayout.SEEDS) return null;
                checked = true;
                return new SeedSearch(claims);
            }
            moved = true;
            var terrain = new NavigationTerrain(p, true);
            var shore = ShoreHop.find(p, terrain);
            if (shore != null) return shore;
            // Near a cliff or stream the only dry exit may be one step away, outside the
            // four-to-twelve block sampling rings. Take that step before a long walk.
            var from = p.blockPosition();
            // A full block directly above three clear blocks still permits a one-block
            // step. Reuse the miner's measured takeoff check only for this short walk.
            var here = new NavigationTerrain(p, true, true).at(new NavigationRoute.Cell(from.getX(), from.getZ()));
            BlockPos exit = null;
            int ways = 0;
            boolean water = false;
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var neighbor = from.relative(side);
                var cell = new NavigationRoute.Cell(neighbor.getX(), neighbor.getZ());
                var floor = terrain.at(cell);
                if (floor == NavigationRoute.Surface.DANGER && Sight.hits(Sight.ray(p,
                        Vec3.atCenterOf(neighbor.below()), Sight.RANGE, net.minecraft.world.level.ClipContext.Fluid.ANY),
                        neighbor.below()) && p.level().getBlockState(neighbor.below()).is(Blocks.WATER)) water = true;
                if (!floor.reachableFrom(here, floor.y()) || floor.y() != Math.floor(floor.y())
                        || terrain.leaves(cell)) continue;
                ways++;
                var feet = neighbor.atY((int) floor.y());
                if (explored.contains(feet) || claims.inYard(feet) || claims.building(feet)
                        || !Protection.permits(p, feet) || !Protection.permits(p, feet.below())) continue;
                if (exit == null || feet.getY() > exit.getY()) exit = feet;
            }
            if (water && ways <= 2 && exit != null) {
                remember(exit);
                return new Walk(exit, 0.22, true);
            }
            if (best == null) return new Relocate(claims);
            remember(best);
            return new Walk(best, 1.65);
        }
    }

    /** Scan each ring once from a stationary viewpoint. Failed seed rolls are not a reason
     * to walk to an empty block or give up on the rest of a visible patch. */
    private final class SeedSearch implements Skill {
        private final Claims claims;
        private int before = -1;
        private int cursor;
        private int limit;
        private int ticks;
        private int cuts;
        private BlockPos target;
        private net.minecraft.world.level.block.state.BlockState tuft;
        private Vec3 point;
        private Skill child;
        private boolean checkDrop;
        private String reason = "";

        SeedSearch(Claims claims) { this.claims = claims; }
        @Override public String skillName() { return "garden"; }
        @Override public String detail() {
            String status = child != null ? child.detail() : reason.isEmpty() ? cuts + " tufts checked" : reason;
            return "gathering wheat seeds · " + status;
        }

        private Outcome failed(String why) {
            reason = why;
            missed++;
            if (target != null) unreachable = target;
            return Outcome.FAILED;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            int seeds = p.getInventory().countItem(Items.WHEAT_SEEDS);
            if (before < 0) {
                before = seeds;
                int radius = missed == 0 ? 3 : missed == 1 ? 6 : 10;
                limit = 12 * radius * (radius + 1);
                if (missed > 0 && p.blockPosition().equals(scanned) && covered < limit) cursor = covered;
                checkDrop = p.level().getServer().getTickCount() >= nextDrop;
            }
            if (seeds > before) {
                missed = 0;
                covered = 0;
                unreachable = null;
                return Outcome.SUCCESS;
            }
            if (++ticks > 480 || !Farm.ready(p)) return failed("search interrupted");
            if (child == null && checkDrop) {
                checkDrop = false;
                child = Provisions.seedDrop(claims, p);
                if (child != null) nextDrop = p.level().getServer().getTickCount() + 100;
            }
            if (child == null && target == null) {
                if (cuts >= 6) return failed("six tufts yielded no seed");
                for (int i = 0; i < 8 && cursor < limit; i++) {
                    var offset = GRASS.get(cursor++);
                    var end = p.blockPosition().offset(offset.x(), offset.y(), offset.z());
                    var ray = Sight.ray(p, Vec3.atBottomCenterOf(end).add(0, 0.12, 0));
                    if (ray == null || ray.getType() != HitResult.Type.BLOCK || ray.isInside()) continue;
                    // A closer tuft may be the first hit on a ray meant for the far side of a slope.
                    var pos = ray.getBlockPos();
                    if (pos.equals(p.blockPosition()) || pos.equals(unreachable) || claims.inYard(pos)
                            || claims.building(pos) || claims.building(pos.below()) || !Protection.permits(p, pos)
                            || !Protection.permits(p, pos.below())) continue;
                    var state = p.level().getBlockState(pos);
                    if (!state.is(Blocks.SHORT_GRASS) && !(state.is(Blocks.TALL_GRASS)
                            && state.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                            == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER)) continue;
                    var aim = Vec3.atBottomCenterOf(pos).add(0, 0.12, 0);
                    if (!Sight.hits(Sight.ray(p, aim), pos)) continue;
                    point = aim;
                    target = pos;
                    tuft = state;
                    if (!p.isWithinBlockInteractionRange(target, 0)) child = new Walk(target, 2.5);
                    break;
                }
                if (target == null) {
                    if (cursor < limit) return Outcome.RUNNING;
                    scanned = p.blockPosition();
                    covered = cursor;
                    return failed("no more reachable grass in view");
                }
            }
            if (child == null) child = new Excavate(claims, target, tuft, point);
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            var done = child;
            done.stop(p);
            child = null;
            if (result == Outcome.FAILED) return failed(done.detail());
            if (done instanceof Excavate) {
                cuts++;
                target = null;
                checkDrop = true;
            } else if (done instanceof Walk) {
                // Inspect the fresh view after reaching a distant patch.
                cursor = 0;
                covered = 0;
            }
            return Outcome.RUNNING;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            if (child != null) child.stop(p);
        }
    }

}
