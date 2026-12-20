package dev.olympus.server;

/** Supplement an already stocked pack. Never mill the logs reserved for posts. */
record LumberReserve(int posts, int boards, int minimum) {
    static LumberReserve forRole(String role) {
        return switch (role) {
            case "Hermes", "Artemis" -> new LumberReserve(24, 48, 12);
            case "Atlas", "Athena" -> new LumberReserve(16, 48, 6);
            default -> new LumberReserve(12, 32, 6);
        };
    }

    int mill(int logs, int planks) {
        return Math.clamp(Math.min(logs - minimum, Math.ceilDiv(boards - planks, 4)), 0, 4);
    }

    int gather(int logs, int planks) {
        return Math.clamp(posts - logs + Math.max(0, Math.ceilDiv(boards - planks, 4)), 0, 4);
    }
}
