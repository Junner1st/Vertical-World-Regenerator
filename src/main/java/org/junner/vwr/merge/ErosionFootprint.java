package org.junner.vwr.merge;

import org.junner.vwr.plan.ChunkSelection;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Exact piece boxes to which generated non-air blocks may intrude outside the selected height. */
public record ErosionFootprint(Set<ChunkSelection> chunks, Set<ChunkSelection> requested,
                               Map<ChunkSelection, List<int[]>> boxes) {
    public static ErosionFootprint scan(Path originalRegion, Path generatedRegion,
                                        Collection<ChunkSelection> selected, int minY, int maxY) throws IOException {
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "chunk");
        Map<ChunkSelection, List<int[]>> boxes = new HashMap<>();
        Set<String> regions = new TreeSet<>();
        for (ChunkSelection chunk : selected) regions.add(regionName(chunk));
        for (String name : regions) {
            try (RegionFile region = new RegionFile(info, generatedRegion.resolve(name), generatedRegion, false)) {
                for (ChunkSelection chunk : selected) {
                    if (!regionName(chunk).equals(name)) continue;
                    CompoundTag tag = read(region, chunk);
                    if (tag == null) throw new IOException("Missing generated chunk " + chunk);
                    Set<String> crossing = new HashSet<>();
                    StructureMerge.startsInside(tag, minY, maxY, true, conflict -> crossing.add(conflict.id()));
                    CompoundTag starts = tag.getCompound("structures").getCompound("starts");
                    for (String id : crossing) {
                        ListTag children = starts.getCompound(id).getList("Children", Tag.TAG_COMPOUND);
                        for (Tag child : children) {
                            int[] box = ((CompoundTag) child).getIntArray("BB");
                            if (box.length != 6 || box[0] > box[3] || box[1] > box[4] || box[2] > box[5]
                                    || ((long) Math.floorDiv(box[3], 16) - Math.floorDiv(box[0], 16) + 1)
                                    * ((long) Math.floorDiv(box[5], 16) - Math.floorDiv(box[2], 16) + 1) > 4096) {
                                throw new IOException("Invalid structure piece bounds: " + id);
                            }
                            for (int x = Math.floorDiv(box[0], 16); x <= Math.floorDiv(box[3], 16); x++) {
                                for (int z = Math.floorDiv(box[2], 16); z <= Math.floorDiv(box[5], 16); z++) {
                                    boxes.computeIfAbsent(new ChunkSelection(x, z), ignored -> new ArrayList<>()).add(box.clone());
                                }
                            }
                        }
                    }
                }
            }
        }
        Set<ChunkSelection> expanded = new TreeSet<>(selected);
        expanded.addAll(boxes.keySet());
        Set<ChunkSelection> added = new TreeSet<>(expanded);
        added.removeAll(selected);
        // Newly included neighbors must exist in both worlds before any backup or write begins.
        for (String name : added.stream().map(ErosionFootprint::regionName).collect(java.util.stream.Collectors.toCollection(TreeSet::new))) {
            if (!Files.isRegularFile(originalRegion.resolve(name)) || !Files.isRegularFile(generatedRegion.resolve(name))) {
                throw new IOException("Erosion requires both worlds to contain region " + name);
            }
            try (RegionFile original = new RegionFile(info, originalRegion.resolve(name), originalRegion, false);
                 RegionFile generated = new RegionFile(info, generatedRegion.resolve(name), generatedRegion, false)) {
                for (ChunkSelection chunk : added) {
                    if (!regionName(chunk).equals(name)) continue;
                    CompoundTag oldTag = read(original, chunk);
                    CompoundTag newTag = read(generated, chunk);
                    if (oldTag == null || newTag == null || !"minecraft:full".equals(oldTag.getString("Status"))
                            || !"minecraft:full".equals(newTag.getString("Status"))) {
                        throw new IOException("Erosion requires full chunks in both worlds: " + chunk);
                    }
                }
            }
        }
        return new ErosionFootprint(expanded, Set.copyOf(selected), boxes);
    }

    public boolean contains(ChunkSelection chunk, int x, int y, int z) {
        for (int[] box : boxes.getOrDefault(chunk, List.of())) {
            if (x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4]
                    && z >= box[2] && z <= box[5]) return true;
        }
        return false;
    }

    private static CompoundTag read(RegionFile region, ChunkSelection chunk) throws IOException {
        try (DataInputStream input = region.getChunkDataInputStream(new ChunkPos(chunk.x(), chunk.z()))) {
            return input == null ? null : NbtIo.read(input, NbtAccounter.create(64L * 1024 * 1024));
        }
    }

    private static String regionName(ChunkSelection chunk) {
        return "r." + Math.floorDiv(chunk.x(), 32) + "." + Math.floorDiv(chunk.z(), 32) + ".mca";
    }
}
