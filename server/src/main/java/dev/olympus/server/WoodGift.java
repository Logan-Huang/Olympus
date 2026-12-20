package dev.olympus.server;

/** Count ordinary planks and logs separately. Keep the helper's last log or four boards. */
record WoodGift(int slot, int count) {
    static int amount(String id, int stock, int missingLogs, int usableBoards) {
        if (missingLogs <= 0 || stock <= 0 || id.contains(":")) return 0;
        // Each item is tossed individually and the recipient waits until the handoff
        // is verified. Limit the toss itself to 1.2 seconds even on a full stack.
        if (id.endsWith("_log") && HouseEnvelope.log(id)) return Math.min(12, Math.min(missingLogs, stock - 1));
        if (!HouseEnvelope.family(id, "_planks")) return 0;
        return Math.max(0, Math.min(Math.min(24, stock - 4), Math.min(4 * missingLogs, usableBoards)));
    }
}
