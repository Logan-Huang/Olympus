package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.List;

/** The 27 slots of one box in an open menu. A double chest shows two boxes at once, and each keeps its own
 * receipt, so everything that counts or moves items still deals with one position and 27 slots. */
record BoxSlots(List<Slot> own, BlockPos mate, List<Slot> other) {
    static final int SIZE = 27;

    /** The other half of a double chest, or null for a single box and for halves that do not fit together. */
    static BlockPos mate(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return null;
        var mate = pos.relative(ChestBlock.getConnectedDirection(state));
        var other = level.getBlockState(mate);
        return other.is(Blocks.CHEST) && other.getValue(ChestBlock.TYPE) == state.getValue(ChestBlock.TYPE).getOpposite()
                && mate.relative(ChestBlock.getConnectedDirection(other)).equals(pos) ? mate : null;
    }

    /** Null unless this menu really shows the box at that position. */
    static BoxSlots of(EntityPlayerMPFake p, BlockPos pos, ChestMenu menu) {
        var level = p.level();
        if (!(level.getBlockEntity(pos) instanceof Container box)) return null;
        var slots = menu.slots.stream().filter(s -> s.container == menu.getContainer()).toList();
        if (menu.getContainer() == box) return slots.size() == SIZE ? new BoxSlots(slots, null, List.of()) : null;
        var mate = mate(level, pos);
        if (mate == null || slots.size() != 2 * SIZE || !(menu.getContainer() instanceof CompoundContainer pair)
                || !(level.getBlockEntity(mate) instanceof Container second) || !pair.contains(box) || !pair.contains(second))
            return null;
        // Vanilla lists the right-hand block of a double chest first.
        boolean first = level.getBlockState(pos).getValue(ChestBlock.TYPE) == ChestType.RIGHT;
        var front = slots.subList(0, SIZE);
        var back = slots.subList(SIZE, 2 * SIZE);
        return new BoxSlots(first ? front : back, mate, first ? back : front);
    }

    static List<Stack> read(List<Slot> slots) { return slots.stream().map(s -> MenuActions.read(s.getItem())).toList(); }
}
