package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Choose the next real survival action toward one schematic material: take it from settlement storage,
 * use an existing crew skill, or craft it from the server's own recipes. Returns null when only a
 * supply from the owner or another player can provide it.
 */
final class SchematicSupply {
    private SchematicSupply() {}

    static boolean readyCraft(String item, Map<String, Integer> held) {
        return SchematicRecipes.stocked(item, held) != null;
    }

    /** Reuse a free station before walking out to set up another one. AtBlock
     * still acquires the station and Smelt checks the real menu and contents. */
    static Skill heatHere(Tasks tasks, EntityPlayerMPFake p, String item, int due, Map<String,Integer> held) {
        return heatHere(tasks,p,item,due,held,0);
    }

    static Skill heatHere(Tasks tasks, EntityPlayerMPFake p, String item, int due, Map<String,Integer> held, int sparePlanks) {
        int batch = SchematicMaterials.heatable(item, due, held, sparePlanks);
        if (batch == 0 || !p.onGround() || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
        var oven = Workshop.visible(p, Blocks.FURNACE, pos -> tasks.claims().availableStation(p, pos)
                && !p.level().getBlockState(pos).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT));
        return oven == null ? null : tasks.smelt(item.equals("glass") ? item : "stone", batch, oven);
    }

    /** A payable craft that requires neither a trip nor placing a temporary workbench. */
    static SchematicCraft onSite(Tasks tasks, EntityPlayerMPFake p, String item, int due) {
        if (due < 1 || !p.onGround() || p.containerMenu != p.inventoryMenu || !MenuActions.canUseMenu(p)) return null;
        var have = held(p);
        var recipe = SchematicRecipes.stocked(item, have);
        if (recipe == null) return null;
        var run = SchematicMaterials.allocate(recipe, have);
        int batches = SchematicMaterials.batches(recipe, run, due);
        if (p.getInventory().getFreeSlot() < 0
                && !SchematicCraft.fits(p, recipe, run.inputs(), batches, MenuActions.inventory(p))) return null;
        if (recipe.table() && Workshop.withinReach(p, Blocks.CRAFTING_TABLE, pos -> true) == null) return null;
        return new SchematicCraft(tasks.claims(), recipe, run.inputs(), batches);
    }

    /** Can this exact first run pay for its own output space? Used before sending a builder to storage. */
    static boolean packedCraft(EntityPlayerMPFake p, String item, int due) {
        var have = held(p);
        var recipe = SchematicRecipes.stocked(item, have);
        if (recipe == null || due < 1) return false;
        if (p.getInventory().getFreeSlot() >= 0) return true;
        if (recipe.table() && !have.containsKey("crafting_table") && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null)
            return false;
        var run = SchematicMaterials.allocate(recipe, have);
        int batches = SchematicMaterials.batches(recipe, run, Math.min(64, due));
        return SchematicCraft.fits(p, recipe, run.inputs(), batches, MenuActions.inventory(p));
    }

    static boolean mineral(String item) {
        return item.contains("deepslate") || item.contains("blackstone") || item.contains("diorite")
                || item.contains("andesite") || item.contains("quartz") || item.startsWith("crimson_")
                || item.equals("iron_chain") || item.equals("lantern") || item.equals("lightning_rod")
                || item.equals("iron_ingot") || item.equals("copper_ingot") || item.startsWith("stone_brick")
                || item.equals("glass") || item.equals("glass_pane");
    }

    static Map<String, Integer> held(EntityPlayerMPFake p) {
        var counts = new HashMap<String, Integer>();
        for (var s : MenuActions.inventory(p)) if (s.count() > 0 && !s.id().startsWith("reserved:")) counts.merge(s.id(), s.count(), Integer::sum);
        return counts;
    }

    static Skill next(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                      List<SchematicMaterials.Recipe> recipes, BlockPos avoidFrom, BlockPos avoidTo) {
        return next(tasks, agent, p, item, Math.clamp(due, 1, 64), attempts, recipes, avoidFrom, avoidTo, 0, new HashSet<>());
    }

    private static Skill next(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                              List<SchematicMaterials.Recipe> recipes, BlockPos from, BlockPos to, int depth,
                              HashSet<String> visiting) {
        if (depth > 5 || !visiting.add(item)) return null;
        var have = held(p);
        var ready = SchematicRecipes.stocked(item, have);
        if (ready != null) {
            // Don't skip a payable run for a chest trip or another expedition for the raw ingredient.
            return craft(tasks, agent, p, ready, due, attempts, recipes, from, to, depth, visiting, have);
        }
        if (attempts < 6 && agent != null) {
            var visit = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, item, due));
            if (visit != null) return visit;
        }
        // Only the final in-world placement has an axe step. Ingredients in crafting recipes
        // still have to match the exact recipe inputs.
        String bark = SchematicRules.unstripped(item);
        if (depth == 0 && bark != null) {
            if (FieldTools.best(p, "axe") < 0)
                return next(tasks, agent, p, "wooden_axe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return next(tasks, agent, p, bark, due, attempts, recipes, from, to, depth + 1, visiting);
        }
        if (item.equals("wooden_axe")) return prepareAxe(tasks, p);
        if (HouseEnvelope.log(item) && item.endsWith("_log")) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            return new MaterialTrip(tasks.claims(), p, item, due - have.getOrDefault(item, 0), from, to);
        }
        if (item.equals("iron_ingot") || item.equals("copper_ingot")) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            return new Procure(tasks, agent, item, Math.clamp(due, 1, 16), new MineTrail(), null);
        }
        var nether = NetherMaterial.source(item);
        if (nether != null) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            if (nether.needsPick && Excavate.pick(p, nether.block.defaultBlockState()) < 0)
                return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return new QuartzTrip(tasks, agent, p, due, nether);
        }
        if (item.equals("cobbled_deepslate")) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            if (!new Quarry(tasks.claims(), 1, true).supplied(p, 1))
                return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return new SlateTrip(tasks, agent, p, due);
        }
        if (item.equals("glass") || item.equals("stone") || item.equals("charcoal")) {
            if (item.equals("glass") && have.getOrDefault("sand", 0) + have.getOrDefault("red_sand", 0) == 0)
                return next(tasks, agent, p, "sand", due, attempts, recipes, from, to, depth + 1, visiting);
            // The fourth action is often just placing the furnace. Don't abandon a smelt part way through.
            return CustomSupply.fetch(tasks, agent, p, item, due, attempts);
        }
        var ingredient = FieldMaterials.input(item);
        if (ingredient != null) {
            if (have.getOrDefault(ingredient, 0) > 0)
                return CustomSupply.fetch(tasks, agent, p, item, due, attempts);
            if (!item.equals("terracotta") || have.getOrDefault("clay_ball", 0) >= 4)
                return next(tasks, agent, p, ingredient, due, attempts, recipes, from, to, depth + 1, visiting);
        }
        if (StudioHarvest.supports(item)) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            int missing = Math.max(1, due - have.getOrDefault(item, 0));
            if (item.equals("white_wool") && have.getOrDefault("string", 0) >= 4)
                return tasks.craft("white_wool", Math.min(missing, have.get("string") / 4));
            if (StudioHarvest.sheared(item) && StudioHarvest.shears(p) < 0) {
                if (have.getOrDefault("iron_ingot", 0) >= 2) return tasks.craft("shears", 1);
                var iron = next(tasks, agent, p, "iron_ingot", 2, attempts, recipes, from, to, depth + 1, visiting);
                if (iron != null || !item.equals("white_wool")) return iron;
                return CustomSupply.fetch(tasks, agent, p, item, due, attempts);
            }
            if (item.equals("grass_block") && StudioHarvest.silk(p) < 0) return null;
            if (item.equals("leather") && !Hunt.axe(p)) return prepareAxe(tasks, p);
            return new MaterialTrip(tasks.claims(), p, item, missing, from, to, tasks.settlement);
        }
        // A local recipe wins over crossing the map when its ingredients are already in the pack.
        boolean local = item.endsWith("_terracotta") && have.getOrDefault("terracotta", 0) >= 8
                && have.getOrDefault(item.replace("_terracotta", "_dye"), 0) > 0
                || item.endsWith("sandstone") && have.getOrDefault(item.replace("sandstone", "sand"), 0) >= 4;
        if (FieldMaterials.source(item) && !local) {
            if (agent == null || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return null;
            if (!FieldMaterials.BANK.contains(item) && FieldTools.level(p, "pickaxe") < 1)
                return next(tasks, agent, p, "wooden_pickaxe", 1, attempts, recipes, from, to, depth + 1, visiting);
            return new MaterialTrip(tasks.claims(), p, item, due - have.getOrDefault(item, 0), from, to);
        }
        // The crew's tuned skills first. After repeated failures, for example a bench job that cannot see
        // a table, fall back to the server's own recipe for this item.
        // Use the recipe's exact plank tag all the way down to the species-specific forest trip.
        if ((attempts < 4 || depth > 0) && !HouseEnvelope.family(item, "_planks") && CustomSupply.Cut.price(item, 1) == null
                && !item.contains("deepslate") && !item.contains("blackstone")
                && !item.startsWith("crimson_")) {
            var crew = CustomSupply.fetch(tasks, agent, p, item, due, attempts);
            if (crew != null) return crew;
        }
        if (item.equals("dirt")) return dig(tasks, p, from, to);
        if (item.equals("water_bucket")) {
            if (have.getOrDefault("bucket", 0) > 0) return new FillBucket(tasks.claims());
            return next(tasks, agent, p, "bucket", 1, attempts, recipes, from, to, depth + 1, visiting);
        }
        var recipe = SchematicMaterials.recipe(item, have, recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        if (recipe == null || recipe.kind() != SchematicMaterials.Kind.CRAFT) return null;
        return craft(tasks, agent, p, recipe, due, attempts, recipes, from, to, depth, visiting, have);
    }

    private static Skill craft(Tasks tasks, Agent agent, EntityPlayerMPFake p, SchematicMaterials.Recipe recipe,
                               int due, int attempts, List<SchematicMaterials.Recipe> recipes, BlockPos from, BlockPos to,
                               int depth, HashSet<String> visiting, Map<String, Integer> have) {
        int batches = Math.ceilDiv(due, recipe.count());
        var run = SchematicMaterials.allocate(recipe, have);
        if (!run.missing().isEmpty()) {
            // Prefer conversions from held raw ingredients, then field sources, then deeper recipes.
            var slot = run.missing();
            String lacking = slot.stream().filter(o -> readyCraft(o, have)).findFirst()
                    .or(() -> slot.stream().filter(SchematicPlan.SOURCES::contains).findFirst())
                    .or(() -> slot.stream().filter(SchematicMaterials.sourcing(recipes, SchematicPlan.SOURCES,
                            SchematicPlan.SKILLS)).findFirst()).orElse(slot.getFirst());
            return next(tasks, agent, p, lacking, batches * Math.max(1, count(recipe, lacking)), attempts, recipes, from, to,
                    depth + 1, visiting);
        }
        if (run.affordable() < 1) return null;
        batches = SchematicMaterials.batches(recipe, run, due);
        if (recipe.table() && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) {
            if (have.getOrDefault("crafting_table", 0) == 0)
                return next(tasks, agent, p, "crafting_table", 1, attempts, recipes, from, to, depth + 1, visiting);
            var spot = bench(p, tasks.claims(), from, to);
            return spot == null ? null : new Bench(tasks.place("crafting_table", spot), spot.immutable());
        }
        return new SchematicCraft(tasks.claims(), recipe, run.inputs(), batches);
    }

    /**
     * Dig one visible dirt or grass block from the ground beside the worker, well outside the site. Grass drops dirt.
     * Pillars and temporary faces use it, and the crew can gather it for the plan.
     */
    private static Skill dig(Tasks tasks, EntityPlayerMPFake p, BlockPos from, BlockPos to) {
        if (!MenuActions.hasRoom(p, new net.minecraft.world.item.ItemStack(Items.DIRT))) return null;
        var feet = p.blockPosition();
        var level = p.level();
        var eye = p.getEyePosition();
        var choices = new ArrayList<BlockPos>();
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy : new int[]{-1, 0}) {
            if (Math.abs(dx) + Math.abs(dz) < 2) continue;
            var at = feet.offset(dx, dy, dz);
            // The swing follows the real look ray, which ends at the interaction range. Aim well inside it.
            double reach = eye.distanceTo(top(at));
            if (reach > 4.3 || near(at, from, to, 3) || !seesTop(p, at)) continue;
            var state = level.getBlockState(at);
            if (!state.is(Blocks.DIRT) && !state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.COARSE_DIRT)) continue;
            // Never undermine a block above or open a hole into liquid.
            var above = level.getBlockState(at.above());
            if (!above.isAir() && !above.canBeReplaced() || !above.getFluidState().isEmpty()) continue;
            if (CaveLid.hollow(p, at) || !Protection.permits(p, at) || tasks.claims().building(at) || tasks.claims().inYard(at)
                    || !p.isWithinBlockInteractionRange(at, 0) || Place.occupied(p, at.above())) continue;
            // Nobody falls into a pit this leaves behind.
            if (!ShallowCut.leavesAWayOut(new SchematicRoute.Cell(at.getX(), at.getY(), at.getZ()), cell -> {
                var pos = new BlockPos(cell.x(), cell.y(), cell.z());
                return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
            }, cell -> seesTop(p, new BlockPos(cell.x(), cell.y(), cell.z())))) continue;
            choices.add(at);
        }
        choices.sort(java.util.Comparator.comparingDouble(at -> eye.distanceToSqr(top(at))));
        for (var at : choices) {
            if (!tasks.claims().salvage.safePath(p, top(at))) continue;
            var cut = new Excavate(tasks.claims(), at, level.getBlockState(at), top(at));
            if (tasks.claims().acquire(p, at, cut)) return new CaveLid(tasks.claims(), new FieldCut(tasks.claims(), cut, p, Items.DIRT), at);
        }
        // Nothing to dig from here. Walk out past the site edge.
        return from == null ? null : away(p, from, to, 5);
    }

    /** A walk to visible footing more than {@code margin} blocks outside the site, away from its middle. Null when none shows. */
    static Skill away(EntityPlayerMPFake p, BlockPos from, BlockPos to, int margin) {
        var feet = p.blockPosition();
        var level = p.level();
        double cx = (from.getX() + to.getX()) / 2.0, cz = (from.getZ() + to.getZ()) / 2.0;
        var sides = new ArrayList<>(Direction.Plane.HORIZONTAL.stream().toList());
        sides.sort(java.util.Comparator.comparingDouble(d -> -(d.getStepX() * (feet.getX() - cx) + d.getStepZ() * (feet.getZ() - cz))));
        for (var side : sides) for (int r = 2; r <= 24; r++) for (int dy : new int[]{0, -1, 1}) {
            var spot = feet.relative(side, r).above(dy);
            if (near(spot, from, to, margin)) continue;
            var below = spot.below();
            if (!level.getBlockState(spot).getCollisionShape(level, spot).isEmpty()
                    || !level.getBlockState(spot.above()).getCollisionShape(level, spot.above()).isEmpty()
                    || !level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
                    || !level.getBlockState(spot).getFluidState().isEmpty() || !Protection.permits(p, spot)
                    || !seesTop(p, below)) continue;
            return new Walk(spot, 0.6).surfaceTrip(feet);
        }
        return null;
    }

    /** Ground seen at a shallow angle shows only its top face. */
    private static net.minecraft.world.phys.Vec3 top(BlockPos pos) {
        return new net.minecraft.world.phys.Vec3(pos.getX() + 0.5, pos.getY() + 0.98, pos.getZ() + 0.5);
    }

    private static boolean seesTop(EntityPlayerMPFake p, BlockPos pos) { return Sight.hits(Sight.ray(p, top(pos)), pos); }

    static boolean near(BlockPos at, BlockPos from, BlockPos to, int margin) {
        return from != null && at.getX() >= from.getX() - margin && at.getX() <= to.getX() + margin
                && at.getZ() >= from.getZ() - margin && at.getZ() <= to.getZ() + margin;
    }

    /** Tool handles and a portable table can use local planks regardless of the design's timber. */
    private static Skill prepareAxe(Tasks tasks, EntityPlayerMPFake p) {
        if (FieldTools.best(p, "axe") >= 0) return null;
        var stock = held(p);
        boolean sticks = stock.getOrDefault("stick", 0) >= 2;
        boolean table = stock.getOrDefault("crafting_table", 0) > 0 || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
        int boards = stock.entrySet().stream().filter(e -> HouseEnvelope.family(e.getKey(), "_planks"))
                .mapToInt(Map.Entry::getValue).sum();
        int due = 3 + (sticks ? 0 : 2) + (table ? 0 : 4) - boards;
        if (due > 0) {
            int logs = stock.entrySet().stream().filter(e -> HouseEnvelope.log(e.getKey())).mapToInt(Map.Entry::getValue).sum();
            int cuts = Math.ceilDiv(due, 4);
            return logs > 0 ? tasks.craft("planks", Math.min(cuts, logs)) : tasks.nearbyWood(cuts);
        }
        if (!sticks) return tasks.craft("sticks", 1);
        if (!table) return tasks.craft("crafting_table", 1);
        return Workshop.craft(tasks, p, p.getDirection(), "wooden_axe", 1);
    }

    private static int count(SchematicMaterials.Recipe recipe, String item) {
        int n = 0;
        for (var slot : recipe.slots()) if (slot.contains(item)) n++;
        return n;
    }

    /** The crew's own crafting table beside the site. The builder records it and takes it down in cleanup. */
    record Bench(Skill place, BlockPos spot) implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) { return place.tick(p); }
        @Override public String detail() { return place.detail(); }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return place.yieldForRetreat(p); }
        @Override public void stop(EntityPlayerMPFake p) { place.stop(p); }
    }

    /** A free, visible cell beside the worker but outside the site for a portable crafting table. */
    static BlockPos bench(EntityPlayerMPFake p, Claims claims, BlockPos from, BlockPos to) {
        var feet = p.blockPosition();
        for (int dy : new int[]{0, 1, -1}) for (var d : Direction.Plane.HORIZONTAL) {
            for (int reach = 1; reach <= 2; reach++) {
                var spot = feet.relative(d, reach).above(dy);
                // Place.occupied excludes the actor, whose feet can straddle the cell boundary.
                if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(spot))) continue;
                if (from != null && spot.getX() >= from.getX() - 1 && spot.getX() <= to.getX() + 1
                        && spot.getZ() >= from.getZ() - 1 && spot.getZ() <= to.getZ() + 1) continue;
                var level = p.level();
                if (!seesTop(p, spot.below()) || !level.getBlockState(spot).isAir() || !level.getBlockState(spot.above()).isAir()
                        || !level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), Direction.UP)
                        || claims.building(spot) || !Protection.permits(p, spot) || Place.occupied(p, spot)
                        // A worker near the edge of its cell reaches into the next one. The server refuses that click.
                        || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(spot))) continue;
                if (Place.support(p, spot, true) != null) return spot;
            }
        }
        return null;
    }
}
