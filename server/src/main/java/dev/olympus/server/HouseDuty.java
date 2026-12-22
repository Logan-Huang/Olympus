package dev.olympus.server;

import java.util.regex.Pattern;

/**
 * An unfinished house stays the settlement's job when the crew on it has to stop. This decides when another crew
 * takes over, and says why the last one stopped in words a player can act on. Pure.
 */
final class HouseDuty {
    /** Ticks before the next crew. Doubles while no new block goes up. */
    static final int FIRST = 200, LONGEST = 6000;
    /** A death or an escape is no fault of the site. The next crew only waits for the danger to pass. */
    static final int DANGER = 400;
    /** How often a house that is ready to start looks again for free builders. */
    static final int RECHECK = 100;
    /** Three free residents side by side form the founding crew. After this long without one they are called together. */
    static final int MEET = 2400;

    private int best = -1, attempts, due = -1;
    private String reason = "";

    /**
     * A crew stopped short.
     * @param who the builder it stopped on
     * @param died the builder died, whatever the cancelled task said
     * @param placed blocks standing
     */
    void stopped(String who, String status, String detail, boolean died, int placed, int tick) {
        if (placed > best) {
            best = placed;
            attempts = 0;
        }
        boolean danger = died || danger(detail);
        // Somebody in a pit says nothing about the site either, and the next crew does without them.
        boolean stuck = !danger && unreachable(detail);
        if (!danger && !stuck) attempts++;
        due = tick + (danger ? DANGER : stuck ? FIRST : delay());
        reason = explain(who, status, detail, died);
    }

    /** An earlier session left a house unfinished. */
    void restored(int tick) {
        due = tick;
        reason = "the last session ended before it was finished";
    }

    /** The house is wanted now, but it cannot start yet. */
    void waiting(String why, int tick) {
        due = tick + RECHECK;
        reason = why;
    }

    /** A clearer reason than the log line gives. */
    void because(String why) { reason = why; }

    void retry(int tick) { due = tick + RECHECK; }

    /** Finished, replaced, or called off by the owner. */
    void drop() {
        due = best = -1;
        attempts = 0;
        reason = "";
    }

    /** Another crew is on it. What it still owes in patience is kept until a new block goes up. */
    void started() { due = -1; }

    boolean pending() { return due >= 0; }
    boolean due(int tick) { return due >= 0 && tick >= due; }
    int attempts() { return attempts; }
    String reason() { return reason; }

    private int delay() { return Math.min(LONGEST, FIRST << Math.clamp(attempts - 1, 0, 5)); }

    /** What a player is told while the house waits. */
    String notice(String house, int placed, int total, int tick) {
        int seconds = Math.max(0, due - tick) / 20;
        String when = seconds < 5 ? "Another crew takes over as soon as builders are free."
                : seconds < 90 ? "Another crew takes over in about " + seconds + " seconds."
                : "Another crew takes over in about " + Math.round(seconds / 60F) + " minutes.";
        return house + " is on hold at " + placed + " of " + total + " blocks: " + reason + ". " + when;
    }

    /**
     * Each new crew looks for a site a little further round the asked-for place, so a spot with no room for a
     * house is not surveyed forever. Offsets in blocks from the first place, x then z.
     */
    static int[] around(int attempt) {
        if (attempt <= 0) return new int[]{0, 0};
        int ring = 1 + (attempt - 1) / 4;
        int reach = 14 * Math.min(ring, 3);
        return switch ((attempt - 1) % 4) {
            case 0 -> new int[]{reach, 0};
            case 1 -> new int[]{-reach, 0};
            case 2 -> new int[]{0, reach};
            default -> new int[]{0, -reach};
        };
    }

    /** Whether three residents are called together for the first home, instead of waiting until they meet by chance. */
    static boolean callCrew(int failedCrews, int ticksWithoutCrew) { return failedCrews >= 2 || ticksWithoutCrew >= MEET; }

    /** Boards, or logs worth as many, that make somebody a timber carrier. */
    static final int LOAD = 64;

    /**
     * What it costs to have this resident on the crew, in blocks to walk. Finding wood takes a crew longer than any
     * walk home, so every two boards in the bag make up for a block. Failed attempts, a tree crown and a mine count against.
     */
    static double effort(double distance, int failures, boolean treed, boolean underground, int boards) {
        return distance + 45 * failures + (treed ? 60 : 0) + (underground ? 120 : 0) - Math.min(120, boards / 2);
    }

    /**
     * Whoever found no way to a building site and has hardly moved since is walled in. Asking them again only stops
     * the next crew too.
     */
    static boolean stillStuck(double distanceSqr, int ticksSince) { return distanceSqr <= 9 && ticksSince < LONGEST; }

    /** Which materials only the owner can bring, in a line for chat. */
    static String shopping(java.util.Map<String, Integer> items) {
        if (items.isEmpty()) return "";
        var named = new java.util.ArrayList<String>();
        items.forEach((item, count) -> { if (named.size() < 6) named.add(count + " " + item.replace('_', ' ')); });
        int more = items.size() - named.size();
        return "The crew can't make " + String.join(", ", named) + (more > 0 ? " and " + more + " more kinds" : "")
                + ". Put them in a chest beside the site or hand them to a builder.";
    }

    /** The builder found no way to where the house was to stand. */
    static boolean unreachable(String detail) {
        return detail.contains("no safe route to the crew") || detail.contains("no safe route to the site")
                || detail.contains("could not reach the meeting point");
    }

    /** The builder found no way through, to the place or back to the work. */
    static boolean lost(String detail) {
        return unreachable(detail) || detail.contains("no progress toward destination") || detail.contains("no visible route")
                || detail.contains("no visible way out") || detail.contains("walk timed out") || detail.contains("no stable approach")
                || detail.contains("waypoint obstructed") || detail.contains("UNREACHABLE") || detail.contains("STUCK");
    }

    private static boolean danger(String detail) { return detail.startsWith("safety interruption during "); }

    private static final Pattern EXACT = Pattern.compile("(?:exact plan needs|roof requires) (\\d+) more ([a-z0-9_]+)");
    private static final Pattern SPOT = Pattern.compile("(?:no reachable click for|cannot (?:reach|fix|climb for|clear)|waiting for room at) (-?\\d+, -?\\d+, -?\\d+)");
    private static final Pattern MATERIALS = Pattern.compile("need exact Studio materials \\{([^}]*)}");

    static String explain(String who, String status, String detail, boolean died) {
        if (died) return who + " died";
        if (danger(detail)) return who + " had to get out of danger";
        if (status.equals("cancelled")) return who + " was called away";
        var exact = EXACT.matcher(detail);
        if (exact.find()) return "the crew still needs " + exact.group(1) + " " + exact.group(2).replace('_', ' ');
        var spot = SPOT.matcher(detail);
        if (spot.find()) return "the crew couldn't get at the block at " + spot.group(1);
        var materials = MATERIALS.matcher(detail);
        if (materials.find()) return "the crew has no source for " + materials.group(1).replace('_', ' ').replace("=", " x");
        if (unreachable(detail))
            return who + " couldn't find a way to the building site";
        if (detail.contains("no safe site")) {
            String cause = detail.contains("too uneven") || detail.contains("cuts or supports") ? "the ground there is too steep"
                    : detail.contains("headroom") ? "trees or a bank hang over it"
                    : detail.contains("permitted") ? "it is inside the protected spawn area"
                    : detail.contains("from town") ? "it is too close to or far from the other houses"
                    : "the ground there is blocked or out of sight";
            return "no spot for a house was found, " + cause;
        }
        if (detail.contains("no reachable unclaimed trunk") || detail.contains("timed out gathering materials"))
            return who + " couldn't find enough wood nearby";
        if (detail.contains("alcove") || detail.contains("workbench") || detail.contains("crafting table"))
            return who + " couldn't use a crafting table";
        if (lost(detail))
            return who + " couldn't find a way back to the site";
        if (detail.contains("grading deadline") || detail.contains("leveling") || detail.contains("grading"))
            return who + " couldn't level the ground";
        // Task details are written for the log. Keep the part a reader needs.
        String brief = detail.length() > 90 ? detail.substring(0, 90).strip() + "..." : detail;
        return who + " had to stop (" + brief + ")";
    }
}
