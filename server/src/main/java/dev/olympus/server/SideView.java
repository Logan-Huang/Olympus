package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.HeldKeys;

/**
 * The eyes stay on the work while the feet go on. The walk steers by its own course as if the view had never left it, and
 * the same way is then pressed on the keys of a body that looks elsewhere: sideways or backwards, without a run. A moment
 * after the last block the head turns back.
 */
final class SideView {
    /** Ticks the eyes stay after a click, one more than the hand needs for the next one, and how fast they turn back. */
    static final int STAY = 3;
    static final float TURN = 45, RUN = 45;

    /** The view and the keys for one way. */
    record Keys(float forward, float strafe) {
        /** The same way for a view that has turned.
         * @param turned degrees from the new view to the old one, to the right */
        Keys seen(float turned) {
            double a = Math.toRadians(turned), cos = Math.cos(a), sin = Math.sin(a);
            return new Keys((float) (forward * cos + strafe * sin), (float) (strafe * cos - forward * sin));
        }
        /** Nobody runs unless the keys take him mostly forward. */
        boolean runs() { return forward > 0 && Math.abs(Math.toDegrees(Math.atan2(strafe, forward))) <= RUN; }
    }

    private boolean held;
    private int until;
    private float yaw, pitch, course, tilt;

    boolean held() { return held; }

    /** The eyes have just turned to a block. The walk was on this course before. */
    void turned(EntityPlayerMPFake p, float course, float tilt, int now) {
        if (!held) {
            this.course = course;
            this.tilt = tilt;
        }
        held = true;
        yaw = p.getYRot();
        pitch = p.getXRot();
        until = now + STAY;
    }

    /** Before a step of the walk. */
    void before(EntityPlayerMPFake p) { if (held) look(p, course, tilt); }

    /** After it, with the keys of the walk pressed. */
    void after(EntityPlayerMPFake p, int now) {
        if (!held) return;
        course = p.getYRot();
        tilt = p.getXRot();
        if (now >= until) {
            yaw = Heading.turn(yaw, course, TURN);
            pitch = Heading.turn(pitch, tilt, TURN);
            if (Math.abs(Heading.difference(course, yaw)) < 0.01f) { held = false; return; }
        }
        var inputs = Survival.inputs(p);
        var pressed = (HeldKeys) inputs;
        var keys = new Keys(pressed.olympus$forward(), pressed.olympus$strafing()).seen(Heading.difference(course, yaw));
        look(p, yaw, pitch);
        inputs.setForward(keys.forward()).setStrafing(keys.strafe());
        if (p.isSprinting() && !keys.runs()) inputs.setSprinting(false);
    }

    /** The walk is over. The view stays where it is. */
    void done() { held = false; }

    private static void look(EntityPlayerMPFake p, float yaw, float pitch) {
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(pitch);
    }
}
