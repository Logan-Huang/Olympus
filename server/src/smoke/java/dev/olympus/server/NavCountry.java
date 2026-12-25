package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.ArrayList;
import java.util.List;

/**
 * Country for the walking bench: a hillside, a wood and a village, the same blocks in every run. The shapes come from one fixed
 * seed and nothing else, so two versions of the walk can be compared leg by leg.
 */
final class NavCountry {
    private static final long SEED = 20261225;
    private static List<BlockPos> field = List.of();

    private NavCountry() {}

    /** Forty-four blocks over hills of up to five blocks with banks nobody climbs, a pond, boulders, bushes and grass. */
    static void rough(ServerLevel level, int x, int feet, int z) {
        for (int dx = -4; dx <= 48; dx++) for (int dz = -16; dz <= 16; dz++) {
            // Level ground at both ends, so that a leg starts and ends at a known height.
            double fade = Math.clamp((Math.min(dx, 44 - dx) - 1) / 4.0, 0, 1);
            double hill = 4.4 * noise(dx, dz, 7, 1) + (noise(dx, dz, 9, 2) > 0.62 ? 2 : 0);
            int height = (int) Math.floor(hill * fade);
            boolean pond = Math.hypot(dx - 22, (dz + 7) * 1.3) < 3.6, shore = Math.hypot(dx - 22, (dz + 7) * 1.3) < 5.5;
            if (shore) height = Math.min(height, 1);
            if (pond) height = 0;
            column(level, x + dx, feet, z + dz, height);
            if (pond) {
                put(level, x + dx, feet - 1, z + dz, Blocks.WATER);
                continue;
            }
            if (fade == 0) continue;
            double pick = random(dx, dz, 3);
            var top = new BlockPos(x + dx, feet + height, z + dz);
            if (pick < 0.02) put(level, top, Blocks.COBBLESTONE.defaultBlockState());
            else if (pick < 0.04) put(level, top, leaves());
            else if (pick < 0.30) put(level, top, Blocks.SHORT_GRASS.defaultBlockState());
            else if (pick < 0.34) put(level, top, Blocks.POPPY.defaultBlockState());
        }
    }

    /** Forty blocks of closed wood: a trunk in most squares of four, branches two to four blocks up, bushes and fallen trunks. */
    static void wood(ServerLevel level, int x, int feet, int z) {
        for (int dx = -4; dx <= 44; dx++) for (int dz = -16; dz <= 16; dz++) {
            double fade = Math.clamp((Math.min(dx, 40 - dx) - 1) / 3.0, 0, 1);
            int height = noise(dx, dz, 8, 4) * fade > 0.5 ? 1 : 0;
            column(level, x + dx, feet, z + dz, height);
            if (fade == 0) continue;
            double pick = random(dx, dz, 5);
            var top = new BlockPos(x + dx, feet + height, z + dz);
            if (pick < 0.03) put(level, top, leaves());
            else if (pick < 0.2) put(level, top, Blocks.SHORT_GRASS.defaultBlockState());
            else if (pick < 0.26) put(level, top, Blocks.FERN.defaultBlockState());
            else if (pick < 0.3) {
                put(level, top, Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                put(level, top.above(), Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
            }
        }
        for (int gx = 0; gx < 9; gx++) for (int gz = -4; gz < 4; gz++) {
            double pick = random(gx, gz, 6);
            int dx = 3 + gx * 4 + (int) (random(gx, gz, 7) * 3), dz = gz * 4 + (int) (random(gx, gz, 8) * 3);
            int height = noise(dx, dz, 8, 4) * Math.clamp((Math.min(dx, 40 - dx) - 1) / 3.0, 0, 1) > 0.5 ? 1 : 0;
            if (pick < 0.12) {
                for (int k = 0; k < 3; k++) put(level, x + dx, feet + height, z + dz + k, Blocks.OAK_LOG);
                continue;
            }
            if (pick > 0.85) continue;
            int crown = height + (random(gx, gz, 9) < 0.3 ? 2 : random(gx, gz, 9) < 0.7 ? 3 : 4);
            for (int layer = 0; layer < 3; layer++) for (int lx = -2; lx <= 2; lx++) for (int lz = -2; lz <= 2; lz++) {
                if (Math.abs(lx) + Math.abs(lz) > (layer == 2 ? 2 : 3)) continue;
                var pos = new BlockPos(x + dx + lx, feet + crown + layer, z + dz + lz);
                if (level.getBlockState(pos).isAir()) put(level, pos, leaves());
            }
            for (int y = height; y < crown + 2; y++) put(level, x + dx, feet + y, z + dz, Blocks.OAK_LOG);
        }
    }

    /** A village street with houses, fenced yards, a field, a well and the clutter that stands about in between. */
    static void village(ServerLevel level, int x, int feet, int z) {
        for (int dx = -3; dx <= 47; dx++) {
            int bend = (int) Math.round(2 * Math.sin(dx / 7.0));
            for (int k = -1; k <= 1; k++) put(level, x + dx, feet - 1, z + bend + k, Blocks.DIRT_PATH);
        }
        for (int dz = -14; dz <= 14; dz++) for (int k = 0; k <= 1; k++) put(level, x + 21 + k, feet - 1, z + dz, Blocks.DIRT_PATH);
        house(level, x + 4, feet, z - 12, 6, 7);
        house(level, x + 12, feet, z - 11, 7, 6);
        house(level, x + 26, feet, z - 12, 6, 6);
        house(level, x + 4, feet, z + 5, 7, 6);
        house(level, x + 31, feet, z + 4, 6, 7);
        // A field in a border of logs, wet and sown. Nobody may run over it.
        var cells = new ArrayList<BlockPos>();
        for (int dx = 0; dx < 7; dx++) for (int dz = 0; dz < 9; dz++) {
            var ground = new BlockPos(x + 13 + dx, feet - 1, z + 4 + dz);
            if (dx == 0 || dx == 6 || dz == 0 || dz == 8) put(level, ground, Blocks.OAK_LOG.defaultBlockState());
            else if (dx == 3) put(level, ground, Blocks.WATER.defaultBlockState());
            else {
                put(level, ground, Blocks.FARMLAND.defaultBlockState().setValue(BlockStateProperties.MOISTURE, 7));
                put(level, ground.above(), Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, (dx * 3 + dz) % 8));
                cells.add(ground);
            }
        }
        field = List.copyOf(cells);
        // A pen with its gate shut, and a yard with one side open.
        fence(level, x + 35, feet, z - 12, 8, 6, -1);
        fence(level, x + 23, feet, z + 4, 6, 6, 3);
        for (int dx = 0; dx < 4; dx++) for (int dz = 0; dz < 4; dz++) {
            boolean rim = dx == 0 || dx == 3 || dz == 0 || dz == 3;
            put(level, x + 24 + dx, feet - 1, z - 5 + dz, rim ? Blocks.COBBLESTONE : Blocks.WATER);
            if (rim) put(level, x + 24 + dx, feet, z - 5 + dz, Blocks.COBBLESTONE);
        }
        int[][] clutter = {{9, -3}, {10, -3}, {20, -4}, {32, -3}, {33, -4}, {12, 3}, {38, 2}, {30, 2}, {2, 4}};
        for (int i = 0; i < clutter.length; i++) put(level, x + clutter[i][0], feet, z + clutter[i][1], i % 3 == 0 ? Blocks.HAY_BLOCK : i % 3 == 1 ? Blocks.BARREL : Blocks.OAK_FENCE);
        for (int dx = 0; dx <= 44; dx++) for (int dz = -14; dz <= 14; dz++) {
            var pos = new BlockPos(x + dx, feet, z + dz);
            if (random(dx, dz, 10) < 0.12 && level.getBlockState(pos).isAir() && level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK))
                put(level, pos, (random(dx, dz, 11) < 0.7 ? Blocks.SHORT_GRASS : Blocks.DANDELION).defaultBlockState());
        }
    }

    /** Cells of the field that are earth again since the village was built. */
    static int trampled(ServerLevel level) {
        return (int) field.stream().filter(pos -> !level.getBlockState(pos).is(Blocks.FARMLAND)).count();
    }

    private static void house(ServerLevel level, int x, int feet, int z, int wide, int deep) {
        for (int dx = 0; dx < wide; dx++) for (int dz = 0; dz < deep; dz++) for (int y = 0; y < 5; y++) {
            boolean wall = dx == 0 || dx == wide - 1 || dz == 0 || dz == deep - 1;
            put(level, x + dx, feet + y, z + dz, y == 4 ? Blocks.SPRUCE_PLANKS : !wall ? Blocks.AIR : y == 0 ? Blocks.COBBLESTONE : Blocks.OAK_PLANKS);
        }
        // Eaves that hang over the way along the wall, two blocks and a half above it.
        for (int dx = -1; dx <= wide; dx++) for (int dz = -1; dz <= deep; dz++)
            if (dx == -1 || dx == wide || dz == -1 || dz == deep) put(level, x + dx, feet + 3, z + dz, Blocks.SPRUCE_SLAB);
    }

    /** @param open the cell along the near side that is left out, or none */
    private static void fence(ServerLevel level, int x, int feet, int z, int wide, int deep, int open) {
        for (int dx = 0; dx < wide; dx++) for (int dz = 0; dz < deep; dz++)
            if ((dx == 0 || dx == wide - 1 || dz == 0 || dz == deep - 1) && !(dz == 0 && dx == open)) put(level, x + dx, feet, z + dz, Blocks.OAK_FENCE);
    }

    private static void column(ServerLevel level, int x, int feet, int z, int height) {
        for (int y = 0; y < height; y++) put(level, x, feet + y, z, y == height - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT);
    }

    private static BlockState leaves() { return Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true); }

    private static void put(ServerLevel level, int x, int y, int z, Block block) { put(level, new BlockPos(x, y, z), block.defaultBlockState()); }

    private static void put(ServerLevel level, BlockPos pos, BlockState state) { level.setBlock(pos, state, 2); }

    /** Smooth between fixed values on a grid, from zero to one. */
    private static double noise(int x, int z, int grid, int salt) {
        int gx = Math.floorDiv(x, grid), gz = Math.floorDiv(z, grid);
        double fx = ease((x - gx * grid) / (double) grid), fz = ease((z - gz * grid) / (double) grid);
        double near = random(gx, gz, salt) * (1 - fx) + random(gx + 1, gz, salt) * fx;
        double far = random(gx, gz + 1, salt) * (1 - fx) + random(gx + 1, gz + 1, salt) * fx;
        return near * (1 - fz) + far * fz;
    }

    private static double ease(double t) { return t * t * (3 - 2 * t); }

    private static double random(int x, int z, int salt) {
        long h = SEED + x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + salt * 0x165667B19E3779F9L;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 11) / (double) (1L << 53);
    }
}
