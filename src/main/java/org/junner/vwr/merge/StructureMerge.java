package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Accepts only whole structure starts contained inside or outside the migration range. */
final class StructureMerge {
    record Conflict(String id, String reason, int[] box) {}

    private StructureMerge() {}

    static Set<String> startsInside(CompoundTag chunk, int minY, int maxY) {
        return startsInside(chunk, minY, maxY, false, ignored -> {});
    }

    static Set<String> startsInside(CompoundTag chunk, int minY, int maxY,
                                    boolean allowCrossing, Consumer<Conflict> conflicts) {
        return startsInside(chunk, minY, maxY, allowCrossing, false, conflicts);
    }

    static Set<String> startsInside(CompoundTag chunk, int minY, int maxY,
                                    boolean allowCrossing, boolean includeCrossing, Consumer<Conflict> conflicts) {
        Set<String> inside = new HashSet<>();
        CompoundTag starts = chunk.getCompound("structures").getCompound("starts");
        for (String id : starts.getAllKeys()) {
            CompoundTag start = starts.getCompound(id);
            ListTag children = start.getList("Children", Tag.TAG_COMPOUND);
            if (children.isEmpty()) continue;
            boolean anyInside = false;
            boolean anyOutside = false;
            boolean crossing = false;
            int[] bounds = null;
            for (Tag child : children) {
                int[] box = ((CompoundTag) child).getIntArray("BB");
                if (box.length != 6) throw new IllegalArgumentException("Structure piece has no bounding box: " + id);
                if (bounds == null) bounds = box.clone();
                else {
                    for (int i = 0; i < 3; i++) {
                        bounds[i] = Math.min(bounds[i], box[i]);
                        bounds[i + 3] = Math.max(bounds[i + 3], box[i + 3]);
                    }
                }
                if (box[1] >= minY && box[4] <= maxY) anyInside = true;
                else if (box[4] < minY || box[1] > maxY) anyOutside = true;
                else {
                    crossing = true;
                    if (!allowCrossing) throw new IllegalArgumentException("Structure crosses the migration boundary: " + id);
                    conflicts.accept(new Conflict(id, "piece_crosses_boundary", box.clone()));
                }
            }
            if (anyInside && anyOutside) {
                if (!allowCrossing) throw new IllegalArgumentException("Structure spans both sides of the migration boundary: " + id);
                conflicts.accept(new Conflict(id, "pieces_span_boundary", bounds));
                crossing = true;
            }
            if (crossing) {
                if (includeCrossing) inside.add(id);
                continue;
            }
            if (anyInside) inside.add(id);
        }
        return inside;
    }

    static void merge(CompoundTag target, CompoundTag source, int minY, int maxY,
                      Map<String, Set<Long>> imported, Map<String, Set<Long>> removed) {
        merge(target, source, minY, maxY, imported, removed, false);
    }

    static void merge(CompoundTag target, CompoundTag source, int minY, int maxY,
                      Map<String, Set<Long>> imported, Map<String, Set<Long>> removed,
                      boolean allowCrossing) {
        merge(target, source, minY, maxY, imported, removed, allowCrossing, false);
    }

    static void merge(CompoundTag target, CompoundTag source, int minY, int maxY,
                      Map<String, Set<Long>> imported, Map<String, Set<Long>> removed,
                      boolean allowCrossing, boolean erode) {
        merge(target, source, minY, maxY, imported, removed, allowCrossing, erode, true);
    }

    static void merge(CompoundTag target, CompoundTag source, int minY, int maxY,
                      Map<String, Set<Long>> imported, Map<String, Set<Long>> removed,
                      boolean allowCrossing, boolean erode, boolean mergeStarts) {
        CompoundTag targetStructures = target.getCompound("structures");
        CompoundTag sourceStructures = source.getCompound("structures");
        CompoundTag targetStarts = targetStructures.getCompound("starts");
        CompoundTag sourceStarts = sourceStructures.getCompound("starts");
        Set<String> delete = mergeStarts ? startsInside(target, minY, maxY, allowCrossing, ignored -> {}) : new HashSet<>();
        Set<String> add = mergeStarts ? startsInside(source, minY, maxY, allowCrossing, erode, ignored -> {}) : Set.of();
        if (erode) for (String id : add) if (targetStarts.contains(id)) delete.add(id);
        for (String id : delete) targetStarts.remove(id);
        for (String id : add) {
            if (targetStarts.contains(id)) throw new IllegalArgumentException("Conflicting structure starts: " + id);
            targetStarts.put(id, sourceStarts.getCompound(id).copy());
        }
        targetStructures.put("starts", targetStarts);
        CompoundTag targetRefs = targetStructures.getCompound("References");
        CompoundTag sourceRefs = sourceStructures.getCompound("References");
        Set<String> names = new HashSet<>(targetRefs.getAllKeys());
        names.addAll(sourceRefs.getAllKeys());
        for (String id : names) {
            Set<Long> references = new HashSet<>();
            Set<Long> removedForId = removed.getOrDefault(id, Set.of());
            for (long value : targetRefs.getLongArray(id)) if (!removedForId.contains(value)) references.add(value);
            Set<Long> importedForId = imported.getOrDefault(id, Set.of());
            for (long value : sourceRefs.getLongArray(id)) if (importedForId.contains(value)) references.add(value);
            if (references.isEmpty()) targetRefs.remove(id);
            else targetRefs.putLongArray(id, references.stream().mapToLong(Long::longValue).sorted().toArray());
        }
        targetStructures.put("References", targetRefs);
        target.put("structures", targetStructures);
    }
}
