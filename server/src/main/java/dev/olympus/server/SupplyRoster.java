package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Personal supply work only. Explicit orders, survival and crew assignments have their own owners. */
final class SupplyRoster {
    enum Duty { TIMBER, STOCK, FOOD, STONE, SURVEY }

    record Needs(int residents, int boards, int meals, int hungry, int stone, int crewScouts, boolean sandHouse) {
        // Three logs per resident cover a first workbench, sticks and a pick. Keep one opening
        // even if the settlement has plenty, since the stock may be far away or already promised.
        int limit(Duty duty) {
            return switch (duty) {
                case TIMBER -> {
                    int shortage = Math.max(0, residents * 12 - boards);
                    int searches = residents <= 4 ? residents : Math.clamp(Math.ceilDiv(shortage, 72), 1, 4);
                    if (hungry * 3 >= residents) searches = Math.min(searches, 2);
                    // Send a pair during the long survey. Once the masons send their own wood
                    // scouts, let existing trips finish but leave those openings to the crew.
                    if (sandHouse) yield Math.max(0, Math.min(2, searches) - crewScouts);
                    yield Math.max(1, searches - crewScouts);
                }
                case STOCK -> 2;
                case FOOD -> meals < residents * 2 || hungry > 0 ? Math.clamp(Math.ceilDiv(residents, 5), 1, 5) : 0;
                case STONE -> stone < residents * 4 ? Math.clamp(Math.ceilDiv(residents, 10), 1, 3) : 0;
                case SURVEY -> Math.clamp(Math.ceilDiv(residents, 8), 1, 3);
            };
        }
    }

    private record Assignment(UUID id, Duty duty) {}
    private final Map<Agent, Assignment> assignments = new HashMap<>();
    private final Map<Agent, Integer> next = new HashMap<>();
    private int nextCheck;

    int count(Duty duty) {
        int total = 0;
        for (var job : assignments.values()) if (job.duty() == duty) total++;
        return total;
    }

    int supporting() { return assignments.size() - count(Duty.TIMBER); }

    boolean open(Needs needs, Duty duty) { return count(duty) < needs.limit(duty); }

    void start(Agent agent, UUID id, Duty duty) {
        assignments.put(agent, new Assignment(id, duty));
    }

    void finish(Agent agent, UUID id) {
        var job = assignments.get(agent);
        if (job != null && job.id().equals(id)) assignments.remove(agent);
    }

    /** Limit the extra search for a supply job to one resident per planning round. */
    boolean check(Agent agent, int tick) {
        if (tick < nextCheck || tick < next.getOrDefault(agent, 0)) return false;
        next.put(agent, tick + 100);
        nextCheck = tick + 1;
        return true;
    }
}
