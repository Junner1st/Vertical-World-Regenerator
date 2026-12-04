package dev.junner.vwr.merge;

import dev.junner.vwr.plan.ChunkSelection;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

/** Performs region writes only after the owner server has released its world lock. */
public final class OfflineMerger {
    private OfflineMerger() {}

    public static int merge(Path originalRegion, Path generatedRegion, Path backup, Collection<ChunkSelection> selected,
                            int minY, int maxY) throws IOException {
        if (minY > maxY || Files.exists(backup)) throw new IOException("Invalid height range or backup already exists");
        Files.createDirectories(backup);
        Set<String> regions = new TreeSet<>();
        for (ChunkSelection chunk : selected) regions.add(regionName(chunk));
        for (String name : regions) {
            Path original = originalRegion.resolve(name);
            Path generated = generatedRegion.resolve(name);
            if (!Files.isRegularFile(original) || !Files.isRegularFile(generated)) {
                throw new IOException("Missing original or generated region: " + name);
            }
            Files.copy(original, backup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
        }
        // Oversized chunks may use external .mcc files, so preserve them too.
        for (ChunkSelection chunk : selected) {
            String name = "c." + chunk.x() + "." + chunk.z() + ".mcc";
            Path original = originalRegion.resolve(name);
            if (Files.isRegularFile(original)) Files.copy(original, backup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
        }
        int completed = 0;
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "chunk");
        try {
            for (String name : regions) {
                try (RegionFile original = new RegionFile(info, originalRegion.resolve(name), originalRegion, true);
                     RegionFile generated = new RegionFile(info, generatedRegion.resolve(name), generatedRegion, false)) {
                    for (ChunkSelection selectedChunk : selected) {
                        if (!regionName(selectedChunk).equals(name)) continue;
                        ChunkPos pos = new ChunkPos(selectedChunk.x(), selectedChunk.z());
                        CompoundTag oldTag = read(original, pos);
                        CompoundTag newTag = read(generated, pos);
                        if (oldTag == null || newTag == null) throw new IOException("Missing selected chunk " + pos);
                        CompoundTag merged = ChunkNbtMerger.merge(oldTag, newTag, minY, maxY);
                        try (DataOutputStream output = original.getChunkDataOutputStream(pos)) {
                            NbtIo.write(merged, output);
                        }
                        if (!merged.equals(read(original, pos))) throw new IOException("Read-back verification failed for " + pos);
                        completed++;
                    }
                    original.flush();
                }
            }
            return completed;
        } catch (IOException | RuntimeException failure) {
            restore(originalRegion, backup);
            throw failure;
        }
    }

    public static void restore(Path regionDirectory, Path backup) throws IOException {
        if (!Files.isDirectory(backup)) throw new IOException("Backup does not exist: " + backup);
        try (var files = Files.list(backup)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Files.copy(file, regionDirectory.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static CompoundTag read(RegionFile region, ChunkPos pos) throws IOException {
        try (DataInputStream input = region.getChunkDataInputStream(pos)) {
            return input == null ? null : NbtIo.read(input, NbtAccounter.create(64L * 1024 * 1024));
        }
    }

    private static String regionName(ChunkSelection chunk) {
        return "r." + Math.floorDiv(chunk.x(), 32) + "." + Math.floorDiv(chunk.z(), 32) + ".mca";
    }
}
