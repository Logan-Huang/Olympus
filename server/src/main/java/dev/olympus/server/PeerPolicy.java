package dev.olympus.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Decisions from self-reported needs and witnessed outcomes. Never accepts chat as input. */
final class PeerPolicy {
    record Supplies(int logs, int planks, boolean pick, String goal) {
        static Supplies from(List<CraftPlan.Stack> inventory, String goal) {
            int logs = 0, planks = 0;
            boolean pick = false;
            for (var stack : inventory) {
                if (stack.id().contains(":")) continue;
                if (stack.id().endsWith("_log")) logs += stack.count();
                if (stack.id().endsWith("_planks")) planks += stack.count();
                if (stack.id().endsWith("_pickaxe")) pick = true;
            }
            return new Supplies(logs, planks, pick, goal);
        }

        int need() {
            return Math.max(0, switch (goal) {
                case "wood" -> (8 - logs) * 4;
                case "stone", "tools" -> pick ? 0 : 9 - logs * 4 - planks;
                case "balanced" -> 12 - logs * 4 - planks;
                default -> 0;
            });
        }

        int offer(Supplies requester, String item, int available) {
            if (requester.need() == 0 || available < 1 || !TransferPlan.ITEMS.contains(item)) return 0;
            if (item.endsWith("_log") && logs > 8) return 1;
            if (item.endsWith("_planks") && !requester.goal.equals("wood") && planks > 12) {
                return Math.min(Math.min(available, planks - 12), Math.min(4, requester.need()));
            }
            return 0;
        }
    }

    enum Topic { TRADE, REQUEST, RECOVERY, SUCCESS, SHELTER, NIGHT }
    record Dialogue(Topic topic, String question, String reply) {}
    record Outcome(String skill, boolean succeeded, int tick) {}

    private int next;
    private final Map<Agent, Integer> speakers = new HashMap<>();
    private final Map<Agent, Outcome> observations = new HashMap<>();
    private final Map<Set<Agent>, Set<Topic>> discussed = new HashMap<>();

    void observe(Agent agent, String skill, String result, int tick) {
        if (result.equals("cancelled") || !List.of("craft", "gather", "quarry", "toolwork", "repair").contains(skill)) return;
        observations.put(agent, new Outcome(skill, result.equals("succeeded"), tick));
    }

    void forget(Agent agent) { observations.remove(agent); }

    boolean ready(int tick) { return tick >= next; }

    boolean allow(Agent a, Agent b, Topic topic, int tick) {
        if (a.equals(b) || !ready(tick) || tick < speakers.getOrDefault(a, 0)
                || tick < speakers.getOrDefault(b, 0)) return false;
        return !discussed.getOrDefault(Set.of(a, b), Set.of()).contains(topic);
    }

    void complete(Agent a, Agent b, Topic topic, int tick) {
        next = tick + 1200;
        speakers.put(a, tick + 2400);
        speakers.put(b, tick + 2400);
        discussed.computeIfAbsent(Set.of(a, b), ignored -> new HashSet<>()).add(topic);
        observations.remove(a);
        observations.remove(b);
    }

    Dialogue discuss(Agent asker, Supplies stock, Agent partner, Supplies other, int tick,
                     boolean togetherBuilt, boolean dusk, boolean advice) {
        if (togetherBuilt && allow(asker, partner, Topic.SHELTER, tick)) {
            return new Dialogue(Topic.SHELTER, "We finished the shelter together. A path to the door next?",
                    "Nice work! I'd check the entrance before laying a path.");
        }
        if (dusk && allow(asker, partner, Topic.NIGHT, tick)) {
            return new Dialogue(Topic.NIGHT, "It's getting dark. Should we keep working?",
                    "I'd find cover first. We can gather more in daylight.");
        }
        var last = observations.get(asker);
        if (last != null && tick - last.tick() < 2400) {
            if (!last.succeeded() && allow(asker, partner, Topic.RECOVERY, tick)) {
                return new Dialogue(Topic.RECOVERY, "My last " + activity(last) + " didn't work. Any ideas?",
                        stock.need() > 0 && other.logs() > 8 ? "I can spare a log. Let's arrange a handoff."
                                : "I'd check our supplies and try a different approach before retrying.");
            }
            if (last.succeeded() && allow(asker, partner, Topic.SUCCESS, tick)) {
                return new Dialogue(Topic.SUCCESS, "My " + activity(last) + " went well. Should we make tools next?",
                        other.need() > 0 ? "Good work! I still need some wood before making tools."
                                : "Good work! I'd keep a few boards in reserve for repairs.");
            }
        }
        if (advice && stock.need() > 0 && other.logs() > 8 && allow(asker, partner, Topic.REQUEST, tick)) {
            return new Dialogue(Topic.REQUEST, "I'm short on wood. Can you spare a log?",
                    "Yes. Let's ask our owner to arrange a chest handoff.");
        }
        return null;
    }

    private static String activity(Outcome last) {
        return switch (last.skill()) {
            case "craft", "toolwork" -> "crafting attempt";
            case "gather" -> "wood run";
            case "quarry" -> "stone run";
            default -> "repair";
        };
    }
}
