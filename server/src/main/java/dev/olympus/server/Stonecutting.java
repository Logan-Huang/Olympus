package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicMaterials.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Stone and copper shapes from a stonecutter or from the bench, whichever wastes less. Stairs cost one block each at the
 * stonecutter and one and a half at the bench, and cut copper a quarter of what the bench takes. The station costs an
 * ingot, so a crew with little to cut goes on at the bench.
 */
final class Stonecutting {
    private Stonecutting() {}

    /** How far a worker walks to the one that the crew has set down. */
    static final int NEAR = 40;

    static final String WALL = "brick_wall";

    /** A real one-for-one route. A cutter in the drawing or an affordable station is insufficient. */
    static boolean oneWall(Map<String, Integer> bill, SchematicMaterials.Routes routes) {
        return bill.getOrDefault(WALL, 0) == 1 && routes.ways(WALL).stream().anyMatch(r ->
                r.kind() == SchematicMaterials.Kind.STONECUT && r.count() == 1 && r.slots().equals(List.of(List.of("bricks"))));
    }

    /** Quote the input in a private planning window. Only the actual cut can supply the wall. */
    static Map<String, Integer> cutBill(Map<String, Integer> bill) {
        if (bill.getOrDefault(WALL, 0) != 1) return bill;
        var copy = new HashMap<>(bill);
        copy.remove(WALL);
        copy.merge("bricks", 1, Integer::sum);
        return copy;
    }

    /** Recheck a witnessed station without moving the head of a different worker. The actual cut aims afresh. */
    static boolean visibleCutter(Tasks tasks, EntityPlayerMPFake p, BlockPos at) {
        var eye = p.getEyePosition();
        if (at == null || eye.distanceToSqr(Vec3.atCenterOf(at)) > 4.3 * 4.3 || !p.isWithinBlockInteractionRange(at, 0)
                || !Protection.permits(p, at) || !tasks.claims().availableStation(p, at)) return false;
        var hit = Sight.ray(p, Vec3.atCenterOf(at));
        if (!Sight.hits(hit, at) || !p.level().getBlockState(at).is(Blocks.STONECUTTER)) return false;
        var point = hit.getLocation();
        for (var other : p.level().getEntities(p, new AABB(eye, point).inflate(.5), e -> e.isPickable())) {
            var bounds = other.getBoundingBox().inflate(other.getPickRadius());
            if (bounds.contains(eye) || bounds.clip(eye, point).isPresent()) return false;
        }
        return true;
    }

    /** Keep the blocks due for direct placement, even if another worker has some too. */
    static boolean spareBrick(Map<String, Integer> remaining, Map<String, Integer> held) {
        return remaining.getOrDefault(WALL, 0) == 1 && held.getOrDefault(WALL, 0) == 0
                && held.getOrDefault("bricks", 0) > remaining.getOrDefault("bricks", 0);
    }

    /** Only a usable cutter here, or one already in this pack with somewhere legal to put it. */
    static boolean wallHere(Tasks tasks, EntityPlayerMPFake p, Map<String, Integer> held, BlockPos from, BlockPos to) {
        var cut = SchematicRecipes.cut(WALL, held);
        if (cut == null || cut.count() != 1 || !cut.slots().getFirst().contains("bricks")
                || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0) return false;
        var at = Workshop.withinReach(p, Blocks.STONECUTTER, pos -> true);
        if (at != null) return tasks.claims().availableStation(p, at) && UseBlock.aim(p, at, false) != null;
        return held.getOrDefault("stonecutter", 0) > 0 && station(p, held) == CutPlan.Station.CARRIED
                && CutPlan.use(CutPlan.Station.CARRIED, CutPlan.saved(cut, SchematicRecipes::crafts, 1), true)
                && SchematicSupply.bench(p, tasks.claims(), from, to) != null;
    }

    static CutPlan.Station station(EntityPlayerMPFake p, Map<String, Integer> held) {
        if (Workshop.visible(p, Blocks.STONECUTTER) != null || Stations.shared(p, Blocks.STONECUTTER, NEAR) != null) return CutPlan.Station.STANDING;
        if (held.getOrDefault("stonecutter", 0) > 0) return CutPlan.Station.CARRIED;
        return held.getOrDefault("iron_ingot", 0) > 0 && held.getOrDefault("stone", 0) >= 3 ? CutPlan.Station.INGOT : CutPlan.Station.NONE;
    }

    /** A cut at a stonecutter within reach, for whoever has the blocks in the pack. */
    static StonecutterCut here(Tasks tasks, EntityPlayerMPFake p, String item, int due) {
        if (due < 1 || Workshop.withinReach(p, Blocks.STONECUTTER, at -> true) == null) return null;
        var held = SchematicSupply.held(p);
        var cut = SchematicRecipes.cut(item, held);
        return cut == null ? null : cut(tasks, cut, held, due);
    }

    private static StonecutterCut cut(Tasks tasks, Recipe cut, Map<String, Integer> held, int due) {
        return new StonecutterCut(tasks.claims(), cut, SchematicMaterials.allocate(cut, held).inputs().getFirst(), Math.ceilDiv(due, cut.count()));
    }

    /** The next step toward this cut with the blocks in the pack, or null when the bench is the better place for it. */
    static Skill step(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int due, int attempts,
                      Map<String, Integer> held, List<Recipe> recipes, BlockPos from, BlockPos to) {
        var cut = SchematicRecipes.cut(item, held);
        if (cut == null) return null;
        int have = Math.min(due, SchematicMaterials.allocate(cut, held).affordable() * cut.count());
        return prepare(tasks, agent, p, cut, have, attempts, held, recipes, from, to);
    }

    /** What is missing here for a stonecutter that would save this pack a lot of blocks: itself, the ingot or the stone. Null when nothing is. */
    static String lacks(EntityPlayerMPFake p, String item, int due, Map<String, Integer> held) {
        var cut = SchematicRecipes.cut(item, held);
        if (cut == null || station(p, held) != CutPlan.Station.NONE || CutPlan.saved(cut, SchematicRecipes::crafts, due) < CutPlan.SEEK) return null;
        return held.getOrDefault("iron_ingot", 0) == 0 ? "iron_ingot" : "stone";
    }

    /** Get a stonecutter ready for this recipe and cut what is there. Null when the saving does not pay for the station. */
    static Skill prepare(Tasks tasks, Agent agent, EntityPlayerMPFake p, Recipe cut, int due, int attempts,
                         Map<String, Integer> held, List<Recipe> recipes, BlockPos from, BlockPos to) {
        var station = station(p, held);
        int saved = CutPlan.saved(cut, SchematicRecipes::crafts, due);
        boolean bench = !SchematicRecipes.crafts(cut.output()).isEmpty();
        // A worker who gets nowhere with the station goes back to the bench.
        if (bench && attempts >= 6) return null;
        if (station == CutPlan.Station.NONE && attempts < 2 && agent != null && saved >= CutPlan.MAKE) {
            var visit = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, "stonecutter", 1));
            if (visit != null) return visit;
        }
        if (!CutPlan.use(station, saved, bench)) return null;
        return switch (station) {
            case STANDING -> SchematicMaterials.allocate(cut, held).affordable() < 1 ? null : cut(tasks, cut, held, due);
            case CARRIED -> {
                var spot = SchematicSupply.bench(p, tasks.claims(), from, to);
                yield spot == null ? SchematicSupply.drift(p, tasks.claims(), from, to) : new SchematicSupply.Bench(tasks.place("stonecutter", spot), spot.immutable());
            }
            case INGOT, NONE -> SchematicSupply.next(tasks, agent, p, "stonecutter", 1, attempts, recipes, from, to);
        };
    }
}
