package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * One builder walks over and throws a material to another who can use it. Two ordinary jobs share one result, and
 * either of them can end it. Both packs are counted before the throw and after the pickup.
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
    /** On the way round a house the donor asks this often whether the wall waits for it. */
    private static final int LOOK = 40;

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
    private int ended, thrown, donorHad, recipientHad;
    /** Where the item lies when it fell out of the recipient's reach. */
    private Vec3 missed;
    private String why = "";

    CrewGift(EntityPlayerMPFake donor, EntityPlayerMPFake recipient, String item, int count, boolean spared) {
        this.spared = spared;
        this.donor = donor;
        this.recipient = recipient;
        this.item = item;
        this.count = Math.clamp(count, 1, 64);
        since = recipient.level().getServer().getTickCount();
    }

    String item() { return item; }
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

    /** Whoever stands and waits does nothing else. Most who let go of their work at all do so at once, between two blocks. */
    static int patience(boolean heard, boolean accepted) { return accepted ? LIMIT : heard ? OPEN : HEARD; }

    /** The donor has nothing else in its hands any more, but may have to come down from the roof first. */
    private boolean heard;
    void heard() { heard = true; }

    /** Over without a step of the donor, or with a quick no. The next one may have a hand free. */
    boolean ignored() { return failed() && early(heard || accepted, ended - since); }

    static boolean early(boolean stirred, int ticks) { return !stirred || ticks <= HEARD; }

    /** Null as long as it is on its way. */
    Boolean result() { return result; }
    boolean failed() { return result != null && !result; }
    /** Its owner set out with it and did not get there. Whoever had a use for it or was busy may still lay it. */
    boolean broke() { return failed() && accepted && !cancelled; }
    /** The server tick of its end. */
    int ended() { return ended; }
    static String pair(EntityPlayerMPFake donor, String item) { return donor.getScoreboardName() + " " + item; }
    String pair() { return pair(donor, item); }

    void cancel(String reason) {
        cancelled |= result == null;
        close(false, reason);
    }

    private int age() { return recipient.level().getServer().getTickCount() - since; }

    /** Somebody else within a throw of the place would pick it up as well. Looks at every player once. */
    static boolean crowded(EntityPlayerMPFake p, EntityPlayerMPFake donor, double x, double y, double z) {
        for (var other : p.level().players())
            if (other != p && other != donor && !other.isSpectator() && other.distanceToSqr(x, y, z) < 2.7 * 2.7) return true;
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
        Olympus.LOG.info("event=crew_gift donor={} recipient={} item={} count={} result={} ticks={}{}", donor.getScoreboardName(),
                recipient.getScoreboardName(), item, done ? thrown : 0, done ? "delivered" : "failed", age(), done ? "" : " reason=\"" + reason + "\"");
    }

    private Skill.Outcome outcome() { return result == null ? Skill.Outcome.RUNNING : result ? Skill.Outcome.SUCCESS : Skill.Outcome.FAILED; }

    Skill give() { return give(to -> null, () -> false); }

    /**
     * @param yard the way the crew knows to a cell, up to the cell before it, or null. Asked for three times at the most
     * @param wanted whether the wall waits for what only the donor has. It does not go round the house then
     */
    Skill give(Function<BlockPos, Skill> yard, BooleanSupplier wanted) {
        return new Skill() {
            private Skill walk;
            /** Has gone the crew's way round what stands between the two, or there was none. */
            private boolean round;
            private HandOver hand;
            private int walks, waited, astray, look;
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
                look = age();
                return true;
            }

            private boolean needed() {
                if (!aside || age() < look) return false;
                look = age() + LOOK;
                return wanted.getAsBoolean();
            }

            @Override public Outcome tick(EntityPlayerMPFake p) {
                accepted = true;
                if (result != null) return outcome();
                if (!open()) close(false, "it took too long");
                else if (p != donor || p.level() != recipient.level() || !recipient.isAlive() || recipient.isRemoved())
                    close(false, "nobody to hand it to");
                else if (needed()) close(false, "the wall waits for the donor");
                else if (hand == null && !aside && approach.stalled(p.distanceTo(recipient), age()) && !goRound(p, true)) close(false, "came no closer");
                else if (!meet && (hand == null || !hand.thrown()) && recipient.getDeltaMovement().horizontalDistance() > 0.06 && ++astray > ASTRAY)
                    close(false, "the other one keeps walking");
                else if (hand != null) {
                    var step = hand.tick(p);
                    missed = hand.missed();
                    if (step == Outcome.FAILED && hand.cutOff() && !hand.thrown() && !round) {
                        round = true;
                        hand.stop(p);
                        hand = null;
                        walk = yard.apply(recipient.blockPosition());
                    } else if (step == Outcome.FAILED) close(false, hand.detail());
                    else if (step == Outcome.RUNNING && !hand.thrown() && ++waited > THROW) close(false, hand.detail());
                    else if (step == Outcome.SUCCESS) {
                        boolean moved = Procure.stock(p, item) == donorHad - thrown && Procure.stock(recipient, item) >= recipientHad + thrown;
                        close(moved, moved ? "" : "the packs do not add up");
                    }
                } else if (walk != null) {
                    var step = walk.tick(p);
                    if (step != Outcome.RUNNING) {
                        walk.stop(p);
                        walk = null;
                        if (aside) approach.again(age());
                        aside = false;
                        if (step == Outcome.FAILED && walks >= 2) meet = true;
                    }
                } else if (p.distanceToSqr(recipient) > (meet ? 2.05 * 2.05 : 4 * 4)) {
                    if (meet) Survival.inputs(p).stopMovement();
                    else if (!p.hasLineOfSight(recipient) && goRound(p, false)) return outcome();
                    else if (++walks > 4) meet = true;
                    else walk = new Walk(recipient.blockPosition(), 2.5).surveyTrip(p.blockPosition());
                } else if (p.onGround()) {
                    thrown = Math.min(count, Procure.stock(p, item));
                    donorHad = Procure.stock(p, item);
                    recipientHad = Procure.stock(recipient, item);
                    if (thrown < 1) close(false, "nothing left to hand over");
                    else hand = new HandOver(recipient, item, thrown).briefly(!round);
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
                close(false, "called away");
            }
        };
    }

    /** Stands still until it has arrived. */
    Skill receive() {
        return new Skill() {
            private Walk walk;
            private int walks;
            private boolean fetched;

            @Override public Outcome tick(EntityPlayerMPFake p) {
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
