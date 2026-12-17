package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** Serial child skills. A child has exclusive inputs and releases them before the next step. */
abstract class JobSteps implements Skill {
    private Skill current;
    private String failure;
    private boolean done;

    /** Called at most once per tick. Null means complete unless fail() was called. */
    abstract Skill next(EntityPlayerMPFake player);
    abstract String name();

    void completed(EntityPlayerMPFake player, Skill child) {}

    Skill fail(String reason) {
        failure = reason;
        return null;
    }

    boolean done() { return done; }

    @Override public Outcome tick(EntityPlayerMPFake player) {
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
        var result = current.tick(player);
        if (result == Outcome.RUNNING) return result;
        Skill child = current;
        current = null;
        child.stop(player);
        if (result == Outcome.FAILED) {
            fail(child.detail());
            return Outcome.FAILED;
        }
        completed(player, child);
        return Outcome.RUNNING;
    }

    @Override public String detail() {
        String suffix = failure != null ? failure : current != null ? current.detail() : "";
        return suffix.isEmpty() ? name() : name() + " " + suffix;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (current != null) current.stop(player);
    }
}
