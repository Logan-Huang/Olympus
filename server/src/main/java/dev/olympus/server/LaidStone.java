package dev.olympus.server;

import java.util.regex.Pattern;

/** A stone that the crew has laid in one of its stairs to get up on it, as the notes keep it over a restart: where it lies, and which block it is. */
record LaidStone(int x, int y, int z, String block) {
    /** The last ones on the stair of one miner. */
    static final int MOST = 64;
    private static final Pattern LINE = Pattern.compile("(-?\\d{1,8}) (-?\\d{1,3}) (-?\\d{1,8}) ([a-z0-9_]{1,64})");

    /** Null for a line that says anything else. Nobody knows the block there then, and it stays. */
    static LaidStone read(String line) {
        var said = line == null ? null : LINE.matcher(line);
        if (said == null || !said.matches()) return null;
        int x = Integer.parseInt(said.group(1)), y = Integer.parseInt(said.group(2)), z = Integer.parseInt(said.group(3));
        return Math.abs(x) >= 30_000_000 || Math.abs(z) >= 30_000_000 || y < -64 || y > 320 ? null : new LaidStone(x, y, z, said.group(4));
    }

    @Override public String toString() { return x + " " + y + " " + z + " " + block; }
}
