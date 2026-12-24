package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Receipts of what the crew finishes outside its houses: paths, bridges, town walls, street lights, porches and balconies. */
final class WorksArchive implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("olympus");
    static final int SITES = 1024, CELLS = 256;
    private static final long MAX_BYTES = 8 << 20;

    /** cells holds two numbers a block: its place in the box and its state in the palette. */
    record Site(String name, int x, int y, int z, int width, int height, int length, List<String> palette, List<Integer> cells) {
        Site {
            if (name == null || name.isBlank() || name.length() > 64 || width < 1 || height < 1 || length < 1 || width > 64 || height > 64
                    || length > 64 || cells.isEmpty() || cells.size() % 2 != 0 || cells.size() > 2 * CELLS || palette.size() > CELLS)
                throw new IllegalArgumentException("Invalid works receipt");
            palette = List.copyOf(palette);
            cells = List.copyOf(cells);
        }

        String id() { return "works:" + x + "," + y + "," + z + ":" + width + "x" + height + "x" + length; }
        BlockPos corner() { return new BlockPos(x, y, z); }

        BuildingCells read() {
            var states = palette.stream().map(BuildingCells::parse).toList();
            var found = new HashMap<Integer, BlockState>();
            // A block of another game version is left out, not guessed.
            for (int i = 0; i < cells.size(); i += 2) if (states.get(cells.get(i + 1)) != null) found.put(cells.get(i), states.get(cells.get(i + 1)));
            return BuildingCells.of(width, height, length, found, true);
        }
    }

    private record Snapshot(int version, List<Site> sites) {
        Snapshot {
            if (version != 1 || sites.size() > SITES) throw new IllegalArgumentException("Unknown works receipts");
            sites = List.copyOf(sites);
        }
    }

    private final LiveSnapshotWriter<Snapshot> writer;
    private Snapshot snapshot = new Snapshot(1, List.of());
    private boolean saved;

    WorksArchive(Path file) {
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            saved = true;
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES) throw new IOException("Unexpected file");
                snapshot = java.util.Objects.requireNonNull(new GsonBuilder().setStrictness(Strictness.STRICT).create()
                        .fromJson(Files.readString(file), Snapshot.class));
                for (var site : snapshot.sites) site.read();
            } catch (IOException | RuntimeException failure) {
                LOG.warn("event=works_unreadable type={}", failure.getClass().getSimpleName());
                snapshot = new Snapshot(1, List.of());
                try {
                    Files.move(file, file.resolveSibling(file.getFileName() + ".unreadable"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException stuck) {
                    LOG.warn("event=works_unmovable type={}", stuck.getClass().getSimpleName());
                }
            }
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    /** The same list until something is finished. */
    List<Site> sites() { return snapshot.sites; }

    /** A crew has just finished these blocks. The same works at the same place replace their older receipt, the oldest give way. */
    void record(String name, Map<BlockPos, BlockState> blocks) {
        if (blocks.isEmpty() || blocks.size() > CELLS) return;
        var box = net.minecraft.world.level.levelgen.structure.BoundingBox.encapsulatingPositions(blocks.keySet()).orElseThrow();
        var palette = new LinkedHashMap<String, Integer>();
        var cells = new ArrayList<Integer>();
        blocks.forEach((pos, state) -> {
            cells.add(((pos.getY() - box.minY()) * box.getZSpan() + pos.getZ() - box.minZ()) * box.getXSpan() + pos.getX() - box.minX());
            cells.add(palette.computeIfAbsent(BlockStateParser.serialize(state), text -> palette.size()));
        });
        var next = new Site(name, box.minX(), box.minY(), box.minZ(), box.getXSpan(), box.getYSpan(), box.getZSpan(), List.copyOf(palette.keySet()), cells);
        var sites = new ArrayList<Site>();
        for (var site : snapshot.sites) if (!site.id().equals(next.id())) sites.add(site);
        sites.add(next);
        if (sites.size() > SITES) sites.removeFirst();
        snapshot = new Snapshot(1, sites);
        saved = true;
        writer.publish(snapshot);
    }

    /** A world without any keeps no file. */
    @Override public void close() {
        if (saved) writer.finish(snapshot);
        else writer.discard();
    }
}
