package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.olympus.server.StorageLedger.Entry;
import dev.olympus.server.StorageLedger.Location;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.List;
import java.util.Map;

/** Saved with this world only. The placement ID is never exposed to the dashboard. */
final class StockArchive extends SavedData {
    private static final Codec<Location> AT = RecordCodecBuilder.create(i -> i.group(
            Codec.string(1, 128).fieldOf("dimension").forGetter(Location::dimension),
            Codec.INT.fieldOf("x").forGetter(Location::x),
            Codec.INT.fieldOf("y").forGetter(Location::y),
            Codec.INT.fieldOf("z").forGetter(Location::z)
    ).apply(i, Location::new));
    private static final Codec<Map<String,Integer>> COUNTS =
            Codec.unboundedMap(Codec.string(1, 128), Codec.intRange(1, 27 * 99))
                    .validate(m -> m.size() <= 27 ? DataResult.success(m) : DataResult.error(() -> "Too many slots"));
    private static final Codec<Entry> RECORD = RecordCodecBuilder.create(i -> i.group(
            AT.fieldOf("location").forGetter(Entry::at),
            Codec.STRING.validate(s -> s.equals("chest") || s.equals("barrel") ? DataResult.success(s)
                    : DataResult.error(() -> "Unknown type of stock container")).fieldOf("kind").forGetter(Entry::kind),
            Codec.LONG.fieldOf("placement").forGetter(Entry::placement),
            Codec.LONG.fieldOf("revision").forGetter(Entry::revision),
            Codec.LONG.fieldOf("observedAt").forGetter(Entry::observedAt),
            Codec.BOOL.fieldOf("opened").forGetter(Entry::opened),
            COUNTS.fieldOf("items").forGetter(Entry::items),
            COUNTS.fieldOf("credited").forGetter(Entry::credited),
            COUNTS.optionalFieldOf("reserved", Map.of()).forGetter(Entry::reserved),
            Codec.string(0, StorageLedger.NAME).optionalFieldOf("home", "").forGetter(Entry::home)
    ).apply(i, Entry::new));
    /** A box in a house that somebody else uses. */
    record Left(Location at, String home) {}
    private static final Codec<Left> LEFT = RecordCodecBuilder.create(i -> i.group(
            AT.fieldOf("location").forGetter(Left::at),
            Codec.string(1, StorageLedger.NAME).fieldOf("home").forGetter(Left::home)
    ).apply(i, Left::new));
    private static final Codec<StockArchive> CODEC = RecordCodecBuilder.create(i -> i.group(
            RECORD.listOf(0, StorageLedger.LIMIT).fieldOf("boxes").forGetter(archive -> archive.ledger.entries()),
            Codec.string(1, 128).listOf(0, StorageLedger.BUILDINGS).optionalFieldOf("surveyed", List.of())
                    .forGetter(archive -> List.copyOf(archive.ledger.surveyed())),
            LEFT.listOf(0, StorageLedger.BUILDINGS).optionalFieldOf("left", List.of()).forGetter(archive ->
                    archive.ledger.left().entrySet().stream().map(e -> new Left(e.getKey(), e.getValue())).toList())
    ).apply(i, StockArchive::new));
    static final SavedDataType<StockArchive> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus", "stock"), () -> new StockArchive(List.of(), List.of(), List.of()),
            CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    final StorageLedger ledger;
    StockArchive(List<Entry> entries, List<String> surveyed, List<Left> left) {
        ledger = new StorageLedger(entries, this::setDirty);
        surveyed.forEach(ledger::surveyed);
        left.forEach(box -> ledger.leave(box.at(), box.home()));
        setDirty(false);
    }

    static StorageLedger of(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE).ledger;
    }
}
