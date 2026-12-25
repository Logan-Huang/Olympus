package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.List;

/**
 * The stone pits, so that somebody closes an open one after a restart as well, and nobody takes one for a cave or cuts the stair
 * away under others.
 */
final class PitArchive extends SavedData {
    /** More than the crews keep, because several may begin one in the same moment. */
    static final int LIMIT = 2 * StonePits.MOST;
    /** @param site the building site that the stone was for
     *  @param foot the last step of the stair, or 0 when it has not met rock
     *  @param open the cells of the turf that are still missing, none when the hole is closed */
    record Hole(BlockPos mouth, Direction ahead, BlockPos site, int foot, List<BlockPos> open) {}

    private static final Codec<Hole> HOLE = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("mouth").forGetter(Hole::mouth),
            Direction.CODEC.fieldOf("ahead").forGetter(Hole::ahead),
            BlockPos.CODEC.fieldOf("site").forGetter(Hole::site),
            Codec.intRange(0, StonePit.DEEPEST).fieldOf("foot").forGetter(Hole::foot),
            BlockPos.CODEC.listOf(0, StonePit.DEEPEST + 1).fieldOf("open").forGetter(Hole::open)
    ).apply(i, Hole::new));
    static final Codec<PitArchive> CODEC = HOLE.listOf(0, LIMIT).fieldOf("pits")
            .xmap(PitArchive::new, PitArchive::holes).codec();
    private static final SavedDataType<PitArchive> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus", "pits"), () -> new PitArchive(List.of()),
            CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<Hole> holes;

    PitArchive(List<Hole> saved) { holes = List.copyOf(saved); }

    static PitArchive of(ServerLevel level) { return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE); }

    List<Hole> holes() { return holes; }

    void holes(List<Hole> now) {
        if (now.equals(holes)) return;
        holes = List.copyOf(now);
        setDirty();
    }
}
