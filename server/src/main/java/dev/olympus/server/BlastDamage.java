package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** Sorts an explosion into the two records: blocks of a building to {@link SiteDamage}, natural ground to {@link Craters}. */
public final class BlastDamage {
    private static ProjectJournal houses;

    private BlastDamage() {}

    static void track(ServerLevel level, ProjectJournal journal, java.util.function.Supplier<SchematicArchive> archive, java.nio.file.Path library) {
        houses = journal;
        SiteDamage.track(level, journal, archive, library);
    }

    /** A paid block of some building stands or stood here. */
    static boolean owned(ServerLevel level, BlockPos pos) { return SiteDamage.owner(level, pos) == SiteDamage.Owner.BUILDING; }

    /** Explosion callback. The building's side has already seen the change itself. */
    public static void lost(ServerLevel level, BlockPos pos, BlockState before, Explosion explosion) {
        if (!level.getServer().isSameThread() || before.isAir() || !level.getBlockState(pos).isAir()) return;
        // Whoever lights TNT in the open wants the hole. Their houses are repaired all the same.
        if (explosion.getDirectSourceEntity() instanceof PrimedTnt && explosion.getIndirectSourceEntity() instanceof Player) return;
        SiteDamage.crater(level, pos, before, explosion.center());
    }

    /** Solid ground retires a crater cell. Water, fire, snow or a tuft of grass in the hole does not. */
    public static void refilled(ServerLevel level, BlockPos pos, BlockState now) {
        if (now.getBlock() instanceof LiquidBlock || now.getBlock() instanceof BaseFireBlock || now.canBeReplaced()
                || now.is(Blocks.SNOW)) return;
        Craters.repaired(level, pos);
    }

    static void repaired(ServerLevel level, BlockPos pos) { SiteDamage.repaired(level, pos); }

    static boolean hit(ServerLevel level, BlockPos pos) { return before(level, pos) != null; }

    /** An in-progress wing has paid cells before it joins the completed settlement. */
    static ProjectJournal.Entry unfinished(ServerLevel level) {
        var entry = houses == null ? null : houses.latest();
        return entry != null && !entry.state().equals("built") ? entry : null;
    }

    /** What a building misses here, or null. */
    static BlockState before(ServerLevel level, BlockPos pos) { return SiteDamage.target(level, pos); }

    static boolean matches(ServerLevel level, BlockPos pos, String item) {
        var state = before(level, pos);
        return state != null && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(item);
    }

    static List<BlockPos> nearby(ServerLevel level, BlockPos here) { return SiteDamage.nearby(level, here, 20); }
}
