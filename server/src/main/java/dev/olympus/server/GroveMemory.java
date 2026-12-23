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
    // Keep a longer-lived bearing only after pickups from two distinct
    // columns. Eight logs from one tall trunk still count as one location.
    private record Stand(int rootX, int rootZ, Visit visit, boolean productive, int sent) {}
    private final List<Stand> stands = new ArrayList<>();

    void harvested(Visit visit, java.util.UUID reporter, int rootX, int rootZ) {
        remember(visit, reporter);
        stands.removeIf(s -> visit.tick - s.visit.tick > 12000);
        var previous = stands.stream().filter(s -> s.visit.distance(visit.x, visit.y, visit.z) <= 24 * 24)
                .min(Comparator.comparingDouble(s -> s.visit.distance(visit.x, visit.y, visit.z))).orElse(null);
        boolean confirmed = previous != null && (previous.productive
                || Math.hypot(previous.rootX - rootX, previous.rootZ - rootZ) >= 4);
        if (previous != null) stands.remove(previous);
        stands.add(new Stand(rootX, rootZ, visit, confirmed, previous == null ? visit.tick : previous.sent));
        if (stands.size() > 16) stands.removeFirst();
    }

    /** One extra worker at a time, including the original reporter on a
     * later supply run. A coordinate can guide a walk but never authorize a cut. */
    Visit forest(int x, int y, int z, int tick, java.util.function.Predicate<Visit> permitted) {
        var next = stands.stream().filter(s -> s.productive && tick - s.sent >= 1200
                        && tick - s.visit.tick <= 12000 && Math.abs(s.visit.y - y) <= 24)
                .filter(s -> s.visit.distance(x, y, z) > 24 * 24 && s.visit.distance(x, y, z) <= 192 * 192)
                .filter(s -> permitted.test(s.visit))
                .min(Comparator.comparingDouble(s -> s.visit.distance(x, y, z))).orElse(null);
        if (next == null) return null;
        stands.set(stands.indexOf(next), new Stand(next.rootX, next.rootZ, next.visit, true, tick));
        return next.visit;
    }
    private record Miss(int attempts, int last) {}
    private final java.util.Map<java.util.UUID, Miss> dry = new java.util.HashMap<>();

    // A successful walk to the farm between two empty searches is not a
    // successful timber run. Keep the bearing across unrelated work.
    int failures(java.util.UUID worker, int tick) {
        var miss = dry.get(worker);
        return miss == null || tick - miss.last > 6000 ? 0 : miss.attempts;
    }

    void missed(java.util.UUID worker, int tick) {
        missed(worker, tick, 0);
    }

    /** A long round trip can outlast the ordinary idle expiry. Preserve its starting sector. */
    void missed(java.util.UUID worker, int tick, int prior) {
        dry.put(worker, new Miss(Math.max(prior, failures(worker, tick)) + 1, tick));
    }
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
        dry.remove(reporter);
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
        stands.removeIf(s -> s.visit.distance(x, y, z) < 11 * 11);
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
            default -> {
                int index = Roster.SLOTS.indexOf(slot);
                if (index < 0) throw new IllegalArgumentException("Unrecognized player slot");
                yield index;
            }
        };
        // A stride of four visits all 25 sectors without sending two scouts the same way.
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
