package dev.olympus.server;

import java.util.ArrayList;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * The side a door is hung on. The game takes it from what stands beside the door: from the wall when there is a window or a
 * gap on the other side, and from the other leaf of a double door. Only between equal sides the player chooses. Doors go in
 * last, so a drawing that asks for the other side asks for a door nobody can place, and the house would wait for it for
 * ever. Such a door is hung the way the game does it.
 */
final class DoorSwing {
    private DoorSwing() {}

    /**
     * @param left and {@code right} how many of the two blocks on that side fill their cell, seen by who looks the way the door faces
     * @param leafLeft another door on that side
     * @return the only side the game allows, or null where the click decides
     */
    static DoorHingeSide forced(int left, boolean leafLeft, int right, boolean leafRight) {
        if (leafLeft != leafRight) return leafLeft ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT;
        return left == right ? null : left > right ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT;
    }

    /**
     * The side for the door whose lower half is at this cell of a finished plan. Null when either will do, and also beside the
     * edge of the plan or a cell it leaves open: ground or another section of a megabase has a say there.
     */
    private static DoorHingeSide forced(IntFunction<BlockState> at, int cell, int w, int l, Direction facing) {
        var sides = new int[2];
        var leaves = new boolean[2];
        for (int i = 0; i < 2; i++) {
            var side = i == 0 ? facing.getCounterClockWise() : facing.getClockWise();
            int x = cell % w + side.getStepX(), z = cell / w % l + side.getStepZ();
            if (x < 0 || z < 0 || x >= w || z >= l) return null;
            int beside = cell + side.getStepX() + side.getStepZ() * w;
            for (int up = 0; up < 2; up++) {
                var state = at.apply(beside + up * w * l);
                if (state == null) return null;
                if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) sides[i]++;
                leaves[i] |= up == 0 && state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
            }
        }
        return forced(sides[0], leaves[0], sides[1], leaves[1]);
    }

    /**
     * The same drawing with every door on the side the game allows. The doors that change get entries of their own at the end
     * of the palette. One look at each cell.
     *
     * @param states what each entry of the palette stands for, or null
     */
    static SchematicFile.Model fit(SchematicFile.Model model, IntFunction<BlockState> states) {
        int w = model.width(), l = model.length(), plane = w * l;
        var drawn = model.cells();
        short[] cells = null;
        var palette = new ArrayList<>(model.palette());
        IntFunction<BlockState> at = i -> i < 0 || i >= drawn.length || drawn[i] < 0 ? null : states.apply(drawn[i]);
        for (int i = 0; i + plane < drawn.length; i++) {
            var lower = at.apply(i);
            if (lower == null || !(lower.getBlock() instanceof DoorBlock) || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) continue;
            var side = forced(at, i, w, l, lower.getValue(DoorBlock.FACING));
            if (side == null || side == lower.getValue(DoorBlock.HINGE)) continue;
            if (cells == null) cells = drawn.clone();
            for (int half = 0; half < 2; half++) {
                var state = at.apply(i + half * plane);
                if (state == null || state.getBlock() != lower.getBlock()) continue;
                String text = hung(model.palette().get(drawn[i + half * plane]), side);
                int entry = palette.indexOf(text);
                if (entry < 0) {
                    if (palette.size() >= Short.MAX_VALUE) return model;
                    entry = palette.size();
                    palette.add(text);
                }
                cells[i + half * plane] = (short) entry;
            }
        }
        return cells == null ? model : new SchematicFile.Model(model.format(), w, model.height(), l, palette, cells, model.specified(),
                model.entities(), model.blockEntities(), model.dataVersion(), model.regions(), model.sections(), model.ground());
    }

    /** As written in the file, with only the hinge replaced, so that an old file is still read as an old one. */
    static String hung(String text, DoorHingeSide side) {
        String hinge = "hinge=" + side.getSerializedName();
        if (text.contains("hinge=")) return text.replaceAll("hinge=\\w+", hinge);
        return text.endsWith("]") ? text.substring(0, text.length() - 1) + (text.endsWith("[]") ? "" : ",") + hinge + "]" : text + "[" + hinge + "]";
    }
}
