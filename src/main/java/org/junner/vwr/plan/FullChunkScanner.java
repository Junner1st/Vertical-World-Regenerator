package org.junner.vwr.plan;

import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.ArrayList;
import java.util.TreeSet;
import java.util.function.IntConsumer;

/** Excludes partially generated ProtoChunks from migration selections. */
public final class FullChunkScanner {
    private FullChunkScanner() {}

    public static Set<ChunkSelection> scan(Path regionDirectory, Set<ChunkSelection> allocated) throws IOException {
        return scan(regionDirectory, allocated, ignored -> {});
    }

    public static Set<ChunkSelection> scan(Path regionDirectory, Set<ChunkSelection> allocated,
                                           IntConsumer progress) throws IOException {
        Set<ChunkSelection> full = new TreeSet<>();
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "chunk");
        Map<String, List<ChunkSelection>> grouped = new TreeMap<>();
        for (ChunkSelection chunk : allocated) {
            String name = "r." + Math.floorDiv(chunk.x(), 32) + "." + Math.floorDiv(chunk.z(), 32) + ".mca";
            grouped.computeIfAbsent(name, ignored -> new ArrayList<>()).add(chunk);
        }
        int scanned = 0;
        for (var entry : grouped.entrySet()) {
            try (RegionFile region = new RegionFile(info, regionDirectory.resolve(entry.getKey()), regionDirectory, false)) {
                for (ChunkSelection chunk : entry.getValue()) {
                    try (DataInputStream input = region.getChunkDataInputStream(new ChunkPos(chunk.x(), chunk.z()))) {
                        if (input == null) throw new IOException("Unreadable allocated chunk at " + chunk);
                        if ("minecraft:full".equals(NbtIo.read(input, NbtAccounter.create(64L * 1024 * 1024)).getString("Status"))) {
                            full.add(chunk);
                        }
                    }
                    progress.accept(++scanned);
                }
            }
        }
        return full;
    }
}
