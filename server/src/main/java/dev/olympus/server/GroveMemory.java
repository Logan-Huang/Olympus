package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A pickup is evidence about a location, never a promise that more trees are there. */
final class GroveMemory {
    record Visit(int x, int y, int z, int tick) {
        double distance(int px, int py, int pz) {
            double dx = x - px;
            double dy = y - py;
            double dz = z - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    private final List<Visit> visits = new ArrayList<>();
    private final java.util.Map<Visit, java.util.Set<java.util.UUID>> dispatched = new java.util.HashMap<>();

    void remember(Visit visit) {
        visits.removeIf(old -> old.distance(visit.x(), visit.y(), visit.z()) < 8 * 8);
        visits.add(visit);
        if (visits.size() > 16) visits.removeFirst();
        dispatched.keySet().retainAll(visits);
    }

    /** The reporter is already working here. Another pickup from the same
     * stand must not invite a third scout while a partner is walking over. */
    void remember(Visit visit, java.util.UUID reporter) {
        var workers = new java.util.HashSet<java.util.UUID>();
        workers.add(reporter);
        for (var old : visits) {
            if (visit.tick() - old.tick() < 1200 && old.distance(visit.x(), visit.y(), visit.z()) < 8 * 8)
                workers.addAll(dispatched.getOrDefault(old, java.util.Set.of()));
        }
        remember(visit);
        dispatched.put(visit, workers);
    }

    void searched(int x, int y, int z) {
        if (visits.removeIf(old -> old.distance(x, y, z) < 11 * 11)) dispatched.keySet().retainAll(visits);
    }

    Visit nearby(int x, int y, int z, int tick) {
        return nearby(x, y, z, tick, null);
    }

    /** One nearby pickup may be the last log. Send at most two scouts per report. */
    Visit nearby(int x, int y, int z, int tick, java.util.UUID worker) {
        visits.removeIf(old -> tick - old.tick() > 1800);
        dispatched.keySet().retainAll(visits);
        var visit = visits.stream().filter(p -> Math.abs(p.y() - y) <= 16)
                .filter(p -> worker == null || dispatched.getOrDefault(p, java.util.Set.of()).size() < 2
                        && !dispatched.getOrDefault(p, java.util.Set.of()).contains(worker))
                .filter(p -> p.distance(x, y, z) > 12 * 12 && p.distance(x, y, z) < 80 * 80)
                .min(Comparator.comparingDouble(p -> p.distance(x, y, z))).orElse(null);
        if (worker != null && visit != null)
            dispatched.computeIfAbsent(visit, ignored -> new java.util.HashSet<>()).add(worker);
        return visit;
    }

    // Minecraft yaw increases clockwise from south. Give independent players separate sectors.
    static int bearing(String slot, int failures) {
        int sector = switch (slot) {
            case "Atlas" -> 0;
            case "Iris" -> 1;
            case "Hades" -> 2;
            case "Artemis" -> 3;
            case "Daedalus" -> 4;
            case "Athena" -> 5;
            case "Demeter" -> 6;
            case "Persephone" -> 7;
            case "Hermes" -> 8;
            case "Apollo" -> 9;
            case "Orion" -> 10;
            case "Poseidon" -> 11;
            case "Ares" -> 12;
            case "Hestia" -> 13;
            case "Hephaestus" -> 14;
            default -> throw new IllegalArgumentException("Unrecognized player slot");
        };
        // A stride of four visits all 15 sectors without sending two scouts the same way.
        int count = Roster.SLOTS.size();
        return (sector + Math.floorMod(failures, count) * 4) % count * 360 / count;
    }

    static int radius(String slot, int failures) {
        if (slot.equals("Artemis") || slot.equals("Poseidon")) return failures == 0 ? 56 : 80;
        return switch (failures) {
            case 0 -> 16;
            case 1 -> 32;
            default -> 48;
        };
    }
}
