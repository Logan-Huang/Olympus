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

    void remember(Visit visit) {
        visits.removeIf(old -> old.distance(visit.x(), visit.y(), visit.z()) < 8 * 8);
        visits.add(visit);
        if (visits.size() > 16) visits.removeFirst();
    }

    Visit nearby(int x, int y, int z, int tick) {
        visits.removeIf(old -> tick - old.tick() > 6000);
        return visits.stream().filter(p -> p.distance(x, y, z) > 12 * 12 && p.distance(x, y, z) < 80 * 80)
                .min(Comparator.comparingDouble(p -> p.distance(x, y, z))).orElse(null);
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
