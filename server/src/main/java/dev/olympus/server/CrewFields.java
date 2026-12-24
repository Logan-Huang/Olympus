package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What building crews have left to time: wheat fields by their water, and copper blocks that weather by the middle of their
 * grid, and when it is worth looking at them again. Nobody cuts or takes away any other.
 */
final class CrewFields extends SavedData {
    static final String WHEAT = "wheat";
    static final int LIMIT = 32;
    /** How far a crew walks to a field of its own. */
    static final int NEAR = 96;

    record Field(int x, int y, int z, long ripe, String kind) {
        BlockPos at() { return new BlockPos(x, y, z); }
    }

    private static final Codec<Field> RECORD = RecordCodecBuilder.create(i -> i.group(
            Codec.intRange(-30_000_000, 30_000_000).fieldOf("x").forGetter(Field::x),
            Codec.intRange(-64, 319).fieldOf("y").forGetter(Field::y),
            Codec.intRange(-30_000_000, 30_000_000).fieldOf("z").forGetter(Field::z),
            Codec.LONG.fieldOf("ripe").forGetter(Field::ripe),
            Codec.STRING.validate(s -> s.equals(WHEAT) || CopperGrid.BASES.contains(s) ? DataResult.success(s) : DataResult.error(() -> "Unknown kind of field"))
                    .fieldOf("kind").forGetter(Field::kind)
    ).apply(i, Field::new));
    private static final Codec<CrewFields> CODEC = RECORD.listOf(0, LIMIT).fieldOf("fields")
            .xmap(CrewFields::new, all -> List.copyOf(all.fields)).codec();
    private static final SavedDataType<CrewFields> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus", "crew_fields"), () -> new CrewFields(List.of()),
            CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final List<Field> fields;

    private CrewFields(List<Field> fields) { this.fields = new ArrayList<>(fields); }

    static CrewFields of(MinecraftServer server) { return server.overworld().getDataStorage().computeIfAbsent(TYPE); }

    /** Nearest first. */
    List<Field> near(BlockPos at, String kind) {
        return fields.stream().filter(f -> f.kind().equals(kind) && f.at().distSqr(at) <= NEAR * NEAR)
                .sorted(Comparator.comparingDouble(f -> f.at().distSqr(at))).toList();
    }

    /** Laid out just now, or looked at. */
    void set(BlockPos at, String kind, long ripe) {
        fields.removeIf(f -> f.at().equals(at));
        if (fields.size() >= LIMIT) fields.removeFirst();
        fields.add(new Field(at.getX(), at.getY(), at.getZ(), ripe, kind));
        setDirty();
    }

    void remove(BlockPos at) { if (fields.removeIf(f -> f.at().equals(at))) setDirty(); }
}
