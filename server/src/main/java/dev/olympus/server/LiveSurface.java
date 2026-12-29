package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.IntStream;

/** Tracked surface chart. Supports tree bearings and anonymous surroundings for a site review. */
final class LiveSurface {
    final GroveChart groves = new GroveChart();
    /** Which trees the crew has seen, for the crowns that lie under snow. */
    KnownWoods woods = new KnownWoods();
    private static final List<Integer> COLORS = IntStream.range(0, 64)
            .map(i -> MapColor.byId(i).col & 0xffffff).boxed().toList();
    private static final List<Offset> OFFSETS = offsets();
    private final LinkedHashMap<Long, Entry> tiles = new LinkedHashMap<>();
    private final SurfaceArchive archive;
    private final DiscoveryArchive learned;
    private boolean changed;
    private int lastSave;
    private int cursor;

    record Tile(int x, int z, String pixels) {}
    record Surface(List<Integer> colors, List<Tile> tiles, List<String> materials, StudioPalette.Choices choices) {
        Surface(List<Integer> colors, List<Tile> tiles) { this(colors, tiles, null, null); }
    }
    private record Entry(int tick, Tile tile) {}
    private record Offset(int x, int z) {
        int distance() { return x * x + z * z; }
    }

    LiveSurface(Path root) {
        archive = new SurfaceArchive(root);
        for (var tile : archive.restore()) {
            tiles.put(ChunkPos.pack(tile.x, tile.z), new Entry(-240, tile));
            groves.restore(tile);
        }
        learned = new DiscoveryArchive(root, archive.palette);
    }

    List<String> surroundings(int centerX, int centerZ) {
        return SurveyGrid.sample(centerX, centerZ, (cx, cz) -> {
            var entry = tiles.get(ChunkPos.pack(cx, cz));
            return entry == null ? null : entry.tile.pixels;
        });
    }

    StudioPalette palette() { return archive.palette; }
    Discoveries discoveries() { return learned.discoveries; }

    /** Use only existing surface tiles. Decode each tile at most once per requested plan. */
    DistrictLayout.Chart districtChart() { return districtChart((x, z, crown) -> DistrictLayout.UNKNOWN); }

    /** The same map, and under its crowns the ground that the crew has seen from below. */
    DistrictLayout.Chart districtChart(DistrictLayout.Under seen) {
        var decoded = new java.util.HashMap<Long, byte[]>();
        return new DistrictLayout.Chart() {
            @Override public int feet(int x, int z) {
                int value = at(x, z), height = value & 511, color = value >> 9;
                if (height == 0 || color == GroveChart.LOGS || color == GroveChart.LEAVES) return DistrictLayout.UNKNOWN;
                if (color == 4) return DistrictLayout.HAZARD;
                return color == 12 ? DistrictLayout.WATER : height - 64;
            }

            @Override public boolean rock(int x, int z) { return at(x, z) >> 9 == MapColor.STONE.id; }

            @Override public int under(int x, int z) {
                int value = at(x, z), color = value >> 9;
                return color == GroveChart.LOGS || color == GroveChart.LEAVES ? seen.feet(x, z, (value & 511) - 65) : DistrictLayout.UNKNOWN;
            }

            /** The tile read last. The next column is nearly always on the same one. */
            private long last;
            private byte[] pixels;

            /** Colour and height of a column, zero where nobody has been. */
            private int at(int x, int z) {
                long key = ChunkPos.pack(x >> 4, z >> 4);
                if (pixels == null || key != last) {
                    var entry = tiles.get(key);
                    if (entry == null) return 0;
                    pixels = decoded.computeIfAbsent(key, k -> Base64.getDecoder().decode(entry.tile.pixels));
                    last = key;
                }
                int i = ((z & 15) * 16 + (x & 15)) * 2;
                return ((pixels[i] & 255) << 8) | (pixels[i + 1] & 255);
            }
        };
    }

    Surface snapshot(int tick, boolean shutdown) {
        changed |= palette().takeChange();
        var surface = new Surface(COLORS, tiles.values().stream().map(Entry::tile).toList(), palette().blocks(), palette().choices());
        if (shutdown) learned.close();
        else learned.flush();
        if (shutdown || changed && tick - lastSave >= 600) {
            archive.save(surface.tiles, shutdown);
            lastSave = tick;
            changed = false;
        }
        return surface;
    }

    void sample(ServerLevel level, EntityPlayerMPFake[] roster, int tick, int budget) {
        var players = level.players();
        if (players.isEmpty()) return;
        var chunks = level.getChunkSource().chunkMap;
        int count = players.size() * OFFSETS.size();
        for (int tries = 0; tries < Math.min(count, 48) && budget > 0; ++tries) {
            if (cursor >= count) cursor = 0;
            var player = players.get(cursor % players.size());
            var offset = OFFSETS.get(cursor++ / players.size());
            if (!player.isAlive() || player.isSpectator() || player.isCreative() || player.isSleeping() || player.isRemoved()) continue;
            int x = (player.getBlockX() >> 4) + offset.x, z = (player.getBlockZ() >> 4) + offset.z;
            long key = ChunkPos.pack(x, z);
            var previous = tiles.get(key);
            if (previous != null && tick - previous.tick < (offset.distance() <= 2 ? 60 : 240)) continue;
            // Humans must have received the chunk. Carpet has no client to acknowledge
            // packets. For our own agents use the server's actual active tracking view.
            // getChunkToSend only looks up ready holders; never request or generate a chunk.
            if (player instanceof EntityPlayerMPFake fake) {
                if (!fake.getChunkTrackingView().contains(x, z) || !Arrays.asList(roster).contains(fake)) continue;
            } else if (!chunks.isChunkTracked(player, x, z)) continue;
            var chunk = chunks.getChunkToSend(key);
            if (chunk == null || !chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)
                    || !level.getWorldBorder().isWithinBounds(chunk.getPos())) continue;
            budget--;
            var pixels = capture(chunk, x, z, player);
            var tile = new Tile(x, z, Base64.getEncoder().withoutPadding().encodeToString(pixels));
            if (previous == null || !previous.tile.equals(tile)) {
                changed = true;
                groves.update(x, z, pixels);
            }
            tiles.putLast(key, new Entry(tick, tile));
            if (tiles.size() > SurfaceArchive.CAPACITY) {
                var removed = tiles.pollFirstEntry().getValue().tile;
                groves.forget(removed.x, removed.z);
            }
        }
    }

    private byte[] capture(LevelChunk chunk, int x, int z, net.minecraft.server.level.ServerPlayer viewer) {
        var pos = new BlockPos.MutableBlockPos();
        var seen = new java.util.HashSet<net.minecraft.world.level.block.Block>();
        var pixels = new byte[512];
        for (int i = 0; i < 256; ++i) {
            int dx = i & 15, dz = i >> 4;
            // The client receives WORLD_SURFACE. Inspect exactly one exposed block,
            // even for glass, foliage or water. Never search underneath it.
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, dx, dz);
            if (y < chunk.getMinY() || y < -64 || y > 446) continue;
            pos.set(x * 16 + dx, y, z * 16 + dz);
            var state = chunk.getBlockState(pos);
            if (seen.add(state.getBlock())) {
                var id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
                if (id.getNamespace().equals("minecraft")) discoveries().seen(id.getPath(), () -> FieldOfView.witness(viewer, pos));
            }
            // Snow on a crown is a crown. In the world of seed 4 551 of 580 columns with leaves were ground on this chart, and the crew knew of no wood.
            boolean crown = state.is(BlockTags.LEAVES) || state.is(net.minecraft.world.level.block.Blocks.SNOW) && woods.under(pos.getX(), y, pos.getZ());
            int color = crown ? GroveChart.LEAVES : state.is(BlockTags.LOGS) ? GroveChart.LOGS
                    : state.getMapColor(chunk, pos).id;
            // WORLD_SURFACE includes blades and flower heads. Estimate their ground from the
            // visible plant itself. Never inspect a covered cell, including below a tree.
            if (state.is(Blocks.SHORT_GRASS)
                    || state.is(Blocks.TALL_GRASS)
                    || state.is(Blocks.FERN)
                    || state.is(Blocks.LARGE_FERN)
                    || state.is(BlockTags.FLOWERS) && !state.is(BlockTags.LEAVES) && !state.is(Blocks.SPORE_BLOSSOM)) {
                var half = BlockStateProperties.DOUBLE_BLOCK_HALF;
                y -= state.hasProperty(half) && state.getValue(half) == DoubleBlockHalf.UPPER ? 2 : 1;
                if (y < -64) continue;
                color = MapColor.GRASS.id;
            }
            // Big endian. Seven bits of map colour, nine of height. Zero marks void.
            int value = (color << 9) | (y + 65);
            pixels[i * 2] = (byte) (value >>> 8);
            pixels[i * 2 + 1] = (byte) value;
        }
        return pixels;
    }

    private static List<Offset> offsets() {
        var result = new ArrayList<Offset>();
        for (int x = -4; x <= 4; ++x) for (int z = -4; z <= 4; ++z) result.add(new Offset(x, z));
        result.sort(Comparator.comparingInt(Offset::distance));
        return List.copyOf(result);
    }
}
