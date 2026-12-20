package dev.olympus.server;

/** Turn the view independently of the already checked travel direction. */
record Heading(float yaw, float pitch, float forward, float strafe) {
    static final float WALK_TURN = 28;

    static float difference(float target, float current) {
        float delta = (target - current) % 360;
        return delta >= 180 ? delta - 360 : delta < -180 ? delta + 360 : delta;
    }

    static float turn(float current, float target, float limit) {
        return current + Math.clamp(difference(target, current), -limit, limit);
    }

    static Heading walking(float current, float pitch, double dx, double dy, double dz) {
        double distance = Math.hypot(dx, dz);
        if (distance < 0.001) return new Heading(current, pitch, 0, 0);
        float course = (float) Math.toDegrees(Math.atan2(-dx, dz));
        // A recorded route often consists entirely of single-block steps. Turn
        // into the first one, then leave the view steady for fine centering.
        boolean correction = distance < 0.65;
        float error = Math.abs(difference(course, current));
        // Ease through short bends. Each local A* waypoint can alternate
        // between a diagonal and a cardinal even on a near-straight bearing.
        float limit = distance <= 1.45 && error <= 70 ? 13 : WALK_TURN;
        float yaw = correction || error < 2
                ? current : turn(current, course, Math.min(limit, 0.7f * error));
        float gaze = (float) Math.clamp(5 - 24 * Math.atan2(dy, Math.max(distance, 3)), -9, 16);
        float tilt = turn(pitch, gaze, Math.min(12, 0.45f * Math.abs(gaze - pitch)));
        float remaining = difference(course, yaw);
        if (!correction && Math.abs(remaining) > 70) return new Heading(yaw, tilt, 0, 0);
        double angle = Math.toRadians(remaining);
        return new Heading(yaw, tilt, (float) Math.cos(angle), (float) -Math.sin(angle));
    }

}
