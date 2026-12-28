package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Where an ordered house goes: in front of whoever asked, a few steps away. "Near me" leaves the choice of better ground close
 * by to the crew. "Here" names the spot, and nothing moves the house from it.
 */
record HousePlace(BlockPos stand, Direction facing, boolean here) {
    /** A house whose nearest wall is further away than this has to be looked for. */
    private static final int IN_SIGHT = 12;

    /** The three residents of a cottage compare the ground around them and take what fits. No spot can be kept there. */
    static final String OWN_PLOT = "They pick clear ground close by for this kind of house, so it may not stand on this very spot. ";

    /** The middle of a house of this size, straight ahead at the height of the owner's feet. */
    BlockPos ahead(int width, int length) { return stand.relative(facing, Math.max(width, length) / 2 + 3); }

    /** The middle of a footprint. {@link #corner} leads back to the same place, also with an even size. */
    static BlockPos middle(StudioSite.Origin corner, int width, int length) {
        return new BlockPos(corner.x() + (width - 1) / 2, corner.y(), corner.z() + (length - 1) / 2);
    }

    static BlockPos corner(BlockPos middle, int width, int length) {
        return middle.offset(-(width - 1) / 2, 0, -(length - 1) / 2);
    }

    /** Why nothing can be built on the spot that was asked for, and what to say instead. */
    static String refusal(String trouble) {
        return "I can't build right here: " + trouble + ". Stand somewhere else and say it again, or say \"build a house near here\" "
                + "and the crew looks for better ground close by.";
    }

    /** Nothing can stand in front of the owner, and the map of the crew has nothing round about. An honest answer is better than a house in a lake. */
    static final String NOWHERE = "The crew knows no dry and fairly level ground for it within " + StudioSite.WIDE + " blocks of you. Stand somewhere else and ask again.";

    /** Where to look for a house that does not stand right in front of its owner, or an empty text. */
    String told(BlockPos middle, int width, int length) {
        var corner = corner(middle, width, length);
        int dx = beyond(stand.getX(), corner.getX(), width), dz = beyond(stand.getZ(), corner.getZ(), length);
        long blocks = Math.round(Math.hypot(dx, dz));
        if (blocks <= IN_SIGHT) return "";
        int east = middle.getX() - stand.getX(), south = middle.getZ() - stand.getZ();
        // A direction counts when it makes up a fair part of the way.
        String way = (Math.abs(south) * 5 < Math.abs(east) * 2 ? "" : south < 0 ? "north" : "south")
                + (Math.abs(east) * 5 < Math.abs(south) * 2 ? "" : east < 0 ? "west" : "east");
        return " The house goes " + blocks + " blocks " + way + " of where you asked for it, around " + middle.toShortString() + ".";
    }

    private static int beyond(int at, int from, int size) { return Math.max(0, Math.max(from - at, at - (from + size - 1))); }
}
