package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/**
 * One builder walks over and throws a material to another who can use it. Two ordinary jobs share one result, and
 * either of them can end it. Both packs are counted before the throw and after the pickup.
 */
final class CrewGift {
    /** Ticks until the donor has to have set out, and for all of it. */
    static final int OPEN = 300, LIMIT = 900;
    /** Ticks to wait side by side for a free moment. Somebody who has come up since would pick it up as well. */
    private static final int THROW = 200;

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
    }

    private final Approach approach = new Approach();
    private final EntityPlayerMPFake donor, recipient;
    private final String item;
    private final int count, since;
    private Boolean result;
    /** The donor has set out, and the donor cannot get here, so the recipient goes there. */
    private boolean accepted, meet;
    private int ended, thrown, donorHad, recipientHad;
    private String why = "";

    CrewGift(EntityPlayerMPFake donor, EntityPlayerMPFake recipient, String item, int count) {
        this.donor = donor;
        this.recipient = recipient;
        this.item = item;
        this.count = Math.clamp(count, 1, 64);
        since = recipient.level().getServer().getTickCount();
    }

    String item() { return item; }
    EntityPlayerMPFake recipient() { return recipient; }

    /** Still wanted. The donor asks before it lets go of its own work. */
    boolean open() { return result == null && age() <= (accepted ? LIMIT : OPEN); }

    boolean failed() { return result != null && !result; }
    /** The server tick of its end. */
    int ended() { return ended; }
    static String pair(EntityPlayerMPFake donor, String item) { return donor.getScoreboardName() + " " + item; }
    String pair() { return pair(donor, item); }

    void cancel(String reason) { close(false, reason); }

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

    Skill give() {
        return new Skill() {
            private Walk walk;
            private HandOver hand;
            private int walks, waited;

            @Override public Outcome tick(EntityPlayerMPFake p) {
                accepted = true;
                if (result != null) return outcome();
                if (!open()) close(false, "it took too long");
                else if (p != donor || p.level() != recipient.level() || !recipient.isAlive() || recipient.isRemoved())
                    close(false, "nobody to hand it to");
                else if (hand == null && approach.stalled(p.distanceTo(recipient), age())) close(false, "came no closer");
                else if (hand != null) {
                    var step = hand.tick(p);
                    if (step == Outcome.FAILED) close(false, hand.detail());
                    else if (step == Outcome.RUNNING && !hand.thrown() && ++waited > THROW) close(false, "no room for the throw");
                    else if (step == Outcome.SUCCESS) {
                        boolean moved = Procure.stock(p, item) == donorHad - thrown && Procure.stock(recipient, item) >= recipientHad + thrown;
                        close(moved, moved ? "" : "the packs do not add up");
                    }
                } else if (walk != null) {
                    var step = walk.tick(p);
                    if (step != Outcome.RUNNING) {
                        walk.stop(p);
                        walk = null;
                        if (step == Outcome.FAILED && walks >= 2) meet = true;
                    }
                } else if (p.distanceToSqr(recipient) > (meet ? 2.05 * 2.05 : 4 * 4)) {
                    if (meet) Survival.inputs(p).stopMovement();
                    else if (++walks > 4) meet = true;
                    else walk = new Walk(recipient.blockPosition(), 2.5).surveyTrip(p.blockPosition());
                } else if (p.onGround()) {
                    thrown = Math.min(count, Procure.stock(p, item));
                    donorHad = Procure.stock(p, item);
                    recipientHad = Procure.stock(recipient, item);
                    if (thrown < 1) close(false, "nothing left to hand over");
                    else hand = new HandOver(recipient, item, thrown);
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

            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (result != null) return outcome();
                if (p != recipient || !open() || !steady(p)) {
                    close(false, open() ? "the other side could not wait" : accepted ? "it took too long" : "the donor did not set out");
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
