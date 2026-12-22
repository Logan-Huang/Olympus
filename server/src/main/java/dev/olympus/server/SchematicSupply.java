package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
        if (attempts < 6 && agent != null) {
            var visit = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, item, due));
            if (visit != null) return visit;
        }
        // The crew's tuned skills first. After repeated failures, for example a bench job that cannot see
        // a table, fall back to the server's own recipe for this item.
        if (attempts < 4 || depth > 0) {
            var crew = CustomSupply.fetch(tasks, agent, p, item, due, attempts);
            if (crew != null) return crew;
        }
        if (item.equals("dirt")) return dig(tasks, p, from, to);
        var have = held(p);
        if (item.equals("water_bucket")) {
            if (have.getOrDefault("bucket", 0) > 0) return new FillBucket(tasks.claims());
            return next(tasks, agent, p, "bucket", 1, attempts, recipes, from, to, depth + 1, visiting);
        }
        var recipe = SchematicMaterials.recipe(item, have, recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        if (recipe == null || recipe.kind() != SchematicMaterials.Kind.CRAFT) return null;
        int batches = Math.ceilDiv(due, recipe.count());
        // Choose one held option per slot. The first slot without stock is what we fetch next.
        var need = new HashMap<String, Integer>();
        var inputs = new ArrayList<String>();
        String lacking = null;
        for (var slot : recipe.slots()) {
            if (slot.isEmpty()) { inputs.add(""); continue; }
            String choice = null;
            for (String option : slot) if (have.getOrDefault(option, 0) - need.getOrDefault(option, 0) > 0) { choice = option; break; }
            if (choice == null) {
                if (lacking == null) lacking = slot.getFirst();
                inputs.add(slot.getFirst());
                continue;
            }
            need.merge(choice, 1, Integer::sum);
            inputs.add(choice);
        }
        if (lacking != null) {
            // Price the slot by the option the crew can source, not just the first listed one.
            for (var slot : recipe.slots()) {
                if (slot.isEmpty() || !slot.contains(lacking)) continue;
                for (String option : slot)
                    if (SchematicMaterials.sourceable(option, recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS)) { lacking = option; break; }
                break;
            }
            return next(tasks, agent, p, lacking, batches * Math.max(1, count(recipe, lacking)), attempts, recipes, from, to,
                    depth + 1, visiting);
        }
        int affordable = Integer.MAX_VALUE;
        for (var e : need.entrySet()) affordable = Math.min(affordable, have.get(e.getKey()) / e.getValue());
        batches = Math.clamp(Math.min(batches, affordable), 1, 16);
        if (recipe.table() && Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) {
            if (have.getOrDefault("crafting_table", 0) == 0)
                return next(tasks, agent, p, "crafting_table", 1, attempts, recipes, from, to, depth + 1, visiting);
            var spot = bench(p, tasks.claims(), from, to);
            return spot == null ? null : new Bench(tasks.place("crafting_table", spot), spot.immutable());
        }
        return new SchematicCraft(tasks.claims(), recipe, inputs, batches);
    }

    /**
     * Dig one visible dirt or grass block from the ground beside the worker, well outside the site. Grass drops dirt.
     * Pillars and temporary faces use it, and the crew can gather it for the plan.
     */
    private static Skill dig(Tasks tasks, EntityPlayerMPFake p, BlockPos from, BlockPos to) {
        if (p.getInventory().getFreeSlot() < 0 && p.getInventory().countItem(net.minecraft.world.item.Items.DIRT) == 0) return null;
        var feet = p.blockPosition();
        var level = p.level();
        var eye = p.getEyePosition();
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy : new int[]{-1, 0}) {
            if (Math.abs(dx) + Math.abs(dz) < 2) continue;
            var at = feet.offset(dx, dy, dz);
            // The swing follows the real look ray, which ends at the interaction range. Aim well inside it.
            double reach = eye.distanceTo(top(at));
            if (reach > 4.3 || reach >= nearest || near(at, from, to, 3)) continue;
            var state = level.getBlockState(at);
            if (!state.is(Blocks.DIRT) && !state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.COARSE_DIRT)) continue;
            // Never undermine a block above or open a hole into liquid.
            var above = level.getBlockState(at.above());
            if (!above.isAir() && !above.canBeReplaced() || !above.getFluidState().isEmpty()) continue;
            if (!Protection.permits(p, at) || tasks.claims().building(at) || tasks.claims().inYard(at)
                    || !p.isWithinBlockInteractionRange(at, 0) || !seesTop(p, at)) continue;
            best = at;
            nearest = reach;
        }
        if (best != null) return new Excavate(tasks.claims(), best, level.getBlockState(best), top(best));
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
        for (var d : Direction.Plane.HORIZONTAL) {
            for (int reach = 1; reach <= 2; reach++) {
                var spot = feet.relative(d, reach);
                if (from != null && spot.getX() >= from.getX() - 1 && spot.getX() <= to.getX() + 1
                        && spot.getZ() >= from.getZ() - 1 && spot.getZ() <= to.getZ() + 1) continue;
                var level = p.level();
                if (!level.getBlockState(spot).isAir() || !level.getBlockState(spot.above()).isAir()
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
