package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;

import java.util.Collection;
import java.util.List;

/**
 * Torches on the floor of a stone pit. It stays open for as long as the house takes, and what comes to life in a dark room
 * walks up the stair to the crew. Whoever has a torch, or a coal and a stick, sets one where it is dark. Nobody fetches any.
 */
final class PitLight {
    /** Light at which the next torch is due, and how far around it a torch counts. It gives 14 and loses one with each block. */
    private static final int DIM = 3, SPREAD = 8;
    /** Places tried with a look in one go. */
    private static final int TRIES = 6;
    private PitLight() {}

    /** The next step to light the room around this worker, or null. Looks at no more than the 136 places of the room. */
    static Skill next(EntityPlayerMPFake p, Claims claims, StonePit pit) {
        var bag = p.getInventory();
        boolean torch = bag.countItem(Items.TORCH) > 0;
        if (!torch && (bag.countItem(Items.STICK) == 0 || bag.countItem(Items.COAL) + bag.countItem(Items.CHARCOAL) == 0)) return null;
        var room = pit.stances();
        var dark = room.stream().filter(at -> p.level().getBrightness(LightLayer.BLOCK, at) <= DIM).toList();
        if (dark.isEmpty()) return null;
        var spot = spots(pit, room, dark).stream().filter(at -> p.level().getBlockState(at).isAir()).limit(TRIES)
                .filter(at -> Place.support(p, at, true) != null).findFirst().orElse(null);
        if (spot == null) return null;
        if (torch) return new Place(claims, "torch", spot);
        return MenuActions.hasRoom(p, new ItemStack(Items.TORCH, 4)) ? new Craft("torch", 1) : null;
    }

    /** Places for a torch that light any of the dark ones, the best first: off the lane that everybody walks if there is one, never on the stair. */
    static List<BlockPos> spots(StonePit pit, Collection<BlockPos> room, Collection<BlockPos> dark) {
        record Spot(BlockPos at, boolean lane, long lit, int side) {}
        return room.stream().filter(at -> pit.step(at) > pit.foot())
                .map(at -> new Spot(at, pit.lane(at) == 0, dark.stream().filter(cell -> cell.distManhattan(at) <= SPREAD).count(), Math.abs(pit.lane(at))))
                .filter(spot -> spot.lit() > 0)
                .sorted(java.util.Comparator.comparing(Spot::lane).thenComparingLong(spot -> -spot.lit()).thenComparingInt(spot -> -spot.side()))
                .map(Spot::at).toList();
    }
}
