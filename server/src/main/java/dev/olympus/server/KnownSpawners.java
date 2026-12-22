package dev.olympus.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Spawners a crew member actually saw via {@link FieldOfView} or {@link SpawnerSight} outside
 * protected areas. For ordinary spawners the mob is the one vanilla shows
 * spinning inside the cage, read from the same data the game sends to clients. Saved with this world only.
 */
final class KnownSpawners extends SavedData {
    static final int LIMIT = 64;
    /** A fresh sighting of a known spawner only refreshes it after a minute. */
    private static final long REFRESH = 1200;

    record Sighting(String dimension, int x, int y, int z, String mob, String witness, long tick) {
        Sighting {
            if (dimension == null || !dimension.matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,64}") || mob == null
                    || !mob.matches("[a-z0-9_]{1,48}") || witness == null || !witness.matches("[A-Za-z0-9_.]{1,20}")
                    || Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || y < -64 || y > 319)
                throw new IllegalArgumentException("Invalid spawner sighting");
        }

        BlockPos pos() { return new BlockPos(x, y, z); }
    }

    private static final Codec<Sighting> RECORD = RecordCodecBuilder.create(i -> i.group(
            Codec.string(1, 129).fieldOf("dimension").forGetter(Sighting::dimension),
            Codec.INT.fieldOf("x").forGetter(Sighting::x),
            Codec.INT.fieldOf("y").forGetter(Sighting::y),
            Codec.INT.fieldOf("z").forGetter(Sighting::z),
            Codec.string(1, 48).fieldOf("mob").forGetter(Sighting::mob),
            Codec.string(1, 20).fieldOf("witness").forGetter(Sighting::witness),
            Codec.LONG.fieldOf("tick").forGetter(Sighting::tick)
    ).apply(i, Sighting::new));
    private static final Codec<KnownSpawners> CODEC = RECORD.listOf(0, LIMIT)
            .validate(list -> list.stream().map(s -> s.dimension() + s.pos()).distinct().count() == list.size()
                    ? DataResult.success(list) : DataResult.error(() -> "Duplicate spawner"))
            .fieldOf("spawners").xmap(KnownSpawners::new, known -> List.copyOf(known.sightings)).codec();
    static final SavedDataType<KnownSpawners> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("olympus", "spawners"), () -> new KnownSpawners(List.of()),
            CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final List<Sighting> sightings;

    private KnownSpawners(List<Sighting> sightings) { this.sightings = new ArrayList<>(sightings); }

    static KnownSpawners of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** At most one previously reported spot per observer per tick. */
    Sighting revisit(int turn) {
        return sightings.isEmpty() ? null : sightings.get(Math.floorMod(turn, sightings.size()));
    }

    static boolean cage(BlockState state) {
        return state.is(Blocks.SPAWNER) || state.is(Blocks.TRIAL_SPAWNER);
    }

    /**
     * Server thread only. The caller has already established a real line of sight to this block.
     * A spawner is recorded. Anything else seen where a spawner was recorded forgets it.
     */
    static void seen(ServerPlayer witness, BlockPos pos, BlockState state) {
        if (!SpawnerSight.nearby(witness.position(), pos) || witness.isSleeping()) return;
        var level = witness.level();
        var known = of(level.getServer());
        var dimension = level.dimension().identifier().toString();
        if (!cage(state)) {
            if (!known.sightings.isEmpty() && known.at(dimension, pos) != null) known.forget(dimension, pos);
            return;
        }
        long now = level.getGameTime();
        var previous = known.at(dimension, pos);
        if (previous != null && now - previous.tick() < REFRESH) return;
        var name = witness.getScoreboardName();
        var mob = state.is(Blocks.TRIAL_SPAWNER) ? "trial" : mob(level, pos);
        var sighting = new Sighting(dimension, pos.getX(), pos.getY(), pos.getZ(), mob,
                name.startsWith("AI.") ? name.substring(3) : name, now);
        known.record(sighting);
        if (previous == null)
            Olympus.LOG.info("event=spawner_sighted mob={} pos={} witness={}", sighting.mob(), pos.toShortString(), sighting.witness());
    }

    /** The displayed mob, from the client update tag. Unknown when the cage is empty. */
    static String mob(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof SpawnerBlockEntity spawner)) return "unknown";
        var id = spawner.getUpdateTag(level.registryAccess()).getCompoundOrEmpty("SpawnData")
                .getCompoundOrEmpty("entity").getStringOr("id", "");
        return id.matches("minecraft:[a-z0-9_]{1,48}") ? id.substring("minecraft:".length()) : "unknown";
    }

    void record(Sighting sighting) {
        sightings.removeIf(s -> s.dimension().equals(sighting.dimension()) && s.pos().equals(sighting.pos()));
        sightings.add(sighting);
        while (sightings.size() > LIMIT) sightings.removeFirst();
        setDirty();
    }

    /** Forget a spawner the crew later saw broken. */
    void forget(String dimension, BlockPos pos) {
        if (sightings.removeIf(s -> s.dimension().equals(dimension) && s.pos().equals(pos))) setDirty();
    }

    Sighting at(String dimension, BlockPos pos) {
        for (var s : sightings) if (s.dimension().equals(dimension) && s.pos().equals(pos)) return s;
        return null;
    }

    /** Most recent first. */
    List<Sighting> all() {
        var list = new ArrayList<>(sightings);
        list.sort(Comparator.comparingLong(Sighting::tick).reversed());
        return List.copyOf(list);
    }

    Sighting latest(String dimension, String mob) {
        for (var s : all()) if (s.dimension().equals(dimension) && s.mob().equals(mob)) return s;
        return null;
    }
}
