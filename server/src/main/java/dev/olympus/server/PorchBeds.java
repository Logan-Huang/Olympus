package dev.olympus.server;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Door-relative planting plan. A receipt proposes positions, never soil or supplies. */
record PorchBeds(Courtyard.Door door, List<Spot> spots) {
    enum Detail { PATH, FLOWER, HEDGE }
    record Spot(Detail detail, Courtyard.Tile target, Courtyard.Tile stance) {}

    static FrameKit.Batch trimRecipe(String material, List<CraftPlan.Stack> pack) {
        String cut = material.endsWith("_slab") ? "slab" : material.endsWith("_fence") ? "fence" : null;
        if (cut==null) return null;
        var boards = StudioTimber.species(material)+"_planks";
        var shaped = new FrameKit.Batch(cut,material,1,Map.of());
        if (CraftPlan.prepare(cut,1,3,shaped.inputs(pack)).isPresent()) return shaped;
        if (cut.equals("fence") && pack.stream().filter(s->s.id().equals("stick"))
                .mapToInt(CraftPlan.Stack::count).sum()<2) {
            var sticks = new FrameKit.Batch("sticks","stick",1,Map.of(),boards);
            if (CraftPlan.prepare("sticks",1,2,sticks.inputs(pack)).isPresent()) return sticks;
        }
        var mill = new FrameKit.Batch("planks",boards,1,Map.of());
        return CraftPlan.prepare("planks",1,2,mill.inputs(pack)).isPresent() ? mill : null;
    }

    static PorchBeds from(ProjectJournal.Entry home) {
        if (!home.state().equals("built")) return null;
        var plan = Blueprint.receipt(home.width(), home.depth(), home.cells());
        if (!plan.raised()) return null;
        var local = new BuildLayout(plan, false).local();
        // A legacy cottage can share every timber coordinate with a Studio
        // edition. Geometry alone is not a request for exterior finishing.
        var parts = StudioFittings.parts(home.name(), local.width());
        if (parts.isEmpty() || !StudioHouses.accepts("hearth", local.width(), local.depth())
                || StudioHouses.masonry(local).isEmpty()) return null;
        var plot = Townscape.Plot.at(home.x(), home.y(), home.z(), home.width(), home.depth(), plan.door());
        // Approach the door first, then follow Studio's planting order so
        // each soil face is visible before the solid hedge goes in.
        var beds = parts.stream().filter(part -> part.group().equals("garden"))
                .sorted(Comparator.comparingInt(part -> part.job() == StudioFittings.Job.PATH ? -part.row() : 4))
                .map(part -> {
                    var feet = Courtyard.step(plot, -part.row(), part.across());
                    var detail = Detail.valueOf(part.job().name());
                    var stand = detail == Detail.PATH ? feet
                            : Courtyard.step(plot, 3, Integer.signum(part.across()) * (local.width() / 2 - 1));
                    return new Spot(detail, feet, stand);
                }).toList();
        if (beds.isEmpty() || !beds.getFirst().stance().equals(Courtyard.step(plot, 1, 0))) return null;
        return new PorchBeds(new Courtyard.Door(Courtyard.step(plot, 0, 0), plan.door().item()), beds);
    }
}
