package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/**
 * Footwork against a bow or crossbow for a fighter with nothing to block with. A mob's arrow is aimed at where the body
 * stands when it leaves the string, so it misses a body that is already running across its line from four or five
 * blocks. Nearer than that there is hardly time. The answer is to arrive just after a shot and win before the next.
 */
final class ArcherRules {
    /** A skeleton lets go after a full second of draw. */
    static final int FULL_DRAW = 20;
    /** A pillager winds its crossbow for 25 ticks, then waits at least another 20 with the bolt in place. */
    static final int WINDING = 25, HOLDING = 20;
    /** Blocks an arrow from a mob covers in a tick. */
    static final double ARROW = 1.6;
    /** Ticks a player needs to reach full speed sideways. */
    static final int LEAD = 6;
    /** Ticks from a stand to a run that has left the arrow's line. */
    static final int ASIDE = 5;
    /** A shield needs five ticks before it blocks. */
    static final int RAISE = CombatPlan.SHIELD_DELAY + 2;
    /** Centre to centre, in the units of {@link CombatPlan#melee}: where to wait out a draw, and where blows are traded. */
    static final double WAIT = 5.5, TRADE = 3.6;

    private ArcherRules() {}

    /** Ticks until a weapon seen up for this long can be let go. Zero once it is due. */
    static int untilLoose(int seen, boolean crossbow, boolean loaded) {
        int full = !crossbow ? FULL_DRAW : loaded ? HOLDING : WINDING + HOLDING;
        return Math.max(0, full - Math.max(0, seen));
    }

    /** Ticks an arrow let go at this distance may still be in the air. It slows down, and a runner draws the flight out. */
    static int arrowTicks(double distance) {
        double far = Math.max(0, distance);
        return 1 + (int) Math.ceil(far / ARROW + far * far / 80);
    }

    enum Footwork { RUSH, WAIT, CROSS }

    /**
     * Where to put the feet. {@code loose} is the ticks until the next visible draw can be let go, 0 while an arrow is
     * due or in the air and -1 with no bow up. {@code own} means that archer is the one being fought. RUSH closes
     * straight in, WAIT keeps the distance until the archer has shot and CROSS runs across the line of the shot.
     */
    static Footwork footwork(double gap, int loose, boolean own, boolean crossbow) {
        if (loose < 0) return Footwork.RUSH;
        // A loaded crossbow is held for a second or two before the shot. That is long enough to finish a pillager.
        if (own && crossbow && gap <= TRADE) return Footwork.RUSH;
        if (loose <= LEAD) return Footwork.CROSS;
        return own && loose <= FULL_DRAW && gap > TRADE && gap <= WAIT ? Footwork.WAIT : Footwork.RUSH;
    }

    /** On first sight, a wounded worker with bare hands can leave bow range in fewer steps than it takes to trade blows. */
    static boolean withdrawOnSight(boolean busy, double health, int armor, boolean shield, double gap) {
        return health < 16 && exposed(busy, armor, shield, gap);
    }

    /** Only a fresh, optional fight during ordinary work. A watch or escort is there to meet threats. */
    static boolean passDistantBow(String job, double gap, boolean armed, boolean distress, boolean fighting) {
        return gap > CombatPlan.ARCHER_RANGE && !armed && !distress && !fighting && switch (job) {
            case "idle", "follow", "watch", "patrol", "hunt" -> false;
            default -> true;
        };
    }

    /** Regenerating on the run does not make a failed bare approach any shorter. */
    static boolean withdrawAfterBreak(int escaped, int shooter, boolean busy, int armor, boolean shield, double gap) {
        return escaped >= 0 && escaped == shooter && exposed(busy, armor, shield, gap);
    }

    private static boolean exposed(boolean busy, int armor, boolean shield, double gap) {
        return busy && armor == 0 && !shield && gap <= CombatPlan.ARCHER_RANGE
                && CombatPlan.ARCHER_RANGE - gap < gap - TRADE;
    }

    /**
     * Fight these archers, or run out of their range? One can be taken by nearly anyone with a weapon. Each further one
     * adds an arrow to every exchange. Bare hands need twenty blows for one skeleton, so they never take on two.
     */
    static boolean stand(int archers, double health, int armor, boolean shield, boolean armed, boolean engaged) {
        double sturdy = health * (1 + Math.max(0, armor) / 15.0) + (shield ? 4 : 0) + (engaged ? 2 : 0);
        if (!armed) return archers <= 1 && sturdy >= 12;
        return sturdy >= (archers <= 1 ? 8 : archers == 2 ? 9 : archers == 3 ? 14 : 18);
    }

    /** Stay with the archer in hand when another one shoots, unless that one is clearly nearer and this one untouched. */
    static boolean keep(double current, double other, int hits) {
        return current <= WAIT + 0.5 && (hits > 0 || other > current - 2) || current <= other;
    }

    /** A direction on the ground, of length one. */
    record Heading(double x, double z) {
        double dot(Heading other) { return x * other.x + z * other.z; }
    }

    /** An archer about to shoot: the direction to it and how far off it stands. */
    record Line(Heading toward, double distance) {
        /** How far a run on this heading takes the body off the line before the arrow arrives, as a share of what it needs. */
        double cleared(Heading run) {
            double aside = Math.abs(run.x * toward.z - run.z * toward.x);
            // Half a body, and the scatter of the arrow, which grows with the distance.
            return Math.min(1, aside * RUN * (arrowTicks(distance) - 1) / (0.45 + 0.08 * distance));
        }
    }

    private static final double RUN = 0.27;
    private static final int DIRECTIONS = 16;

    /**
     * Headings to run while arrows are due, best first. The worst cleared arrow counts, then ground gained on the
     * opponent as far as {@code pull} asks for it, then holding the last heading so that the body keeps its speed.
     */
    static List<Heading> headings(List<Line> due, Heading opponent, double pull, Heading last) {
        record Choice(Heading heading, double worth) {}
        var choices = new ArrayList<Choice>(DIRECTIONS);
        for (int i = 0; i < DIRECTIONS; i++) {
            // Count round from the opponent, so that straight across and straight in are among the choices.
            double angle = Math.atan2(opponent.z, opponent.x) + i * 2 * Math.PI / DIRECTIONS;
            var heading = new Heading(Math.cos(angle), Math.sin(angle));
            double worth = 1;
            for (var line : due) worth = Math.min(worth, line.cleared(heading));
            worth += 0.25 * pull * heading.dot(opponent);
            if (last != null) worth += 0.2 * heading.dot(last);
            choices.add(new Choice(heading, worth));
        }
        choices.sort((a, b) -> Double.compare(b.worth, a.worth));
        return choices.stream().map(Choice::heading).toList();
    }
}
