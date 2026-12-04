package dev.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Accepts only whole structure starts contained inside or outside the migration range. */
final class StructureMerge {
    private StructureMerge() {}

    static Set<String> startsInside(CompoundTag chunk, int minY, int maxY) {
        Set<String> inside = new HashSet<>();
        CompoundTag starts = chunk.getCompound("structures").getCompound("starts");
        for (String id : starts.getAllKeys()) {
            CompoundTag start = starts.getCompound(id);
            ListTag children = start.getList("Children", Tag.TAG_COMPOUND);
            if (children.isEmpty()) continue;
            boolean anyInside = false;
            boolean anyOutside = false;
            for (Tag child : children) {
                int[] box = ((CompoundTag) child).getIntArray("BB");
                if (box.length != 6) throw new IllegalArgumentException("Structure piece has no bounding box: " + id);
                if (box[1] >= minY && box[4] <= maxY) anyInside = true;
                else if (box[4] < minY || box[1] > maxY) anyOutside = true;
                else throw new IllegalArgumentException("Structure crosses the migration boundary: " + id);
            }
            if (anyInside && anyOutside) throw new IllegalArgumentException("Structure spans both sides of the migration boundary: " + id);
            if (anyInside) inside.add(id);
        }
        return inside;
    }

    static void merge(CompoundTag target, CompoundTag source, int minY, int maxY,
                      Map<String, Set<Long>> imported, Map<String, Set<Long>> removed) {
        CompoundTag targetStructures = target.getCompound("structures");
        CompoundTag sourceStructures = source.getCompound("structures");
        CompoundTag targetStarts = targetStructures.getCompound("starts");
        CompoundTag sourceStarts = sourceStructures.getCompound("starts");
        Set<String> delete = startsInside(target, minY, maxY);
        Set<String> add = startsInside(source, minY, maxY);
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
