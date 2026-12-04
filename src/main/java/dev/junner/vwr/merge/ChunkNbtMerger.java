package dev.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Merges generated vertical terrain data while retaining unrelated original chunk tags. */
public final class ChunkNbtMerger {
    private ChunkNbtMerger() {}

    public static CompoundTag merge(CompoundTag original, CompoundTag generated, int minY, int maxY) {
        return merge(original, generated, minY, maxY, Map.of(), Map.of());
    }

    public static CompoundTag merge(CompoundTag original, CompoundTag generated, int minY, int maxY,
                                    Map<String, Set<Long>> importedStarts, Map<String, Set<Long>> removedStarts) {
        if (minY > maxY || original.getInt("xPos") != generated.getInt("xPos")
                || original.getInt("zPos") != generated.getInt("zPos")) {
            throw new IllegalArgumentException("Chunk coordinates or height range do not match");
        }
        if (!"minecraft:full".equals(original.getString("Status")) || !"minecraft:full".equals(generated.getString("Status"))) {
            throw new IllegalArgumentException("Both chunks must be fully generated");
        }
        CompoundTag result = original.copy();
        Map<Integer, CompoundTag> sections = new HashMap<>();
        for (Tag section : original.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag compound = (CompoundTag) section;
            sections.put(compound.getByte("Y") * 16, compound.copy());
        }
        for (Tag section : generated.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag source = (CompoundTag) section;
            int sectionY = source.getByte("Y") * 16;
            int first = Math.max(0, minY - sectionY);
            int last = Math.min(15, maxY - sectionY);
            if (first > last) continue;
            if (first == 0 && last == 15) {
                sections.put(sectionY, source.copy());
                continue;
            }
            CompoundTag target = sections.get(sectionY);
            if (target == null) throw new IllegalArgumentException("Missing boundary section at Y " + sectionY);
            for (String key : new String[]{"block_states", "biomes"}) {
                if (!target.contains(key, Tag.TAG_COMPOUND) || !source.contains(key, Tag.TAG_COMPOUND)) continue;
                boolean biome = key.equals("biomes");
                int low = biome ? (first + 3) / 4 : first;
                int high = biome ? last / 4 : last;
                if (low <= high) target.put(key, PaletteMerge.merge(target.getCompound(key), source.getCompound(key), low, high, biome));
            }
        }
        ListTag output = new ListTag();
        sections.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> output.add(entry.getValue()));
        // ChunkSerializer queues section light arrays even when isLightOn is absent.
        // Remove every stale array so the server can initialize lighting from merged blocks.
        for (Tag tag : output) {
            CompoundTag section = (CompoundTag) tag;
            section.remove("BlockLight");
            section.remove("SkyLight");
        }
        result.put("sections", output);
        mergeYList(result, generated, "block_entities", minY, maxY);
        mergeYList(result, generated, "block_ticks", minY, maxY);
        mergeYList(result, generated, "fluid_ticks", minY, maxY);
        StructureMerge.merge(result, generated, minY, maxY, importedStarts, removedStarts);
        result.remove("Heightmaps");
        result.remove("isLightOn");
        return result;
    }

    private static void mergeYList(CompoundTag target, CompoundTag source, String name, int minY, int maxY) {
        ListTag output = new ListTag();
        for (Tag tag : target.getList(name, Tag.TAG_COMPOUND)) {
            CompoundTag item = (CompoundTag) tag;
            int y = item.getInt("y");
            if (y < minY || y > maxY) output.add(item.copy());
        }
        for (Tag tag : source.getList(name, Tag.TAG_COMPOUND)) {
            CompoundTag item = (CompoundTag) tag;
            int y = item.getInt("y");
            if (y >= minY && y <= maxY) output.add(item.copy());
        }
        target.put(name, output);
    }
}
