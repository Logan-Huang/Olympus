import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.StringReader;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.VarInt;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Standalone test. Uses the local dedicated server's own NBT and registry code without starting a world. */
final class VerifyStudio {
    private static final Set<String> STATES = new HashSet<>();
    private static int version;
    private static final Map<String, Integer> UNSUPPORTED = new HashMap<>();

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var packs = List.of(ServerPacksSource.createVanillaPackSource().fullResources());
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, packs)) {
            for (var tags : TagLoader.loadTagsForExistingRegistries(resources, registries)) tags.apply();
        }
        check(Blocks.GRASS_BLOCK.defaultBlockState().is(BlockTags.SUPPORTS_VEGETATION), "Missing vanilla tags");
        version = SharedConstants.getCurrentVersion().dataVersion().version();
        int count = 0, blocks = 0;
        try (var files = Files.newDirectoryStream(Path.of("."), "*.schem")) {
            for (var file : files) {
                try {
                    blocks += verify(file);
                    count++;
                } catch (Exception | AssertionError failure) {
                    throw new AssertionError("In " + file, failure);
                }
            }
        }
        check(count > 0, "No schematic files");
        check(UNSUPPORTED.isEmpty(), "Unsupported blocks: " + UNSUPPORTED);
        System.out.printf("Verified files=%d blocks=%d states=%d DataVersion=%d%n", count, blocks, STATES.size(), version);
    }

    private static int verify(Path file) throws Exception {
        var root = NbtIo.readCompressed(file, NbtAccounter.create(8 * 1024 * 1024));
        var schema = root.getCompound("Schematic").orElseThrow();
        check(schema.getInt("Version").orElseThrow() == 3, "Wrong Sponge format");
        check(schema.getInt("DataVersion").orElseThrow() == version, "Wrong Minecraft data version");
        int w = schema.getShort("Width").orElseThrow();
        int h = schema.getShort("Height").orElseThrow();
        int d = schema.getShort("Length").orElseThrow();
        check(w > 0 && h > 0 && d > 0 && (long) w * h * d <= 1_048_576, "Invalid dimensions");
        check(Arrays.equals(schema.getIntArray("Offset").orElseThrow(), new int[3]), "Unexpected offset");
        var blocks = schema.getCompound("Blocks").orElseThrow();
        var table = blocks.getCompound("Palette").orElseThrow();
        String[] palette = new String[table.keySet().size()];
        BlockState[] states = new BlockState[palette.length];
        for (String state : table.keySet()) {
            int index = table.getInt(state).orElseThrow();
            check(index >= 0 && index < palette.length && palette[index] == null, "Invalid palette index");
            var reader = new StringReader(state);
            var parsed = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, reader, false);
            check(!reader.canRead() && parsed.nbt() == null && state.startsWith("minecraft:"), "Invalid state " + state);
            palette[index] = state;
            states[index] = parsed.blockState();
            STATES.add(state);
        }
        check("minecraft:air".equals(palette[0]), "Air missing at index 0");
        var original = Path.of(file.toString().replace(".schem", ".json"));
        int count = 0;
        boolean[] solid = new boolean[w * h * d];
        BlockState[] cells = new BlockState[solid.length];
        var buffer = Unpooled.wrappedBuffer(blocks.getByteArray("Data").orElseThrow());
        String[][][] expected = null;
        if (Files.isRegularFile(original)) {
            var source = JsonParser.parseString(Files.readString(original)).getAsJsonObject();
            check(number(source, "width") == w && number(source, "height") == h && number(source, "depth") == d,
                    "Axes swapped");
            var name = schema.getCompound("Metadata").orElseThrow().getString("Name").orElseThrow();
            check(name.equals(source.get("name").getAsString()), "Incorrect name");
            expected = new String[w][h][d];
            for (var value : source.getAsJsonArray("blocks")) {
                var b = value.getAsJsonObject();
                expected[number(b, "x")][number(b, "y")][number(b, "z")] = "minecraft:" + b.get("state").getAsString();
            }
        }
        try {
            for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int id = VarInt.read(buffer);
                check(id >= 0 && id < palette.length, "Unknown palette entry");
                cells[x + w * (z + d * y)] = states[id];
                if (id != 0) {
                    count++;
                    solid[x + w * (z + d * y)] = true;
                }
                if (expected != null) {
                    String wanted = expected[x][y][z];
                    if (!(wanted == null ? id == 0 : wanted.equals(palette[id]))) {
                        throw new AssertionError("Block mismatch at " + x + "," + y + "," + z);
                    }
                }
            }
            check(!buffer.isReadable() && count > 0, "Wrong data length or empty build");
        } finally {
            buffer.release();
        }
        check(connected(solid, w, d) == count, "Detached volume in exported design");
        verifySupport(file, cells, w, h, d);
        if (expected == null) {
            System.out.printf("%s width=%d height=%d length=%d blocks=%d palette=%d%n",
                    file, w, h, d, count, palette.length);
        }
        return count;
    }

    /** Read-only snapshot. The foundation sits on solid ground. Unmodeled queries fail explicitly. */
    private record Snapshot(BlockState[] cells, int w, int h, int d) {
        BlockState get(BlockPos pos) {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            if (y < 0) return Blocks.STONE.defaultBlockState();
            if (x < 0 || x >= w || y >= h || z < 0 || z >= d) return Blocks.AIR.defaultBlockState();
            return cells[x + w * (z + d * y)];
        }

        LevelReader reader() {
            return (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                    new Class<?>[]{LevelReader.class}, (instance, method, args) -> switch (method.getName()) {
                        case "getBlockState" -> get((BlockPos) args[0]);
                        case "getFluidState" -> get((BlockPos) args[0]).getFluidState();
                        case "isEmptyBlock" -> get((BlockPos) args[0]).isAir();
                        default -> throw new UnsupportedOperationException(method.toString());
                    });
        }
    }

    private static void verifySupport(Path file, BlockState[] cells, int w, int h, int d) {
        var level = new Snapshot(cells, w, h, d).reader();
        for (int i = 0; i < cells.length; i++) {
            var state = cells[i];
            if (state.isAir()) continue;
            var pos = new BlockPos(i % w, i / (w * d), i / w % d);
            boolean ok = state.canSurvive(level, pos);
            if (state.getBlock() instanceof FallingBlock) {
                ok &= !FallingBlock.isFree(level.getBlockState(pos.below()));
            } else if (state.getBlock() instanceof AbstractBedBlock) {
                var other = pos.relative(AbstractBedBlock.getConnectedDirection(state));
                ok &= level.getBlockState(other) == state.cycle(AbstractBedBlock.PART);
            } else if (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof DoublePlantBlock) {
                var half = state.getBlock() instanceof DoorBlock ? DoorBlock.HALF : DoublePlantBlock.HALF;
                var other = state.getValue(half) == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
                ok &= level.getBlockState(other) == state.cycle(half);
            }
            if (!ok) {
                int occurrences = UNSUPPORTED.merge(state.getBlock().toString(), 1, Integer::sum);
                if (occurrences <= 20 || file.getFileName().toString().startsWith("sample-") && occurrences <= 2000) {
                    System.err.printf("%s unsupported %s %s below=%s above=%s south=%s%n",
                            file, pos.toShortString(), state, level.getBlockState(pos.below()),
                            level.getBlockState(pos.above()), level.getBlockState(pos.south()));
                }
            }
        }
    }

    /** Visit only face neighbors, starting at the lowest layer. Never wrap between rows. */
    private static int connected(boolean[] solid, int width, int depth) {
        int plane = width * depth;
        int first = 0;
        while (first < plane && !solid[first]) ++first;
        if (first == plane) return 0;
        int[] queue = new int[solid.length];
        int[] directions = {-1, 1, -width, width, -plane, plane};
        int head = 0, tail = 0;
        queue[tail++] = first;
        solid[first] = false;
        while (head < tail) {
            int at = queue[head++];
            int x = at % width, z = at / width % depth;
            for (int i = 0; i < directions.length; i++) {
                if (i == 0 && x == 0 || i == 1 && x == width - 1
                        || i == 2 && z == 0 || i == 3 && z == depth - 1) continue;
                int next = at + directions[i];
                if (next < 0 || next >= solid.length || !solid[next]) continue;
                solid[next] = false;
                queue[tail++] = next;
            }
        }
        return tail;
    }

    private static int number(JsonObject object, String key) { return object.get(key).getAsInt(); }
    private static void check(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }
}
