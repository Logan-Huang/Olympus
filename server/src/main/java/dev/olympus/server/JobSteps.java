package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** Serial child skills. A child has exclusive inputs and releases them before the next step. */
abstract class JobSteps implements Skill {
    private Skill current;
    private String failure;
    private boolean done;

    /** Null means complete unless fail() was called. */
    abstract Skill next(EntityPlayerMPFake player);
    abstract String name();

    void completed(EntityPlayerMPFake player, Skill child) {}

    // Only reversible approaches with no block or menu interaction may be retried.
    boolean reposition(EntityPlayerMPFake player, Walk failed) { return false; }

    // A failed child that changed no block, item or menu can be handed back to the job, which
    // may postpone that piece of work instead of failing. Grading uses this on a hillside.
    boolean recover(EntityPlayerMPFake player, Skill failed) { return false; }

    Skill fail(String reason) {
        failure = reason;
        return null;
    }

    boolean done() { return done; }

    /** The step that is on is of no use any more. The next one is chosen in the next tick. */
    void drop(EntityPlayerMPFake player) {
        if (current != null) current.stop(player);
        current = null;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        // Construction can chain confirmed clicks from one stance. Never tick
        // a running action twice or speed up movement, digging or menu work.
        var result = advance(player, false);
        if (this instanceof BuildRow || this instanceof HouseWork) {
            for (int i = 1; i < Place.MAX_PER_TICK && result == Outcome.RUNNING
                    && current == null && failure == null && placed && player.onGround(); i++)
                result = advance(player, true);
        }
        return result;
    }

    private boolean placed;
    private Outcome advance(EntityPlayerMPFake player, boolean extra) {
        placed = false;
        if (failure != null) return Outcome.FAILED;
        if (done) return Outcome.SUCCESS;
        if (current == null) {
            current = next(player);
            if (failure != null) return Outcome.FAILED;
            if (current == null) {
                done = true;
                return Outcome.SUCCESS;
            }
        }
        if (extra && !(current instanceof Place)) return Outcome.RUNNING;
        var result = current.tick(player);
        if (result == Outcome.RUNNING) return result;
        Skill child = current;
        current = null;
        child.stop(player);
        if (result == Outcome.FAILED) {
            if (child instanceof Walk walk && reposition(player, walk)) return Outcome.RUNNING;
            if (recover(player, child)) return Outcome.RUNNING;
            fail(child.detail());
            return Outcome.FAILED;
        }
        placed = child instanceof Place;
        completed(player, child);
        return Outcome.RUNNING;
    }

    // Never advance the step cursor on an interruption. A child with an open menu,
    // pending click or other non-repeatable interaction must explicitly opt in.
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        return player.containerMenu == player.inventoryMenu && !player.isUsingItem()
                && (current == null || current.yieldForRetreat(player));
    }

    boolean approachingYard() { return current instanceof WorkYard; }

    boolean surveyingTimber() {
        return current instanceof Gather gather && gather.canRegroup();
    }

    boolean felling() {
        return current instanceof Gather gather && !gather.canReceiveWood();
    }

    @Override public boolean crossed(EntityPlayerMPFake player) { return current != null && current.crossed(player); }

    @Override public String detail() {
        String suffix = failure != null ? failure : current != null ? current.detail() : "";
        return suffix.isEmpty() ? name() : name() + " " + suffix;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (current != null) current.stop(player);
    }
}
