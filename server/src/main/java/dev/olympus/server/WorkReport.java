package dev.olympus.server;

import java.util.Locale;

/** Short answers from the current assignment and the last action receipt. No inferred progress. */
final class WorkReport {
    private WorkReport() {}

    static String stopped(Civilization.Goal goal, String last) {
        String reason = goal == null ? "" : goal.waiting();
        if (reason.isBlank() && last.startsWith("failed ")) reason = last.substring(7);
        String job = goal == null ? "" : " I'm trying to " + goal.objective().toLowerCase(Locale.ROOT) + ".";
        if (goal != null && goal.objective().equals("Unload mining supplies")) {
            return "My pack is full. " + (route(reason) ? "I couldn't get back to the house."
                    : "I need a shared chest I can reach.");
        }
        if (reason.contains("checking the room")) return "I couldn't get in to furnish the house.";
        if (reason.contains("no reachable unclaimed trunk")) return "I couldn't reach a tree that nobody else was cutting.";
        if (reason.contains("drop not recovered") || reason.contains("recovering dropped logs"))
            return "I lost track of the logs I cut.";
        if (reason.contains("gather ") && reason.contains("timeout"))
            return "I ran out of time looking for wood." + job;
        if (route(reason)) return "I couldn't find a way through." + job;
        if (!reason.isBlank()) return "I got stuck." + job + " Last check was “" + reason + "”.";
        if (last.startsWith("succeeded ")) {
            var action = last.substring(10);
            if (action.equals("construction complete")) return "I've finished my part of the house.";
            if (action.startsWith("walking to ")) return "I reached " + action.substring(11) + ".";
            if (action.startsWith("gather ")) return "I finished my timber run.";
            if (action.equals("scouting a different route")) return "I just finished scouting another way through.";
            return goal == null ? "I just wrapped up." : "Next I'm going to " + goal.objective().toLowerCase(Locale.ROOT) + ".";
        }
        return goal == null ? "I'm free right now." : "My next goal is to " + goal.objective().toLowerCase(Locale.ROOT) + ".";
    }

    private static boolean route(String detail) {
        return detail.contains("no progress toward") || detail.contains("walk timed out")
                || detail.contains("UNREACHABLE") || detail.contains("no visible route")
                || detail.contains("waypoint obstructed");
    }

    static String activity(String state) {
        if (state.startsWith("checking the room")) return "I'm checking where the furniture will fit.";
        if (state.startsWith("making furniture")) return "I'm making furniture for the house.";
        if (state.startsWith("furnishing the house")) return "I'm setting up the inside of the house.";
        if (state.startsWith("stocking the house chest")) return "I'm taking spare supplies to the chest at home.";
        if (state.startsWith("recovering dropped logs")) return "I'm picking up the logs I cut.";
        if (state.startsWith("checking a shared timber site")) return "I'm checking a spot where the crew found trees.";
        if (state.startsWith("gather ") || state.startsWith("scouting for wood")) {
            if (state.endsWith(" BREAK")) return "I'm cutting wood.";
            if (state.endsWith(" PICKUP")) return "I'm collecting the wood I cut.";
            return "I'm looking for a tree I can reach.";
        }
        if (state.startsWith("returning from the mine")) return "I'm heading back up from the mine.";
        if (state.startsWith("walking to ")) return "I'm " + state + ".";
        return null;
    }
}
