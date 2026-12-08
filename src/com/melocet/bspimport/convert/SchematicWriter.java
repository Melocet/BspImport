package com.melocet.bspimport.convert;

import org.bukkit.block.data.BlockData;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Writes a grid as a Sponge schematic, version 3 (.schem): the format WorldEdit and FastAsyncWorldEdit
 * load with //schem load. The schematic's origin is the middle of its floor, so //paste puts the map
 * centered on you, the same way /bsp import builds it.
 */
public final class SchematicWriter {

    private static final byte END = 0, SHORT = 2, INT = 3, LONG = 4, BYTE_ARRAY = 7, STRING = 8, COMPOUND = 10, INT_ARRAY = 11;
    private static final String AIR = "minecraft:air";

    private SchematicWriter() {}

    /** How many cells hold a block. */
    public static int write(Path file, String name, VoxelGrid g, BlockChooser chooser, int dataVersion) throws IOException {
        Map<String, Integer> palette = new LinkedHashMap<>();
        palette.put(AIR, 0);
        ByteArrayOutputStream data = new ByteArrayOutputStream(g.kind.length + 1024);
        int blocks = 0;
        // Sponge order: x fastest, then z, then y, which is the grid's own order.
        for (int i = 0; i < g.kind.length; i++) {
            BlockData bd = g.kind[i] == VoxelGrid.AIR ? null : chooser.at(i);
            String state = bd == null ? AIR : bd.getAsString();
            if (bd != null) blocks++;
            Integer id = palette.get(state);
            if (id == null) {
                id = palette.size();
                palette.put(state, id);
            }
            varint(data, id);
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))) {
            out.writeByte(COMPOUND);
            out.writeShort(0); // root name ""
            begin(out, COMPOUND, "Schematic");
            begin(out, INT, "Version");
            out.writeInt(3);
            begin(out, INT, "DataVersion");
            out.writeInt(dataVersion);
            begin(out, COMPOUND, "Metadata");
            begin(out, STRING, "Name");
            utf(out, name);
            begin(out, STRING, "Author");
            utf(out, "BspImport");
            begin(out, LONG, "Date");
            out.writeLong(System.currentTimeMillis());
            out.writeByte(END);
            begin(out, SHORT, "Width");
            out.writeShort(g.nx);
            begin(out, SHORT, "Height");
            out.writeShort(g.ny);
            begin(out, SHORT, "Length");
            out.writeShort(g.nz);
            begin(out, INT_ARRAY, "Offset");
            out.writeInt(3);
            out.writeInt(-(g.nx / 2));
            out.writeInt(0);
            out.writeInt(-(g.nz / 2));
            begin(out, COMPOUND, "Blocks");
            begin(out, COMPOUND, "Palette");
            for (Map.Entry<String, Integer> e : palette.entrySet()) {
                begin(out, INT, e.getKey());
                out.writeInt(e.getValue());
            }
            out.writeByte(END);
            begin(out, BYTE_ARRAY, "Data");
            out.writeInt(data.size());
            data.writeTo(out);
            out.writeByte(END); // Blocks
            out.writeByte(END); // Schematic
            out.writeByte(END); // root
        }
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return blocks;
    }

    private static void begin(DataOutputStream out, byte type, String name) throws IOException {
        out.writeByte(type);
        utf(out, name);
    }

    /** NBT strings: an unsigned short length, then modified UTF-8 (plain UTF-8 for these names). */
    private static void utf(DataOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeShort(b.length);
        out.write(b);
    }

    private static void varint(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }
}
