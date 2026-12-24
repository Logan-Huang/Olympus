package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.phys.Vec3;

/** Which check of the navigator refused a walk, worked out in the tick it ended. It only looks. */
final class WalkTrouble {
    private WalkTrouble() {}

    /** One look at the feet, the eight cells around them and the goal. */
    static String check(EntityPlayerMPFake p, Walk walk) {
        String said = walk.detail();
        String result = said.endsWith("UNSAFE") ? "UNSAFE" : said.endsWith("UNREACHABLE") ? "UNREACHABLE" : said.endsWith("STUCK") ? "STUCK" : null;
        if (result == null) return said.replaceAll("-?\\d+", "*");
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire()) return result + " body";
        if (p.getHealth() <= 6 || p.getFoodData().getFoodLevel() <= 0) return result + " unfit";
        Vec3 goal = field(walk, "goal");
        var end = BlockPos.containing(goal);
        var terrain = new NavigationTerrain(p, goal.y < p.getY() - 1).onFoot();
        if (!usable(terrain, p.blockPosition())) return result + " start " + cover(p, p.blockPosition());
        if (goal.subtract(p.position()).lengthSqr() > 32 * 32) return result + " goal over 32 blocks away";
        int exits = 0;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            if ((x != 0 || z != 0) && usable(terrain, p.blockPosition().offset(x, 0, z))) exits++;
        if (exits == 0) return result + " no exit";
        return result + (usable(terrain, end) ? " no route" : " goal " + cover(p, end));
    }

    /** The walk's view of the cells around a body, row by row from the north-west. Height above the block, "no" or "danger". */
    static java.util.List<String> floor(EntityPlayerMPFake p) {
        var terrain = new NavigationTerrain(p, false).onFoot();
        var floor = new java.util.ArrayList<String>();
        for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
            var surface = terrain.at(new NavigationRoute.Cell(p.getBlockX() + x, p.getBlockZ() + z));
            floor.add(surface.usable() ? String.format(java.util.Locale.ROOT, "%.3f", surface.y() - p.getBlockY())
                    : surface == NavigationRoute.Surface.DANGER ? "danger" : "no");
        }
        return floor;
    }

    private static boolean usable(NavigationTerrain terrain, BlockPos feet) {
        return terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ())).usable();
    }

    /** What lies in a cell, for example snow2, or air over something. */
    private static String cover(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        if (state.isAir()) return "air over " + TwinStage.id(p.level().getBlockState(pos.below()));
        return TwinStage.id(state) + (state.hasProperty(SnowLayerBlock.LAYERS) ? state.getValue(SnowLayerBlock.LAYERS) : "");
    }

    @SuppressWarnings("unchecked")
    static <T> T field(Walk walk, String name) {
        try {
            var field = Walk.class.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(walk);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Walk has no " + name, e);
        }
    }
}
