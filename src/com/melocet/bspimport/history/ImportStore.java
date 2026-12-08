package com.melocet.bspimport.history;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The imports still standing, kept across restarts in plugins/BspImport/history/: &lt;id&gt;.yml for
 * where each one is and what works in it, &lt;id&gt;.undo for the blocks to put back. Only the newest
 * imports keep their .undo (undo-history in config.yml); older ones stay, buttons and teleports
 * working, but can't be taken back out any more.
 */
public final class ImportStore {

    private static final int MAGIC = 0x42535055; // "BSPU"
    private static final int VERSION = 1;

    /** The blocks one import set, by grid index, and what stood there before when it wasn't air. */
    public record UndoData(BitSet placed, Map<Integer, String> previous) {}

    private final Path dir;
    private final Logger log;
    private final List<ImportRecord> records = new ArrayList<>();

    public ImportStore(Path dir, Logger log) {
        this.dir = dir;
        this.log = log;
    }

    public void load() {
        records.clear();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            log.warning("Couldn't create " + dir + ": " + e.getMessage());
            return;
        }
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".yml")).forEach(p -> {
                ImportRecord r = ImportRecord.fromYaml(YamlConfiguration.loadConfiguration(p.toFile()));
                if (r != null) records.add(r);
                else log.warning("Skipping damaged import record " + p.getFileName());
            });
        } catch (IOException e) {
            log.warning("Couldn't read " + dir + ": " + e.getMessage());
        }
        records.sort(Comparator.comparingLong(r -> r.time));
    }

    /** Oldest first. */
    public List<ImportRecord> all() {
        return List.copyOf(records);
    }

    public boolean undoable(ImportRecord r) {
        return Files.isRegularFile(dir.resolve(r.id + ".undo"));
    }

    public void save(ImportRecord r, BitSet placed, Map<Integer, String> previous, int keepUndo) throws IOException {
        Files.createDirectories(dir);
        r.toYaml().save(dir.resolve(r.id + ".yml").toFile());
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(dir.resolve(r.id + ".undo")))))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(r.nx);
            out.writeInt(r.ny);
            out.writeInt(r.nz);
            long[] words = placed.toLongArray();
            out.writeInt(words.length);
            for (long w : words) out.writeLong(w);
            out.writeInt(previous.size());
            for (Map.Entry<Integer, String> e : previous.entrySet()) {
                out.writeInt(e.getKey());
                out.writeUTF(e.getValue());
            }
        }
        records.removeIf(x -> x.id.equals(r.id));
        records.add(r);
        records.sort(Comparator.comparingLong(x -> x.time));
        prune(keepUndo);
    }

    /** Drops the .undo of all but the newest `keep` imports; their records stay. */
    private void prune(int keep) {
        List<ImportRecord> withUndo = new ArrayList<>();
        for (ImportRecord r : records) if (undoable(r)) withUndo.add(r);
        for (int i = 0; i < withUndo.size() - Math.max(1, keep); i++) {
            try {
                Files.deleteIfExists(dir.resolve(withUndo.get(i).id + ".undo"));
            } catch (IOException e) {
                log.warning("Couldn't delete an old undo file: " + e.getMessage());
            }
        }
    }

    public UndoData loadUndo(ImportRecord r) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(dir.resolve(r.id + ".undo")))))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("not a BspImport undo file");
            if (in.readInt() != r.nx || in.readInt() != r.ny || in.readInt() != r.nz) throw new IOException("undo file doesn't match its import");
            long[] words = new long[in.readInt()];
            for (int i = 0; i < words.length; i++) words[i] = in.readLong();
            int n = in.readInt();
            Map<Integer, String> previous = new HashMap<>(Math.max(16, n * 2));
            for (int i = 0; i < n; i++) previous.put(in.readInt(), in.readUTF());
            return new UndoData(BitSet.valueOf(words), previous);
        }
    }

    public void remove(ImportRecord r) {
        records.removeIf(x -> x.id.equals(r.id));
        try {
            Files.deleteIfExists(dir.resolve(r.id + ".yml"));
            Files.deleteIfExists(dir.resolve(r.id + ".undo"));
        } catch (IOException e) {
            log.warning("Couldn't delete the files of " + r.id + ": " + e.getMessage());
        }
    }
}
