package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A timber gallery stopped after the doorway or during the adjoining frame can still fund the wings. */
final class GalleryEntrance {
    private GalleryEntrance() {}

    record Candidate(Agent agent, float hp, int food, double distance, int elevation, boolean available,
                     List<CraftPlan.Stack> pack) {
        boolean fits(int index) {
            // A miner directly under the door can still be a long walk from the building site.
            if (distance > 96 * 96 || Math.abs(elevation) > 16 || food <= 6) return false;
            long room = pack.stream().filter(s -> s.count() == 0).count();
            return index == 0 ? hp >= 7 && room >= 2 : hp >= 9 && room >= 4;
        }

        int timber() {
            int value = 0;
            for (var stack : pack) {
                if (stack.id().contains(":")) continue;
                if (HouseEnvelope.log(stack.id())) value += stack.count() * (stack.id().equals("bamboo_block") ? 2 : 4);
                if (HouseEnvelope.family(stack.id(), "_planks")) value += stack.count();
            }
            return value;
        }
    }

    static int lamps(List<CraftPlan.Stack> pack) {
        return Math.min(2, pack.stream().filter(s -> s.id().equals("torch")).mapToInt(CraftPlan.Stack::count).sum());
    }

    /** A replacement needs a free shift of its own. Never cancel the original worker to make room. */
    static List<Agent> select(List<String> names, List<Candidate> residents) {
        return select(names, residents, 0);
    }

    static List<Agent> select(List<String> names, List<Candidate> residents, int waited) {
        return select(names, residents, waited, null);
    }

    static List<Agent> recruit(List<String> names, List<Candidate> residents, int waited, int side, Roster roster) {
        if (side == 0) return select(names, residents, waited);
        var retired = roster.find(names.get(side)).orElse(null);
        var crew = select(names, residents, waited, retired);
        if (!crew.isEmpty() || waited < 300 || retired == null) return crew;
        // The worker from a finished wing can cover an absent foreman or partner.
        // Rotate the vacant role so each name still occurs only once on disk.
        for (int vacancy : List.of(0, 3 - side)) {
            var former = roster.find(names.get(vacancy)).orElse(null);
            if (former == null) continue;
            var roles = new ArrayList<>(names);
            java.util.Collections.swap(roles, vacancy, side);
            crew = select(roles, residents, waited, former);
            if (!crew.isEmpty()) return crew;
        }
        return List.of();
    }

    static List<Agent> select(List<String> names, List<Candidate> residents, int waited, Agent alreadyPaid) {
        var crew = new ArrayList<Agent>();
        for (int i = 0; i < names.size(); i++) {
            if (alreadyPaid != null && names.get(i).equals(alreadyPaid.alias())) {
                crew.add(alreadyPaid);
                continue;
            }
            int index = i;
            var original = residents.stream().filter(c -> c.agent().alias().equals(names.get(index))).findFirst().orElse(null);
            if (original == null && waited < 300) return List.of();
            // The center already has its own light. Prefer a torch carrier for the
            // verandas and keep the largest stocks of raw timber on the side walls.
            var preference = index == 0 ? Comparator.<Candidate>comparingInt(c -> lamps(c.pack())).reversed()
                    .thenComparingDouble(Candidate::distance).thenComparingInt(Candidate::timber)
                    : Comparator.comparingInt(Candidate::timber).reversed().thenComparingDouble(Candidate::distance);
            // Once the entire roster is back on shift, give original builders 15 seconds to
            // finish what they're doing. A substitute leaves the original task untouched.
            boolean keep = original != null && original.fits(index) && (original.available() || waited < 300);
            var worker = keep ? original : residents.stream()
                    .filter(c -> c.available() && c.fits(index) && c.food() >= 10 && c.distance() <= 64 * 64
                            && !names.contains(c.agent().alias()) && !crew.contains(c.agent()))
                    .min(preference)
                    .orElse(null);
            if (worker == null || !worker.available()) return List.of();
            crew.add(worker.agent());
        }
        return List.copyOf(crew);
    }

    static EntranceReturn paid(ProjectJournal.Entry entry) {
        if (entry != null && entry.width() == 7 && entry.depth() == 7
                && (entry.name().equals("Rustic house") || StudioMasonry.edition(entry.name()))) {
            // The cottage crew can reuse a complete door strip and every verified footing.
            // A partial floor or interrupted strip is not a safe starting position.
            try {
                return EntranceReturn.from(entry);
            } catch (IllegalArgumentException incomplete) {
                return null;
            }
        }
        if (entry == null || entry.state().equals("built") || entry.verified().size() < 4
                || !BayHouse.dimensions(entry.width(), entry.depth())
                || StudioHouses.allStyles().stream().filter(style -> !style.equals("watchtower") && !style.equals("lodge"))
                .noneMatch(style -> entry.name().equals(Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house")))
            return null;
        var layout = new BuildLayout(Blueprint.receipt(entry.width(), entry.depth(), entry.cells()), false,
                entry.lockedWood() || StudioMasonry.edition(entry.name()));
        var home = layout.local();
        if (!home.raised() || !home.galleries() || layout.exact()) return null;
        var done = new HashSet<Blueprint.Block>();
        for (int i : entry.verified()) done.add(entry.cells().get(i));
        boolean studio = StudioMasonry.edition(entry.name());
        var expected = new HashSet<Blueprint.Block>();
        for (var b : home.blocks()) {
            // A commissioned stone roof, altered sill or any foundation must keep its original full-kit checks.
            if (b.y() < 0 || StudioMasonry.material(b.item()) && !studio) return null;
            if (b.y() <= 2 && layout.lowerColumn(b) == layout.center()) {
                // Supply checkpoints still include the possible lamps. A foreman
                // who had no torch pays the same door and three rear blocks.
                var cell = layout.world(b);
                if (b.role() != Blueprint.Role.LIGHT || done.contains(cell)) expected.add(cell);
            }
        }
        if (expected.size() < 4 || !done.contains(layout.plan().door())
                || !GalleryWing.resumable(layout, expected, done)) return null;
        return new EntranceReturn(entry, layout, Set.copyOf(done), Set.of(), false);
    }
}
