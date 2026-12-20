package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** Permission-only history of recent human scatters. Keys identify item entities,
 * never players. No coordinates, inventory contents or player names are stored. */
final class DropVeto extends SavedData {
    private record Entry(UUID item, long expires) {}
    private static final int LIMIT = 4096;
    private static final Codec<Entry> ENTRY = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("item").forGetter(Entry::item),
            Codec.LONG.fieldOf("expires").forGetter(Entry::expires)
    ).apply(i, Entry::new));
    private static final Codec<DropVeto> CODEC = ENTRY.listOf(0, LIMIT).fieldOf("drops").xmap(
            DropVeto::new, veto -> List.copyOf(veto.entries.values())).codec();
    static final SavedDataType<DropVeto> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus", "drop_veto"), () -> new DropVeto(List.of()),
            CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
    private final LinkedHashMap<UUID, Entry> entries = new LinkedHashMap<>();

    private DropVeto(List<Entry> entries) {
        for (var entry : entries) this.entries.put(entry.item(), entry);
    }

    static DropVeto of(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    void protect(UUID id, long tick) {
        // Item aging pauses in unloaded chunks. Keep a generous margin beyond the five minute despawn.
        entries.put(id, new Entry(id, tick + 144000));
        if (entries.size() > LIMIT) entries.pollFirstEntry();
        setDirty();
    }

    boolean contains(UUID id, long tick) {
        while (!entries.isEmpty() && entries.firstEntry().getValue().expires() <= tick) {
            entries.pollFirstEntry();
            setDirty();
        }
        var found = entries.get(id);
        return found != null && found.expires() > tick;
    }
}
