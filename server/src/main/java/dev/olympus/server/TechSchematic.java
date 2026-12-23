package dev.olympus.server;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.zip.GZIPOutputStream;

/**
 * Sponge schematic version 3 for a {@link TechPlan}, in the shape {@code docs/IMPORTS.md} describes:
 * gzip, a dense palette and canonical VarInt indices, X fastest, then Z, then Y. Planned air is
 * {@code minecraft:air}. Unplanned cells are {@code minecraft:structure_void}, which the general
 * survival builder treats as "leave as it is". Flowing fluid is written as air so the builder clears
 * the cell and the poured source fills it. No block entities, so containers arrive empty.
 */
final class TechSchematic {
    /** world_version of the pinned 26.4 server, as in desktop/src/studio/schematic.ts. */
    static final int DATA_VERSION = 5136;
    static final String VOID = "minecraft:structure_void";

    private TechSchematic() {}

    /** A file name that satisfies the blueprint folder rules: [A-Za-z0-9][A-Za-z0-9_-]{0,47}.schem */
    static String fileName(TechPlan plan) {
        var base = plan.code().replace('/', '-').replace(',', '_');
        if (base.length() > 48 || !base.matches("[a-z0-9][a-z0-9_-]*")) {
            var kind = plan.code().substring(0, plan.code().indexOf('/'));
            base = kind + "-" + digest(plan.code()).substring(0, 12);
        }
        return base + ".schem";
    }

    static byte[] write(TechPlan plan) throws IOException {
        int w = plan.width(), h = plan.height(), l = plan.depth();
        var palette = new LinkedHashMap<String, Integer>();
        palette.put(VOID, 0);
        var grid = plan.grid();
        int[] cells = new int[w * h * l];
        for (int y = 0; y < h; y++) for (int z = 0; z < l; z++) for (int x = 0; x < w; x++) {
            int index = (y * l + z) * w + x;
            var state = grid.get((long) index);
            if (state != null && TechPlan.flowing(state)) state = "minecraft:air";
            cells[index] = state == null ? 0 : palette.computeIfAbsent(state, ignored -> palette.size());
        }
        return encode(w, h, l, plan.title(), plan.code(), palette, cells);
    }

    static byte[] encode(int w, int h, int l, String title, String code,
                         LinkedHashMap<String, Integer> palette, int[] cells) throws IOException {
        var data = new ByteArrayOutputStream(cells.length + 16);
        for (int value : cells) {
            while ((value & ~0x7f) != 0) {
                data.write((value & 0x7f) | 0x80);
                value >>>= 7;
            }
            data.write(value);
        }
        var raw = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(new GZIPOutputStream(raw))) {
            out.writeByte(10);
            out.writeUTF("");
            out.writeByte(10);
            out.writeUTF("Schematic");
            tag(out, 3, "Version"); out.writeInt(3);
            tag(out, 3, "DataVersion"); out.writeInt(DATA_VERSION);
            tag(out, 2, "Width"); out.writeShort(w);
            tag(out, 2, "Height"); out.writeShort(h);
            tag(out, 2, "Length"); out.writeShort(l);
            tag(out, 11, "Offset"); out.writeInt(3); out.writeInt(0); out.writeInt(0); out.writeInt(0);
            tag(out, 10, "Metadata");
            tag(out, 8, "Name"); out.writeUTF(title);
            tag(out, 8, "Olympus"); out.writeUTF(code);
            out.writeByte(0);
            tag(out, 10, "Blocks");
            tag(out, 10, "Palette");
            for (var entry : palette.entrySet()) {
                tag(out, 3, entry.getKey());
                out.writeInt(entry.getValue());
            }
            out.writeByte(0);
            var bytes = data.toByteArray();
            tag(out, 7, "Data");
            out.writeInt(bytes.length);
            out.write(bytes);
            tag(out, 9, "BlockEntities");
            out.writeByte(10);
            out.writeInt(0);
            out.writeByte(0);
            out.writeByte(0);
            out.writeByte(0);
        }
        return raw.toByteArray();
    }

    private static void tag(DataOutputStream out, int type, String name) throws IOException {
        out.writeByte(type);
        out.writeUTF(name);
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
