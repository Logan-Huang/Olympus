package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;

/** What counts as the receipt's block still standing, and what counts as its place being empty. Pure. */
final class CellMatch {
    private CellMatch() {}

    /** The block of the receipt, whatever a neighbour, the weather or a click has made of it since. */
    static boolean alike(BlockState target, BlockState actual) {
        if (target == actual) return true;
        Block wanted = target.getBlock(), found = actual.getBlock();
        if (wanted == found || wanted.asItem() != Items.AIR && wanted.asItem() == found.asItem()) return true;
        var a = path(wanted);
        var b = path(found);
        return soil(a) && soil(b) || a.contains("copper") && b.contains("copper") && aged(a).equals(aged(b));
    }

    /** As the receipt has it. Turned the wrong way it is not. A door may stand open and a fence may have lost a neighbour. */
    static boolean holds(BlockState target, BlockState actual, boolean exact) {
        if (target == actual) return true;
        if (!alike(target, actual)) return false;
        if (!exact) return true;
        if (target.getBlock() != actual.getBlock()) {
            // Grass grows over earth and copper ages. A path is trodden, a field tilled, and a torch on the floor is not on the wall.
            return target.getBlock().asItem() != actual.getBlock().asItem() && !target.is(Blocks.DIRT_PATH) && !target.is(Blocks.FARMLAND);
        }
        if (target.getBlock() instanceof ChestBlock) return target.getValue(ChestBlock.FACING) == actual.getValue(ChestBlock.FACING);
        return SchematicRules.progress(SchematicRules.State.parse(BlockStateParser.serialize(target)),
                SchematicRules.State.parse(BlockStateParser.serialize(actual))) == SchematicRules.Progress.COMPLETE;
    }

    /** Nothing of a building is left here: air, fluid, fire, a layer of snow, a tuft of grass. */
    static boolean gone(BlockState actual) {
        return actual.isAir() || actual.canBeReplaced() || actual.getBlock() instanceof BaseFireBlock || actual.is(Blocks.SNOW);
    }

    /** Earth that slid or was shovelled into the hole. Nobody builds a wall of it. */
    static boolean filled(BlockState actual) {
        var family = CraterMaterials.family(path(actual.getBlock()));
        return family == CraterMaterials.Family.SOIL || family == CraterMaterials.Family.SAND
                || family == CraterMaterials.Family.RED_SAND || family == CraterMaterials.Family.GRAVEL;
    }

    /** Something that can have been part of a building whose drawing is lost. Rock and earth count: the wall may be sandstone,
     * and where it was a hillside the same block goes back. Plants, leaves and snow do not. */
    static boolean stood(BlockState before) {
        return before.getBlock().asItem() != Items.AIR && !gone(before) && !before.is(net.minecraft.tags.BlockTags.LEAVES)
                && !(before.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock);
    }

    static boolean furniture(BlockState state) { return state.hasBlockEntity() || state.is(Blocks.CRAFTING_TABLE); }

    static String path(Block block) { return BuiltInRegistries.BLOCK.getKey(block).getPath(); }

    private static boolean soil(String id) { return CraterMaterials.family(id) == CraterMaterials.Family.SOIL; }

    private static String aged(String id) { return id.replaceFirst("^waxed_", "").replaceFirst("^(exposed|weathered|oxidized)_", ""); }
}
