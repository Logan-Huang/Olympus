package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Ground that the drawing covers. Below a solid block grass, mycelium, paths and tilled soil turn to dirt within minutes, and
 * nylium to netherrack. Dry tilled soil without a crop does so in the open. A plan that asked for them would never be finished,
 * so it asks for what stays.
 */
final class SchematicGround {
    /** @param changed how many cells of the drawing are built as plain earth */
    record Settled(SchematicFile.Model model, SchematicPlan.Entry[] entries, int changed) {}

    private SchematicGround() {}

    /** The block this ground turns into where it lies, or null when it stays as it is. */
    static BlockState becomes(BlockState state, LevelReader level, BlockPos at) {
        if (state.is(Blocks.DIRT_PATH)) return state.canSurvive(level, at) ? null : Blocks.DIRT.defaultBlockState();
        if (state.is(Blocks.FARMLAND)) return state.canSurvive(level, at) && kept(level, at) ? null : Blocks.DIRT.defaultBlockState();
        boolean nylium = state.is(Blocks.CRIMSON_NYLIUM) || state.is(Blocks.WARPED_NYLIUM);
        if (!nylium && !state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.MYCELIUM)) return null;
        var above = level.getBlockState(at.above());
        if (above.is(Blocks.SNOW)) return null;
        boolean dark = above.getFluidState().isFull() || LightEngine.getLightDampeningInto(state, above, Direction.UP, above.getLightDampening()) >= 15;
        return !dark ? null : (nylium ? Blocks.NETHERRACK : Blocks.DIRT).defaultBlockState();
    }

    /** Tilled soil dries out and falls back to dirt, unless something grows on it or water is within four blocks. 162 cells at most. */
    private static boolean kept(LevelReader level, BlockPos at) {
        if (level.getBlockState(at.above()).is(BlockTags.MAINTAINS_FARMLAND)) return true;
        for (var near : BlockPos.betweenClosed(at.offset(-4, 0, -4), at.offset(4, 1, 4)))
            if (level.getFluidState(near).isSourceOfType(Fluids.WATER)) return true;
        return false;
    }

    /** One pass over the cells. At most two entries, dirt and netherrack, join the palette. */
    static Settled settle(SchematicFile.Model model, SchematicPlan.Entry[] entries, LevelReader level, java.util.function.Predicate<String> recipes) {
        short[] cells = null;
        var palette = new ArrayList<>(model.palette());
        var known = new ArrayList<>(Arrays.asList(entries));
        int changed = 0;
        for (int i = 0; i < model.cells().length; i++) {
            int entry = model.cells()[i];
            if (entry < 0 || entries[entry].state() == null) continue;
            var earth = becomes(entries[entry].state(), level, new BlockPos(i % model.width(), i / (model.width() * model.length()), i / model.width() % model.length()));
            if (earth == null) continue;
            int at = -1;
            for (int k = 0; k < known.size() && at < 0; k++) if (known.get(k).state() == earth) at = k;
            if (at < 0) {
                at = known.size();
                String text = net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(earth);
                palette.add(text);
                known.add(SchematicPlan.classify(text, earth, recipes));
            }
            if (cells == null) cells = model.cells().clone();
            cells[i] = (short) at;
            changed++;
        }
        if (cells == null) return new Settled(model, entries, 0);
        return new Settled(new SchematicFile.Model(model.format(), model.width(), model.height(), model.length(), java.util.List.copyOf(palette), cells,
                model.specified(), model.entities(), model.blockEntities(), model.dataVersion(), model.regions(), model.sections(), model.ground()), known.toArray(SchematicPlan.Entry[]::new), changed);
    }
}
