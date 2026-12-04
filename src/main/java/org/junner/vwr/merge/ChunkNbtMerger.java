package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.junner.vwr.plan.ChunkSelection;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Merges generated vertical terrain data while retaining unrelated original chunk tags. */
public final class ChunkNbtMerger {
    private ChunkNbtMerger() {}

    public static CompoundTag merge(CompoundTag original, CompoundTag generated, int minY, int maxY) {
        return merge(original, generated, minY, maxY, Map.of(), Map.of(), MergeOptions.DEFAULT);
    }

    public static CompoundTag merge(CompoundTag original, CompoundTag generated, int minY, int maxY,
                                    Map<String, Set<Long>> importedStarts, Map<String, Set<Long>> removedStarts, MergeOptions options) {
        if (options.erodeCrossingStructures()) throw new IllegalArgumentException("Erosion merge requires its footprint");
        return merge(original, generated, minY, maxY, importedStarts, removedStarts, options,
                new ErosionFootprint(Set.of(), Set.of(), Map.of()));
    }

    public static CompoundTag merge(CompoundTag original, CompoundTag generated, int minY, int maxY,
                                    Map<String, Set<Long>> importedStarts, Map<String, Set<Long>> removedStarts,
                                    MergeOptions options, ErosionFootprint footprint) {
        if (minY > maxY || original.getInt("xPos") != generated.getInt("xPos")
                || original.getInt("zPos") != generated.getInt("zPos")) {
            throw new IllegalArgumentException("Chunk coordinates or height range do not match");
        }
        if (!"minecraft:full".equals(original.getString("Status")) || !"minecraft:full".equals(generated.getString("Status"))) {
            throw new IllegalArgumentException("Both chunks must be fully generated");
        }
        CompoundTag result = original.copy();
        ChunkSelection chunk = new ChunkSelection(original.getInt("xPos"), original.getInt("zPos"));
        boolean hasErosion = options.erodeCrossingStructures() && footprint.boxes().containsKey(chunk);
        boolean mergeSelectedRange = !options.erodeCrossingStructures() || footprint.requested().contains(chunk);
        Map<Integer, CompoundTag> sections = new HashMap<>();
        for (Tag section : original.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag compound = (CompoundTag) section;
            sections.put(compound.getByte("Y") * 16, compound.copy());
        }
        for (Tag section : generated.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag source = (CompoundTag) section;
            int sectionY = source.getByte("Y") * 16;
            int first = mergeSelectedRange ? Math.max(0, minY - sectionY) : 16;
            int last = mergeSelectedRange ? Math.min(15, maxY - sectionY) : -1;
            boolean erodesSection = hasErosion && footprint.boxes().get(chunk).stream()
                    .anyMatch(box -> box[1] <= sectionY + 15 && box[4] >= sectionY);
            if (first > last && !erodesSection) continue;
            if (first == 0 && last == 15 && options.overwriteAir() && options.mergeBiomes() && !erodesSection) {
                sections.put(sectionY, source.copy());
                continue;
            }
            CompoundTag target = sections.get(sectionY);
            if (target == null && erodesSection && first > last) {
                target = new CompoundTag();
                target.putByte("Y", source.getByte("Y"));
                CompoundTag states = new CompoundTag();
                ListTag palette = new ListTag();
                CompoundTag air = new CompoundTag();
                air.putString("Name", "minecraft:air");
                palette.add(air);
                states.put("palette", palette);
                target.put("block_states", states);
                if (source.contains("biomes", Tag.TAG_COMPOUND)) target.put("biomes", source.getCompound("biomes").copy());
                sections.put(sectionY, target);
            }
            if (target == null) throw new IllegalArgumentException("Missing boundary or erosion section at Y " + sectionY);
            for (String key : new String[]{"block_states", "biomes"}) {
                boolean biome = key.equals("biomes");
                if (biome && !options.mergeBiomes()) continue;
                if (!target.contains(key, Tag.TAG_COMPOUND) || !source.contains(key, Tag.TAG_COMPOUND)) continue;
                int low = biome ? (first + 3) / 4 : first;
                int high = biome ? Math.floorDiv(last - 3, 4) : last;
                if (low <= high || (!biome && erodesSection)) {
                    int yBase = sectionY;
                    target.put(key, PaletteMerge.merge(target.getCompound(key), source.getCompound(key), low, high,
                            biome, options.overwriteAir(), index -> {
                                int y = yBase + index / 256;
                                int x = chunk.x() * 16 + index % 16;
                                int z = chunk.z() * 16 + index / 16 % 16;
                                return erodesSection && footprint.contains(chunk, x, y, z);
                            }));
                }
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
        if (options.mergeBlockEntities()) mergeYList(result, generated, "block_entities", minY, maxY,
                chunk, footprint, options.erodeCrossingStructures(), mergeSelectedRange);
        if (options.mergeTicks()) {
            mergeYList(result, generated, "block_ticks", minY, maxY, chunk, footprint, options.erodeCrossingStructures(), mergeSelectedRange);
            mergeYList(result, generated, "fluid_ticks", minY, maxY, chunk, footprint, options.erodeCrossingStructures(), mergeSelectedRange);
        }
        if (options.mergeStructures()) StructureMerge.merge(result, generated, minY, maxY, importedStarts,
                removedStarts, options.allowCrossingStructures(), options.erodeCrossingStructures(), mergeSelectedRange);
        result.remove("Heightmaps");
        result.remove("isLightOn");
        return result;
    }

    private static void mergeYList(CompoundTag target, CompoundTag source, String name, int minY, int maxY,
                                   ChunkSelection chunk, ErosionFootprint footprint, boolean erode,
                                   boolean mergeSelectedRange) {
        ListTag output = new ListTag();
        for (Tag tag : target.getList(name, Tag.TAG_COMPOUND)) {
            CompoundTag item = (CompoundTag) tag;
            int y = item.getInt("y");
            boolean inside = mergeSelectedRange && y >= minY && y <= maxY;
            boolean intrusive = erode && footprint.contains(chunk, item.getInt("x"), y, item.getInt("z"));
            boolean nonAir = intrusive && generatedNonAir(source, item.getInt("x"), y, item.getInt("z"));
            if ((!inside && !nonAir) || (inside && intrusive && !nonAir)) output.add(item.copy());
        }
        for (Tag tag : source.getList(name, Tag.TAG_COMPOUND)) {
            CompoundTag item = (CompoundTag) tag;
            int y = item.getInt("y");
            boolean inside = mergeSelectedRange && y >= minY && y <= maxY;
            boolean intrusive = erode && footprint.contains(chunk, item.getInt("x"), y, item.getInt("z"));
            boolean nonAir = intrusive && generatedNonAir(source, item.getInt("x"), y, item.getInt("z"));
            if (inside && (!intrusive || nonAir) || !inside && nonAir) output.add(item.copy());
        }
        target.put(name, output);
    }

    private static boolean generatedNonAir(CompoundTag source, int x, int y, int z) {
        for (Tag tag : source.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag section = (CompoundTag) tag;
            int sectionY = section.getByte("Y") * 16;
            if (y >= sectionY && y < sectionY + 16) {
                return !PaletteMerge.isAirAt(section, (y - sectionY) * 256 + Math.floorMod(z, 16) * 16 + Math.floorMod(x, 16));
            }
        }
        return false;
    }
}
