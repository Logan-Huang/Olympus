package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.function.Function;

/**
 * One builder walks over and throws a material to another who can use it. Two ordinary jobs share one result, and
 * either of them can end it. Both packs are counted before the throw, and the other one's after the pickup. The donor goes on
 * with its own work as soon as the last piece is in the air: nobody can pick one up before 40 ticks are over. In ten lodges of the
 * 26th 233 donors stood there for 50 ticks each. From then on the gift belongs to the one who gets it.
 */
final class CrewGift {
    /** Ticks until the donor has to have let go of its own work, until it has to be on its way from there, and for all of it. */
    static final int HEARD = 60, OPEN = 300, LIMIT = 900;
    /** Blocks to the other one that are always worth turning round for, and ticks until the same donor does so again. */
    static final int CLOSE = 24, AGAIN = 400;
    /** After one who did not react so many others are asked at once, and not only when the usual time is over. */
    static final int IGNORED = 2;
    /** Ticks for the last steps and the throw, and ticks behind somebody who walks on. */
    private static final int THROW = 120, ASTRAY = 100;

    /** Whether two who should meet still get closer. Pure, unit tested. */
    static final class Approach {
        /** Ticks without a block less between them: over forty blocks on foot, enough for the way round a house. */
        static final int STALL = 200;
        private double nearest = Double.POSITIVE_INFINITY;
        private int since;

        boolean stalled(double away, int now) {
            if (nearest - away >= 1) {
                nearest = away;
                since = now;
            }
            return now - since > STALL;
        }

        /** The way round led away from the other one. From its end on it counts anew. */
        void again(int now) {
            nearest = Double.POSITIVE_INFINITY;
            since = now;
        }
    }

    private final Approach approach = new Approach();
    private final EntityPlayerMPFake donor, recipient;
    private final String item;
    private final int count, since;
    /** The donor lays more of it and spares these all the same, as boards for a fire or for a pickaxe. */
    private final boolean spared;
    private Boolean result;
    private boolean cancelled;
    /** The donor has set out, and the donor cannot get here, so the recipient goes there. */
    private boolean accepted, meet;
    /** The donor has thrown it all and has gone on. */
    private boolean letGo;
    private int ended, thrown, recipientHad;
    /** Where the item lies when it fell out of the recipient's reach. */
    private Vec3 missed;
    private String why = "";
    /** For the log: what the donor was at when asked, and the ticks after which it had its hands free, set out and stood beside the other one. */
    private String doing = "";
    private int heardAt = -1, outAt = -1, besideAt = -1, freeAt = -1;
    /** The donor's last walk and its last try to hand it over. Their own words tell why it did not work. */
    private Skill leg;
    private HandOver last;

    CrewGift(EntityPlayerMPFake donor, EntityPlayerMPFake recipient, String item, int count, boolean spared) {
        this.spared = spared;
        this.donor = donor;
        this.recipient = recipient;
        this.item = item;
        this.count = Math.clamp(count, 1, 64);
        since = recipient.level().getServer().getTickCount();
    }

    String item() { return item; }
    int count() { return count; }
    boolean spared() { return spared; }
    EntityPlayerMPFake recipient() { return recipient; }
    EntityPlayerMPFake donor() { return donor; }

    /**
     * Whether a donor on its way to something else turns round first. Two lodges of the 25th: nineteen of a hundred who stood and waited
     * did so in vain, because the other one looked for earth or walked on for longer than anybody waits.
     * @param away blocks to the one who waits, @param left blocks to its own goal or less than none for a search that has no known end,
     * @param since ticks since it last did this
     */
    static boolean turns(double away, double left, int since) { return since >= AGAIN && (away <= CLOSE || left < 0 || away < left); }

    /** Still wanted. The donor asks before it lets go of its own work. */
    boolean open() { return result == null && age() <= patience(heard, accepted); }

    /** The donor still has something to do for it. */
    boolean holds() { return open() && !letGo; }

    /** Whoever stands and waits does nothing else. Most who let go of their work at all do so at once, between two blocks. */
    static int patience(boolean heard, boolean accepted) { return accepted ? LIMIT : heard ? OPEN : HEARD; }

    /** The donor has nothing else in its hands any more, but may have to come down from the roof first. */
    private boolean heard;
    void heard() {
        if (!heard) heardAt = age();
        heard = true;
    }

    void doing(String work) { doing = plain(work); }

    /** One short piece of text for the log, without quotes of its own. */
    static String plain(String text) {
        var line = text.replace('"', '\'').replace('\n', ' ');
        return line.length() <= 90 ? line : line.substring(0, 90);
    }

    /** Over without a step of the donor, or with a quick no. The next one may have a hand free. */
    boolean ignored() { return failed() && early(heard || accepted, ended - since); }

    static boolean early(boolean stirred, int ticks) { return !stirred || ticks <= HEARD; }

    /** Null as long as it is on its way. */
    Boolean result() { return result; }
    boolean failed() { return result != null && !result; }
    /** Its owner set out with it and did not get there. Whoever had a use for it or was busy may still lay it. */
    boolean broke() { return broke(failed(), accepted, cancelled); }

    /**
     * Whether nobody counts on the piece any more. In a house of three the one with the only chest was called back to the wall after two ticks. That counted as a gift
     * that had failed, and a mate made a second chest out of three logs of the wall. There were no trees, and the house was never finished.
     * @param set the donor had set out, @param off one of the two had something else to do, and nothing was in the way
     */
    static boolean broke(boolean failed, boolean set, boolean off) { return failed && set && !off; }

    /**
     * Whether a donor says no before it sets out, so that the other one asks somebody else in the same moment. On the way it is too late: at a lodge of the 26th one
     * climbed down from the roof with the boards and was called off after 196 ticks, fifteen blocks from the other one, and four more gifts of it ended like that.
     * @param awaited the wall waits for something else in this pack, @param idle it has looked, and found no place to lay any of it from
     */
    static boolean refuses(boolean awaited, boolean idle) { return awaited && !idle; }

    /** The server tick of its end. */
    int ended() { return ended; }

    /** Pieces that have left the one pack and are not in the other one yet. What the donor has in its pack says nothing about that, it goes on meanwhile. */
    int flying() { return !open() || last == null ? 0 : last.flying(); }

    static String pair(EntityPlayerMPFake donor, String item) { return donor.getScoreboardName() + " " + item; }
    String pair() { return pair(donor, item); }

    void cancel(String reason) {
        cancelled |= result == null;
        close(false, reason);
    }

    private int age() { return recipient.level().getServer().getTickCount() - since; }

    /** Blocks around the recipient that have to be free of others, and how far from the middle of a cell a body may come to rest. */
    static final double ROOM = 2.7, REST = 0.5;

    /** Somebody else within a throw of the place would pick it up as well. Looks at every player once. */
    static boolean crowded(EntityPlayerMPFake p, EntityPlayerMPFake donor, double x, double y, double z) { return crowded(p, donor, x, y, z, ROOM); }

    static boolean crowded(EntityPlayerMPFake p, EntityPlayerMPFake donor, double x, double y, double z, double room) {
        for (var other : p.level().players())
            if (other != p && other != donor && !other.isSpectator() && other.distanceToSqr(x, y, z) < room * room) return true;
        return false;
    }

    private static boolean steady(EntityPlayerMPFake p) {
        return p.isAlive() && !p.isRemoved() && !p.isInLiquid() && !p.isPassenger() && p.hurtTime == 0
                && MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu && Protection.permits(p, p.blockPosition());
    }

    private void close(boolean done, String reason) {
        if (result != null) return;
        result = done;
        why = reason;
        ended = since + age();
        Olympus.LOG.info("event=crew_gift donor={} recipient={} item={} count={} result={} ticks={}{} heard={} out={} beside={} free={}{}", donor.getScoreboardName(),
                recipient.getScoreboardName(), item, done ? thrown : 0, done ? "delivered" : "failed", age(), done ? "" : " reason=\"" + reason + "\"",
                heardAt, outAt, besideAt, freeAt, done ? "" : places());
    }

    /** What the donor was at, where the two were in the end, and what the donor's way and its throw say. */
    private String places() {
        return " doing=\"" + doing + "\" donor_at=\"" + donor.blockPosition().toShortString() + "\" recipient_at=\"" + recipient.blockPosition().toShortString() + "\""
                + (leg == null ? "" : " way=\"" + plain(leg.skillName() + " " + leg.detail()) + "\"") + (last == null ? "" : " " + last.notes(donor));
    }

    private Skill.Outcome outcome() { return result == null ? Skill.Outcome.RUNNING : result ? Skill.Outcome.SUCCESS : Skill.Outcome.FAILED; }

    Skill give() { return give(to -> null, false); }

    /**
     * Whether the wall waits for the donor is asked before, see {@link #refuses}. Whoever has set out brings it.
     * @param yard the way the crew knows to a cell, up to the cell before it, or null. Asked for three times at the most
     * @param over both are up on the house, and the way the crew knows leads there. That way or none: another one would lead off the roof
     */
    Skill give(Function<BlockPos, Skill> yard, boolean over) {
        return new Skill() {
            private Skill walk;
            /** Has gone the crew's way round what stands between the two, or there was none. */
            private boolean round;
            private HandOver hand;
            private int walks, waited, astray;
            /** Has asked for the crew's way out of the house, has got it, and is on it. */
            private boolean sought, went, aside;

            /**
             * Out by the door and round the house. Whoever stands in a room walks against the wall that the other one is behind: at a
             * lodge of the 25th five of six gave up like that, two of them in the moment in which they had found the way out.
             * @param last before giving up. In the meantime somebody may have seen a way that nobody knew at first
             */
            private boolean goRound(EntityPlayerMPFake p, boolean last) {
                if (went || sought && !last) return false;
                sought = true;
                var way = yard.apply(recipient.blockPosition());
                if (way == null) return false;
                went = true;
                if (walk != null) walk.stop(p);
                walk = way;
                aside = true;
                return true;
            }

            @Override public Outcome tick(EntityPlayerMPFake p) {
                accepted = true;
                if (outAt < 0) outAt = age();
                if (walk != null) leg = walk;
                if (result != null) return outcome();
                if (!open()) close(false, "it took too long");
                else if (p != donor || p.level() != recipient.level() || !recipient.isAlive() || recipient.isRemoved())
                    close(false, "nobody to hand it to");
                else if (hand == null && !aside && approach.stalled(p.distanceTo(recipient), age()) && !goRound(p, true)) close(false, "came no closer");
                else if (!meet && (hand == null || !hand.thrown()) && recipient.getDeltaMovement().horizontalDistance() > 0.06 && ++astray > ASTRAY)
                    close(false, "the other one keeps walking");
                else if (hand != null) {
                    var step = hand.tick(p);
                    missed = hand.missed();
                    if (step == Outcome.RUNNING && hand.letGo()) {
                        letGo = true;
                        freeAt = age();
                        return Outcome.SUCCESS;
                    }
                    if (step == Outcome.FAILED && hand.cutOff() && !hand.thrown() && !round) {
                        round = true;
                        hand.stop(p);
                        hand = null;
                        walk = yard.apply(recipient.blockPosition());
                    } else if (step == Outcome.FAILED) close(false, hand.detail());
                    else if (step == Outcome.RUNNING && !hand.thrown() && ++waited > THROW) close(false, hand.detail());
                } else if (walk != null) {
                    var step = walk.tick(p);
                    if (step != Outcome.RUNNING) {
                        walk.stop(p);
                        walk = null;
                        if (over && step == Outcome.FAILED) close(false, "the way over the house broke off");
                        if (aside) approach.again(age());
                        aside = false;
                        if (step == Outcome.FAILED && walks >= 2) meet = true;
                    }
                } else if (p.distanceToSqr(recipient) > (meet ? 2.05 * 2.05 : 4 * 4)) {
                    if (meet) Survival.inputs(p).stopMovement();
                    else if ((over || !p.hasLineOfSight(recipient)) && goRound(p, false)) return outcome();
                    else if (over) close(false, "the way over the house did not lead there");
                    else if (++walks > 4) meet = true;
                    else walk = new Walk(recipient.blockPosition(), 2.5).surveyTrip(p.blockPosition());
                } else if (p.onGround()) {
                    thrown = Math.min(count, Procure.stock(p, item));
                    recipientHad = Procure.stock(recipient, item);
                    if (thrown < 1) close(false, "nothing left to hand over");
                    else last = hand = new HandOver(recipient, item, thrown).briefly(!round);
                    if (besideAt < 0) besideAt = age();
                }
                return outcome();
            }

            @Override public String detail() { return "bringing " + item + " to " + recipient.getScoreboardName() + (why.isEmpty() ? "" : " · " + why); }
            @Override public String skillName() { return "share"; }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
            @Override public void stop(EntityPlayerMPFake p) {
                if (walk != null) walk.stop(p);
                if (hand != null) hand.stop(p);
                Survival.inputs(p).stopMovement();
                if (!letGo) close(false, "called away");
            }
        };
    }

    /** Ticks for which others have to stand close by, how far off the donor has to be for a few steps, and how often there are any. */
    private static final int CROWD = 10, FAR = 8, STEPS = 2;

    /**
     * Whether the one who waits steps out from among the others. When it asked nobody stood there. In ten lodges of the 26th 36 gifts came to nothing because
     * somebody else would have picked them up, after 186 ticks each, and the others had come while the donor was on its way.
     * @param crowded ticks since somebody else has come within a throw, @param away blocks to the donor, @param steps times it has done so already
     */
    static boolean stepsOut(int crowded, double away, int steps) { return crowded >= CROWD && away > FAR && steps < STEPS; }

    Skill receive() { return receive(p -> null); }

    /**
     * Stands still until it has arrived, or a few steps on where nobody else is.
     * @param room such a place close by, or null. Asked for twice at the most
     */
    Skill receive(Function<EntityPlayerMPFake, BlockPos> room) {
        return new Skill() {
            private Walk walk;
            private int walks, crowd, steps;
            private boolean fetched;

            /** The donor is gone. What it threw is in the pack by now, or lies somewhere, or somebody else has it. */
            private void lands() {
                var step = last.watch();
                missed = last.missed();
                boolean moved = step == Outcome.SUCCESS && Procure.stock(recipient, item) >= recipientHad + thrown;
                if (step != Outcome.RUNNING) close(moved, moved ? "" : step == Outcome.SUCCESS ? "the packs do not add up" : last.detail());
            }

            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (letGo && result == null) lands();
                if (result != null) return outcome();
                if (p != recipient || !open() || !steady(p)) {
                    close(false, open() ? "the other side could not wait" : accepted ? "it took too long" : heard ? "the donor did not get here" : "the donor did not set out");
                    return outcome();
                }
                if (walk != null) {
                    if (walk.tick(p) != Outcome.RUNNING) {
                        walk.stop(p);
                        walk = null;
                    }
                } else if (stepsOut(crowd = !meet && thrown == 0 && crowded(p, donor, p.getX(), p.getY(), p.getZ()) ? crowd + 1 : 0, p.distanceTo(donor), steps)) {
                    steps++;
                    var to = room.apply(p);
                    Olympus.LOG.info("event=crew_gift_steps_out recipient={} donor={} item={} from={} to={}", recipient.getScoreboardName(), donor.getScoreboardName(), item,
                            p.blockPosition().toShortString(), to == null ? "none" : to.toShortString());
                    if (to != null) walk = new Walk(to, 0.6).surveyTrip(p.blockPosition());
                } else if (meet && thrown == 0 && p.distanceToSqr(donor) > 2 * 2) {
                    if (++walks > 3) close(false, "no way to the one who has it");
                    else walk = new Walk(donor.blockPosition(), 1.6).surveyTrip(p.blockPosition());
                } else if (missed != null && !fetched) {
                    fetched = true;
                    walk = new Walk(BlockPos.containing(missed), 0.9).surveyTrip(p.blockPosition());
                } else Survival.inputs(p).stopMovement();
                return outcome();
            }

            @Override public String detail() { return "waiting for " + item + " from " + donor.getScoreboardName() + (why.isEmpty() ? "" : " · " + why); }
            @Override public String skillName() { return "share"; }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
            @Override public void stop(EntityPlayerMPFake p) {
                if (walk != null) walk.stop(p);
                close(false, "the recipient was called away");
            }
        };
    }
}
