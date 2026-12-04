package org.junner.vwr.merge;

import org.junner.vwr.plan.ChunkSelection;
import org.junner.vwr.plan.FullChunkScanner;
import org.junner.vwr.plan.RegionScanner;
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
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Performs region writes only after the owner server has released its world lock. */
public final class OfflineMerger {
    private OfflineMerger() {}

    public static int merge(Path originalRegion, Path generatedRegion, Path backup, Collection<ChunkSelection> selected,
                            int minY, int maxY) throws IOException {
        return merge(originalRegion, generatedRegion, backup, selected, minY, maxY, MergeOptions.DEFAULT);
    }

    public static int merge(Path originalRegion, Path generatedRegion, Path backup, Collection<ChunkSelection> selected,
                            int minY, int maxY, MergeOptions options) throws IOException {
        ErosionFootprint footprint = options.erodeCrossingStructures()
                ? ErosionFootprint.scan(originalRegion, generatedRegion, selected, minY, maxY)
                : new ErosionFootprint(Set.copyOf(selected), Set.copyOf(selected), Map.of());
        return merge(originalRegion, generatedRegion, backup, footprint, minY, maxY, options);
    }

    public static int merge(Path originalRegion, Path generatedRegion, Path backup, ErosionFootprint footprint,
                            int minY, int maxY, MergeOptions options) throws IOException {
        if (minY > maxY || Files.exists(backup)) throw new IOException("Invalid height range or backup already exists");
        Collection<ChunkSelection> selected = footprint.chunks();
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "chunk");
        Set<ChunkSelection> selectedSet = new HashSet<>(selected);
        List<String> conflicts = new ArrayList<>();
        conflicts.add("source,id,reason,start_chunk_x,start_chunk_z,min_x,min_y,min_z,max_x,max_y,max_z");
        Map<String, Set<Long>> imported = options.mergeStructures()
                ? collectStarts(generatedRegion, footprint.requested(), minY, maxY, info,
                        options.allowCrossingStructures(), options.erodeCrossingStructures(), "generated", conflicts) : Map.of();
        Map<String, Set<Long>> removed = options.mergeStructures()
                ? collectStarts(originalRegion, footprint.requested(), minY, maxY, info,
                        options.allowCrossingStructures(), false, "original", conflicts) : Map.of();
        Map<ChunkSelection, Map<String, Set<Long>>> importedReferences = options.mergeStructures()
                ? collectReferenceFootprint(generatedRegion, footprint.requested(), minY, maxY, info,
                        options.allowCrossingStructures(), options.erodeCrossingStructures()) : Map.of();
        Map<ChunkSelection, Map<String, Set<Long>>> removedReferences = options.mergeStructures()
                ? collectReferenceFootprint(originalRegion, footprint.requested(), minY, maxY, info,
                        options.allowCrossingStructures(), false) : Map.of();
        if (options.mergeStructures() && options.erodeCrossingStructures()) {
            Map<String, Set<Long>> originalCrossing = collectStarts(originalRegion, footprint.requested(), minY, maxY,
                    info, true, true, "original", new ArrayList<>());
            for (var entry : originalCrossing.entrySet()) {
                for (long start : entry.getValue()) {
                    if (imported.getOrDefault(entry.getKey(), Set.of()).contains(start)) {
                        removed.computeIfAbsent(entry.getKey(), ignored -> new HashSet<>()).add(start);
                    }
                }
            }
            Map<ChunkSelection, Map<String, Set<Long>>> allOriginalReferences = collectReferenceFootprint(
                    originalRegion, footprint.requested(), minY, maxY, info, true, true);
            for (var entry : allOriginalReferences.entrySet()) {
                for (var refs : entry.getValue().entrySet()) {
                    for (long start : refs.getValue()) {
                        if (removed.getOrDefault(refs.getKey(), Set.of()).contains(start)) {
                            removedReferences.computeIfAbsent(entry.getKey(), ignored -> new HashMap<>())
                                    .computeIfAbsent(refs.getKey(), ignored -> new HashSet<>()).add(start);
                        }
                    }
                }
            }
        }
        if (options.allowCrossingStructures()) {
            Files.write(originalRegion.getParent().resolve("vwr-structure-conflicts.csv"), conflicts, StandardCharsets.UTF_8);
        }
        Set<ChunkSelection> referenceNeighbors = new HashSet<>(importedReferences.keySet());
        referenceNeighbors.addAll(removedReferences.keySet());
        referenceNeighbors.removeAll(selectedSet);
        referenceNeighbors.retainAll(RegionScanner.scan(originalRegion));
        referenceNeighbors = FullChunkScanner.scan(originalRegion, referenceNeighbors);
        Set<ChunkSelection> backedUpChunks = new HashSet<>(selectedSet);
        backedUpChunks.addAll(referenceNeighbors);
        Set<String> selectedRegions = new TreeSet<>();
        for (ChunkSelection chunk : selected) selectedRegions.add(regionName(chunk));
        Files.createDirectories(backup);
        StringBuilder affected = new StringBuilder("x,z\n");
        for (ChunkSelection chunk : new TreeSet<>(backedUpChunks)) {
            affected.append(chunk.x()).append(',').append(chunk.z()).append('\n');
        }
        Files.writeString(backup.resolve("affected-chunks.csv"), affected, StandardCharsets.UTF_8);
        Set<String> regions = new TreeSet<>();
        for (ChunkSelection chunk : backedUpChunks) regions.add(regionName(chunk));
        Path originalPoi = originalRegion.getParent().resolve("poi");
        Path poiBackup = Files.createDirectory(backup.resolve("poi"));
        Path originalEntities = originalRegion.getParent().resolve("entities");
        Path generatedEntities = generatedRegion.getParent().resolve("entities");
        Path entitiesBackup = options.mergeEntities() ? Files.createDirectory(backup.resolve("entities")) : null;
        for (String name : regions) {
            Path poiFile = originalPoi.resolve(name);
            if (Files.isRegularFile(poiFile)) {
                Files.copy(poiFile, poiBackup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
            }
            if (options.mergeEntities()) {
                Path entityFile = originalEntities.resolve(name);
                if (Files.isRegularFile(entityFile)) Files.copy(entityFile, entitiesBackup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
            }
            Path original = originalRegion.resolve(name);
            Path generated = generatedRegion.resolve(name);
            if (!Files.isRegularFile(original) || (selectedRegions.contains(name) && !Files.isRegularFile(generated))) {
                throw new IOException("Missing original or generated region: " + name);
            }
            Files.copy(original, backup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
        }
        // Oversized chunks may use external .mcc files, so preserve them too.
        for (ChunkSelection chunk : backedUpChunks) {
            String name = "c." + chunk.x() + "." + chunk.z() + ".mcc";
            Path original = originalRegion.resolve(name);
            if (Files.isRegularFile(original)) Files.copy(original, backup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
            if (options.mergeEntities()) {
                Path entityFile = originalEntities.resolve(name);
                if (Files.isRegularFile(entityFile)) Files.copy(entityFile, entitiesBackup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
        int completed = 0;
        try {
            for (String name : selectedRegions) {
                try (RegionFile original = new RegionFile(info, originalRegion.resolve(name), originalRegion, true);
                     RegionFile generated = new RegionFile(info, generatedRegion.resolve(name), generatedRegion, false)) {
                    for (ChunkSelection selectedChunk : selected) {
                        if (!regionName(selectedChunk).equals(name)) continue;
                        ChunkPos pos = new ChunkPos(selectedChunk.x(), selectedChunk.z());
                        CompoundTag oldTag = read(original, pos);
                        CompoundTag newTag = read(generated, pos);
                        if (oldTag == null || newTag == null) throw new IOException("Missing selected chunk " + pos);
                        CompoundTag merged = ChunkNbtMerger.merge(oldTag, newTag, minY, maxY, imported, removed,
                                options, footprint);
                        try (DataOutputStream output = original.getChunkDataOutputStream(pos)) {
                            NbtIo.write(merged, output);
                        }
                        if (!merged.equals(read(original, pos))) throw new IOException("Read-back verification failed for " + pos);
                        completed++;
                    }
                    original.flush();
                }
            }
            if (options.mergeStructures()) {
                mergeReferences(originalRegion, referenceNeighbors, importedReferences, removedReferences, info);
            }
            if (options.mergeEntities()) {
                mergeEntities(originalEntities, generatedEntities, selectedRegions,
                        options.erodeCrossingStructures() ? footprint.requested() : selected, minY, maxY);
            }
            return completed;
        } catch (IOException | RuntimeException failure) {
            restore(originalRegion, backup);
            throw failure;
        }
    }

    public static void restore(Path regionDirectory, Path backup) throws IOException {
        if (!Files.isDirectory(backup)) throw new IOException("Backup does not exist: " + backup);
        Set<ChunkSelection> affected = readAffectedChunks(backup);
        try (var files = Files.list(backup)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                if (!name.matches("r\\.-?\\d+\\.-?\\d+\\.mca")
                        && !name.matches("c\\.-?\\d+\\.-?\\d+\\.mcc")) continue;
                Files.copy(file, regionDirectory.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                if (name.startsWith("r.") && name.endsWith(".mca")) {
                    Path poiDirectory = regionDirectory.getParent().resolve("poi");
                    Path backedUpPoi = backup.resolve("poi").resolve(name);
                    Path currentPoi = poiDirectory.resolve(name);
                    if (Files.isRegularFile(backedUpPoi)) {
                        Files.createDirectories(poiDirectory);
                        Files.copy(backedUpPoi, currentPoi, StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        Files.deleteIfExists(currentPoi);
                    }
                    Path entityBackup = backup.resolve("entities");
                    if (Files.isDirectory(entityBackup)) {
                        Path entityDirectory = regionDirectory.getParent().resolve("entities");
                        Path backedUpEntities = entityBackup.resolve(name);
                        Path currentEntities = entityDirectory.resolve(name);
                        if (Files.isRegularFile(backedUpEntities)) {
                            Files.createDirectories(entityDirectory);
                            Files.copy(backedUpEntities, currentEntities, StandardCopyOption.REPLACE_EXISTING);
                        } else {
                            Files.deleteIfExists(currentEntities);
                        }
                    }
                }
            }
        }
        for (ChunkSelection chunk : affected) {
            String name = "c." + chunk.x() + "." + chunk.z() + ".mcc";
            if (!Files.isRegularFile(backup.resolve(name))) Files.deleteIfExists(regionDirectory.resolve(name));
            Path entityBackup = backup.resolve("entities");
            if (Files.isDirectory(entityBackup) && !Files.isRegularFile(entityBackup.resolve(name))) {
                Files.deleteIfExists(regionDirectory.getParent().resolve("entities").resolve(name));
            }
        }
        Path entityBackup = backup.resolve("entities");
        if (Files.isDirectory(entityBackup)) {
            try (var files = Files.list(entityBackup)) {
                Path entityDirectory = regionDirectory.getParent().resolve("entities");
                for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".mcc")).toList()) {
                    Files.createDirectories(entityDirectory);
                    Files.copy(file, entityDirectory.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static Set<ChunkSelection> readAffectedChunks(Path backup) throws IOException {
        Path file = backup.resolve("affected-chunks.csv");
        if (!Files.isRegularFile(file)) return Set.of(); // Backups created by older VWR versions.
        Set<ChunkSelection> result = new HashSet<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.equals("x,z") || line.isBlank()) continue;
            String[] values = line.split(",", -1);
            if (values.length != 2) throw new IOException("Invalid affected-chunks backup list");
            try {
                result.add(new ChunkSelection(Integer.parseInt(values[0]), Integer.parseInt(values[1])));
            } catch (NumberFormatException error) {
                throw new IOException("Invalid affected-chunks backup coordinates", error);
            }
        }
        return result;
    }

    private static void mergeEntities(Path originalDirectory, Path generatedDirectory, Set<String> regions,
                                      Collection<ChunkSelection> selected, int minY, int maxY) throws IOException {
        Files.createDirectories(originalDirectory);
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "entities");
        for (String name : regions) {
            Path generatedFile = generatedDirectory.resolve(name);
            if (!Files.isRegularFile(generatedFile)) continue;
            try (RegionFile original = new RegionFile(info, originalDirectory.resolve(name), originalDirectory, true);
                 RegionFile generated = new RegionFile(info, generatedFile, generatedDirectory, false)) {
                for (ChunkSelection selectedChunk : selected) {
                    if (!regionName(selectedChunk).equals(name)) continue;
                    ChunkPos pos = new ChunkPos(selectedChunk.x(), selectedChunk.z());
                    CompoundTag generatedTag = read(generated, pos);
                    if (generatedTag == null) continue;
                    CompoundTag result = EntityNbtMerger.merge(read(original, pos), generatedTag, minY, maxY);
                    try (DataOutputStream output = original.getChunkDataOutputStream(pos)) {
                        NbtIo.write(result, output);
                    }
                    if (!result.equals(read(original, pos))) throw new IOException("Entity read-back verification failed for " + pos);
                }
                original.flush();
            }
        }
    }

    private static Map<ChunkSelection, Map<String, Set<Long>>> collectReferenceFootprint(
            Path directory, Collection<ChunkSelection> selected, int minY, int maxY,
            RegionStorageInfo info, boolean allowCrossing, boolean includeCrossing) throws IOException {
        Map<ChunkSelection, Map<String, Set<Long>>> footprint = new HashMap<>();
        Set<String> regions = new TreeSet<>();
        for (ChunkSelection chunk : selected) regions.add(regionName(chunk));
        for (String name : regions) {
            try (RegionFile region = new RegionFile(info, directory.resolve(name), directory, false)) {
                for (ChunkSelection chunk : selected) {
                    if (!regionName(chunk).equals(name)) continue;
                    CompoundTag tag = read(region, new ChunkPos(chunk.x(), chunk.z()));
                    if (tag == null) throw new IOException("Missing selected chunk " + chunk);
                    CompoundTag starts = tag.getCompound("structures").getCompound("starts");
                    for (String id : StructureMerge.startsInside(tag, minY, maxY, allowCrossing, includeCrossing, ignored -> {})) {
                        ListTag children = starts.getCompound(id).getList("Children", Tag.TAG_COMPOUND);
                        for (Tag entry : children) {
                            int[] box = ((CompoundTag) entry).getIntArray("BB");
                            int minX = Math.floorDiv(box[0], 16);
                            int maxX = Math.floorDiv(box[3], 16);
                            int minZ = Math.floorDiv(box[2], 16);
                            int maxZ = Math.floorDiv(box[5], 16);
                            if (minX > maxX || minZ > maxZ
                                    || ((long) maxX - minX + 1) * ((long) maxZ - minZ + 1) > 4096) {
                                throw new IOException("Invalid or oversized structure footprint: " + id);
                            }
                            for (int x = minX; x <= maxX; x++) {
                                for (int z = minZ; z <= maxZ; z++) {
                                    footprint.computeIfAbsent(new ChunkSelection(x, z), ignored -> new HashMap<>())
                                            .computeIfAbsent(id, ignored -> new HashSet<>()).add(new ChunkPos(chunk.x(), chunk.z()).toLong());
                                }
                            }
                        }
                    }
                }
            }
        }
        return footprint;
    }

    private static void mergeReferences(Path originalRegion, Set<ChunkSelection> neighbors,
                                        Map<ChunkSelection, Map<String, Set<Long>>> imported,
                                        Map<ChunkSelection, Map<String, Set<Long>>> removed,
                                        RegionStorageInfo info) throws IOException {
        Set<String> regions = new TreeSet<>();
        for (ChunkSelection chunk : neighbors) regions.add(regionName(chunk));
        for (String name : regions) {
            try (RegionFile region = new RegionFile(info, originalRegion.resolve(name), originalRegion, true)) {
                for (ChunkSelection chunk : neighbors) {
                    if (!regionName(chunk).equals(name)) continue;
                    ChunkPos pos = new ChunkPos(chunk.x(), chunk.z());
                    CompoundTag tag = read(region, pos);
                    if (tag == null) throw new IOException("Missing structure reference chunk " + pos);
                    CompoundTag structures = tag.getCompound("structures");
                    CompoundTag references = structures.getCompound("References");
                    Set<String> ids = new HashSet<>(imported.getOrDefault(chunk, Map.of()).keySet());
                    ids.addAll(removed.getOrDefault(chunk, Map.of()).keySet());
                    for (String id : ids) {
                        Set<Long> values = new HashSet<>();
                        for (long value : references.getLongArray(id)) values.add(value);
                        values.removeAll(removed.getOrDefault(chunk, Map.of()).getOrDefault(id, Set.of()));
                        values.addAll(imported.getOrDefault(chunk, Map.of()).getOrDefault(id, Set.of()));
                        if (values.isEmpty()) references.remove(id);
                        else references.putLongArray(id, values.stream().mapToLong(Long::longValue).sorted().toArray());
                    }
                    structures.put("References", references);
                    tag.put("structures", structures);
                    try (DataOutputStream output = region.getChunkDataOutputStream(pos)) {
                        NbtIo.write(tag, output);
                    }
                    if (!tag.equals(read(region, pos))) throw new IOException("Structure reference read-back failed for " + pos);
                }
                region.flush();
            }
        }
    }

    private static Map<String, Set<Long>> collectStarts(Path directory, Collection<ChunkSelection> selected,
                                                          int minY, int maxY, RegionStorageInfo info,
                                                          boolean allowCrossing, boolean includeCrossing, String source,
                                                          List<String> conflicts) throws IOException {
        Map<String, Set<Long>> starts = new HashMap<>();
        Set<String> regions = new TreeSet<>();
        for (ChunkSelection chunk : selected) regions.add(regionName(chunk));
        for (String name : regions) {
            try (RegionFile region = new RegionFile(info, directory.resolve(name), directory, false)) {
                for (ChunkSelection chunk : selected) {
                    if (!regionName(chunk).equals(name)) continue;
                    ChunkPos pos = new ChunkPos(chunk.x(), chunk.z());
                    CompoundTag tag = read(region, pos);
                    if (tag == null) throw new IOException("Missing selected chunk " + pos);
                    for (String id : StructureMerge.startsInside(tag, minY, maxY, allowCrossing, includeCrossing, conflict -> {
                        int[] box = conflict.box();
                        conflicts.add(source + "," + conflict.id() + "," + conflict.reason() + ","
                                + chunk.x() + "," + chunk.z() + "," + box[0] + "," + box[1] + ","
                                + box[2] + "," + box[3] + "," + box[4] + "," + box[5]);
                    })) {
                        starts.computeIfAbsent(id, ignored -> new HashSet<>()).add(pos.toLong());
                    }
                }
            }
        }
        return starts;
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
