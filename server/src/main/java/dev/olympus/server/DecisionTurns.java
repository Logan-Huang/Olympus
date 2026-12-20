package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/** Fairness is measured against the stable roster, even if the previous worker is now busy. */
final class DecisionTurns {
    private Agent last;

    /** Start one local job per five residents, within the active navigation budget. */
    static int launches(int residents, Performance.Budget budget) {
        return Math.clamp(Math.ceilDiv(residents, 5), 1, Math.min(3, budget.expansions()));
    }

    static int personal(int residents, Performance.Budget budget, boolean climbing, boolean helping) {
        return Math.max(1, launches(residents, budget) - (climbing ? 1 : 0) - (helping ? 1 : 0));
    }

    List<Agent> order(List<Agent> roster, List<Agent> eligible) {
        if (eligible.size() < 2 || last == null) return eligible;
        int start = roster.indexOf(last) + 1;
        var turns = new ArrayList<Agent>(eligible.size());
        for (int i = 0; i < roster.size(); i++) {
            var agent = roster.get((i + start) % roster.size());
            if (eligible.contains(agent)) turns.add(agent);
        }
        return turns;
    }
    void dispatched(Agent agent) { last = agent; }
}
