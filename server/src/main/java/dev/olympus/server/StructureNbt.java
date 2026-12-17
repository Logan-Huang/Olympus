package dev.olympus.server;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** The Java NBT subset needed for a small shelter. Validate lengths before allocating anything. */
final class StructureNbt {
    private static final int FILE_LIMIT = 128 * 1024;
    private static final int NBT_LIMIT = 512 * 1024;
    private static final int CELLS = Blueprint.MAX_SIDE * Blueprint.MAX_SIDE * 3;
    private final DataInputStream in;
    private int tagsLeft = 8192;

    record Root(String name, Compound data) {}
    private record Sequence(int type, List<Object> items) {}

    record Compound(Map<String, Object> fields) {
        void only(String... keys) throws IOException {
            require(Set.of(keys).containsAll(fields.keySet()), "Unsupported structure field");
        }

        boolean has(String key) { return fields.containsKey(key); }

        <T> T get(String key, Class<T> type) throws IOException {
            Object value = fields.get(key);
            require(type.isInstance(value), "Missing or mistyped structure field");
            return type.cast(value);
        }

        int integer(String key) throws IOException { return get(key, Integer.class); }
        Compound child(String key) throws IOException { return get(key, Compound.class); }

        List<Object> list(String key, int type) throws IOException {
            Sequence seq = get(key, Sequence.class);
            require(seq.type == type || seq.type == 0 && seq.items.isEmpty(), "Invalid list type");
            return seq.items;
        }

        void emptyLists(String... keys) throws IOException {
            for (String key : keys) {
                require(!has(key) || list(key, 10).isEmpty(), "Entities, block entities and ticks are forbidden");
            }
        }
    }

    static void require(boolean condition, String reason) throws IOException {
        if (!condition) throw new IOException(reason);
    }

    private StructureNbt(byte[] bytes, int length) {
        in = new DataInputStream(new ByteArrayInputStream(bytes, 0, length));
    }

    static Root read(Path file, boolean rawAllowed) throws IOException {
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS), "Expected a regular structure file");
        byte[] bytes;
        try (var source = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = source.readNBytes(FILE_LIMIT + 1);
        } catch (IOException e) {
            throw new IOException("Cannot read structure file");
        }
        require(bytes.length > 0 && bytes.length <= FILE_LIMIT, "Empty or oversized structure file");
        var reader = rawAllowed && bytes[0] == 10 ? new StructureNbt(bytes, bytes.length) : inflate(bytes);
        try {
            require(reader.in.readUnsignedByte() == 10, "Expected an NBT compound");
            String name = reader.string();
            var data = (Compound) reader.readTag(10, 0);
            require(reader.in.read() == -1, "Trailing NBT data");
            return new Root(name, data);
        } catch (java.io.EOFException | java.io.UTFDataFormatException malformed) {
            throw new IOException("Malformed or truncated NBT");
        }
    }

    // Enforce exactly one member. GZIPInputStream permits concatenated streams and trailing junk.
    private static StructureNbt inflate(byte[] bytes) throws IOException {
        require(bytes.length >= 18 && bytes[0] == 31 && bytes[1] == (byte) 139 && bytes[2] == 8
                && (bytes[3] == 0 || bytes[3] == 8), "Expected standard gzip data");
        int start = 10;
        if (bytes[3] == 8) {
            while (start < bytes.length - 8 && bytes[start] != 0) start++;
            require(start < bytes.length - 8 && start <= 265, "Invalid gzip name");
            start++;
        }
        try (var inflater = new Inflater(true)) {
            inflater.setInput(bytes, start, bytes.length - start);
            byte[] payload = new byte[NBT_LIMIT + 1];
            int size = 0;
            while (!inflater.finished()) {
                int n = inflater.inflate(payload, size, payload.length - size);
                size += n;
                require(n > 0 && size <= NBT_LIMIT, "Invalid or oversized compressed structure");
            }
            require(inflater.getRemaining() == 8, "Unexpected gzip trailer");
            var trailer = ByteBuffer.wrap(bytes, bytes.length - 8, 8).order(ByteOrder.LITTLE_ENDIAN);
            var crc = new CRC32();
            crc.update(payload, 0, size);
            require(trailer.getInt() == (int) crc.getValue() && trailer.getInt() == size, "Damaged gzip data");
            return new StructureNbt(payload, size);
        } catch (DataFormatException malformed) {
            throw new IOException("Invalid compressed structure");
        }
    }

    private String string() throws IOException {
        in.mark(2);
        require(in.readUnsignedShort() <= 1024, "Oversized NBT string");
        in.reset();
        return in.readUTF();
    }

    private int length(int max) throws IOException {
        int length = in.readInt();
        require(length >= 0 && length <= max, "Invalid NBT collection size");
        return length;
    }

    private Object readTag(int type, int depth) throws IOException {
        require(depth <= 8 && --tagsLeft >= 0, "Exceeded NBT complexity limit");
        return switch (type) {
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 7 -> {
                var bytes = new byte[length(CELLS * 2)];
                in.readFully(bytes);
                yield bytes;
            }
            case 8 -> string();
            case 9 -> {
                int element = in.readUnsignedByte();
                int count = length(CELLS);
                require(element == 3 || element == 10 || element == 0 && count == 0, "Unsupported list type");
                var values = new ArrayList<Object>(count);
                for (int i = 0; i < count; i++) values.add(readTag(element, depth + 1));
                yield new Sequence(element, values);
            }
            case 10 -> {
                var fields = new HashMap<String, Object>();
                for (int next; (next = in.readUnsignedByte()) != 0;) {
                    String key = string();
                    require(fields.size() < 256 && !fields.containsKey(key), "Oversized or duplicate NBT field");
                    fields.put(key, readTag(next, depth + 1));
                }
                yield new Compound(fields);
            }
            case 11 -> {
                require(length(3) == 3, "Expected a three-component offset");
                yield new int[] { in.readInt(), in.readInt(), in.readInt() };
            }
            case 12 -> {
                var words = new long[length((CELLS * 8 + 63) / 64)];
                for (int i = 0; i < words.length; i++) words[i] = in.readLong();
                yield words;
            }
            default -> throw new IOException("Unsupported NBT tag");
        };
    }
}
