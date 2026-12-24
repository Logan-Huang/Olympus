package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Where the crew has set down furnaces for the work and for which site, so that they are cleared away when the site has
 * ended, also after a restart. What is in them is not written down here. The next visitor sees that. */
final class KilnArchive extends SavedData {
    static final int LIMIT = 256;
    /** @param site the origin of the building site, or the furnace itself when no site sent for it
     *  @param stance where somebody stood and used it */
    record Stand(BlockPos at, BlockPos site, BlockPos stance) {}

    private static final Codec<Stand> STAND = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("at").forGetter(Stand::at),
            BlockPos.CODEC.fieldOf("site").forGetter(Stand::site),
            BlockPos.CODEC.fieldOf("stance").forGetter(Stand::stance)
    ).apply(i, Stand::new));
    static final Codec<KilnArchive> CODEC = STAND.listOf(0, LIMIT).fieldOf("furnaces")
            .xmap(KilnArchive::new, archive -> List.copyOf(archive.stands.values())).codec();
    private static final SavedDataType<KilnArchive> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus", "kilns"), () -> new KilnArchive(List.of()),
            CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final Map<BlockPos, Stand> stands = new LinkedHashMap<>();

    KilnArchive(List<Stand> saved) { for (var stand : saved) stands.put(stand.at(), stand); }

    static KilnArchive of(ServerLevel level) { return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE); }

    Stand at(BlockPos pos) { return stands.get(pos); }
    List<Stand> stands() { return List.copyOf(stands.values()); }

    void add(BlockPos at, BlockPos site, BlockPos stance) {
        stands.put(at.immutable(), new Stand(at.immutable(), site.immutable(), stance.immutable()));
        if (stands.size() > LIMIT) stands.remove(stands.keySet().iterator().next());
        setDirty();
    }

    void remove(BlockPos at) { if (stands.remove(at) != null) setDirty(); }
}
