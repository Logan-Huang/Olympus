package dev.olympus.server;

/** Re-form the same paid shift for a limited number of recoverable interruptions.
 * Stop, cancellation, unconfirmed placement and lost protection are never retries. */
final class GalleryRetry {
    private int highWater = -1;
    private int attempts;

    void reset() {
        highWater = -1;
        attempts = 0;
    }

    String schedule(int placed, String status, String detail) {
        String reason;
        if (status.equals("cancelled") && detail.startsWith("safety interruption during ")) {
            // Danger is not a failed construction attempt. Several attacks at
            // night must not permanently retire an otherwise sound building.
            return "had to get out of danger";
        } else if (status.equals("failed") && (detail.startsWith("unsafe return route to ")
                || detail.startsWith("couldn't safely return to ") || detail.endsWith("no visible route")
                || detail.endsWith("no progress toward destination") || detail.endsWith("work space occupied"))) {
            reason = "couldn't get back into position";
        } else if (status.equals("failed") && (detail.endsWith("no reachable unclaimed trunk in surveyed area")
                || detail.startsWith("timed out gathering materials"))) {
            reason = "needs another timber run";
        } else {
            return null;
        }
        return count(placed, reason);
    }

    String afterRoof(int placed) {
        return count(placed, "finished the slope after a teammate died");
    }

    private String count(int placed, String reason) {
        if (placed > highWater) {
            highWater = placed;
            attempts = 0;
        }
        return ++attempts <= 3 ? reason : null;
    }

    int delay() { return 120 * Math.max(1, attempts); }
}
