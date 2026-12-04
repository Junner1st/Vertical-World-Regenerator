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
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Checks actual block and biome values against the backup and generated world. */
public final class ChunkIntegrityVerifier {
    private ChunkIntegrityVerifier() {}

    public static int verifyMerged(Path currentRegion, Path generatedRegion, Path backup,
                             Collection<ChunkSelection> chunks, int minY, int maxY,
                             MergeOptions options) throws IOException {
        if (options.erodeCrossingStructures()) throw new IllegalArgumentException("Erosion verification requires its footprint");
        return verifyMerged(currentRegion, generatedRegion, backup, chunks, minY, maxY, options,
                new ErosionFootprint(Set.copyOf(chunks), Set.copyOf(chunks), Map.of()));
    }

    public static int verifyMerged(Path currentRegion, Path generatedRegion, Path backup,
                             Collection<ChunkSelection> chunks, int minY, int maxY,
                             MergeOptions options, ErosionFootprint footprint) throws IOException {
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "chunk");
        Map<String, Set<ChunkSelection>> grouped = new TreeMap<>();
        for (ChunkSelection chunk : chunks) {
            String name = "r." + Math.floorDiv(chunk.x(), 32) + "." + Math.floorDiv(chunk.z(), 32) + ".mca";
            grouped.computeIfAbsent(name, ignored -> new HashSet<>()).add(chunk);
        }
        int verified = 0;
        for (var group : grouped.entrySet()) {
            String name = group.getKey();
            try (RegionFile current = new RegionFile(info, currentRegion.resolve(name), currentRegion, false);
                 RegionFile generated = new RegionFile(info, generatedRegion.resolve(name), generatedRegion, false);
                 RegionFile original = new RegionFile(info, backup.resolve(name), backup, false)) {
                for (ChunkSelection selected : group.getValue()) {
                    ChunkPos pos = new ChunkPos(selected.x(), selected.z());
                    CompoundTag currentTag = read(current, pos);
                    CompoundTag generatedTag = read(generated, pos);
                    CompoundTag originalTag = read(original, pos);
                    if (currentTag == null || generatedTag == null || originalTag == null) {
                        throw new IOException("Missing chunk during verification: " + pos);
                    }
                    verifyChunk(originalTag, generatedTag, currentTag, minY, maxY, options, pos, false, footprint);
                    verified++;
                }
            }
        }
        return verified;
    }

    static void verifyChunk(CompoundTag original, CompoundTag generated, CompoundTag current,
                            int minY, int maxY, MergeOptions options, ChunkPos pos) throws IOException {
        verifyChunk(original, generated, current, minY, maxY, options, pos, true,
                new ErosionFootprint(Set.of(), Set.of(), Map.of()));
    }

    private static void verifyChunk(CompoundTag original, CompoundTag generated, CompoundTag current,
                                    int minY, int maxY, MergeOptions options, ChunkPos pos,
                                    boolean requireLighting, ErosionFootprint footprint) throws IOException {
        Tag originalAttachments = original.get("neoforge:attachments");
        if (originalAttachments != null && !originalAttachments.equals(current.get("neoforge:attachments"))) {
            throw new IOException("Original mod attachments changed in " + pos);
        }
        if (requireLighting && (!current.getBoolean("isLightOn") || current.getCompound("Heightmaps").isEmpty())) {
            throw new IOException("Heightmaps or lighting are missing in " + pos);
        }
        Map<Integer, CompoundTag> oldSections = sections(original);
        Map<Integer, CompoundTag> newSections = sections(generated);
        Map<Integer, CompoundTag> currentSections = sections(current);
        ChunkSelection selectedChunk = new ChunkSelection(pos.x, pos.z);
        Set<Integer> sectionYs = new HashSet<>(oldSections.keySet());
        sectionYs.addAll(newSections.keySet());
        sectionYs.addAll(currentSections.keySet());
        for (int sectionY : sectionYs) {
            PaletteView oldBlocks = PaletteView.of(oldSections.get(sectionY), "block_states", false);
            PaletteView newBlocks = PaletteView.of(newSections.get(sectionY), "block_states", false);
            PaletteView currentBlocks = PaletteView.of(currentSections.get(sectionY), "block_states", false);
            for (int localY = 0; localY < 16; localY++) {
                int y = sectionY * 16 + localY;
                boolean inside = (!options.erodeCrossingStructures() || footprint.requested().contains(selectedChunk))
                        && y >= minY && y <= maxY;
                for (int horizontal = 0; horizontal < 256; horizontal++) {
                    int index = localY * 256 + horizontal;
                    int x = pos.x * 16 + horizontal % 16;
                    int z = pos.z * 16 + horizontal / 16;
                    boolean intrusive = options.erodeCrossingStructures()
                            && footprint.contains(selectedChunk, x, y, z);
                    Tag expected = inside || intrusive ? newBlocks.value(index) : oldBlocks.value(index);
                    if ((intrusive || inside && !options.overwriteAir()) && isAir(expected)) expected = oldBlocks.value(index);
                    if (!expected.equals(currentBlocks.value(index))) {
                        throw new IOException("Block mismatch in " + pos + " at Y " + y + ", horizontal index " + horizontal);
                    }
                }
            }
            PaletteView oldBiomes = PaletteView.of(oldSections.get(sectionY), "biomes", true);
            PaletteView newBiomes = PaletteView.of(newSections.get(sectionY), "biomes", true);
            PaletteView currentBiomes = PaletteView.of(currentSections.get(sectionY), "biomes", true);
            for (int localY = 0; localY < 4; localY++) {
                int low = sectionY * 16 + localY * 4;
                boolean inside = options.mergeBiomes()
                        && (!options.erodeCrossingStructures() || footprint.requested().contains(selectedChunk))
                        && low >= minY && low + 3 <= maxY;
                PaletteView expected = inside ? newBiomes : oldBiomes;
                if (expected.isMissing() || currentBiomes.isMissing()) continue;
                for (int horizontal = 0; horizontal < 16; horizontal++) {
                    int index = localY * 16 + horizontal;
                    if (!expected.value(index).equals(currentBiomes.value(index))) {
                        throw new IOException("Biome mismatch in " + pos + " at Y " + low);
                    }
                }
            }
        }
    }

    public static int verifyRelit(Path currentRegion, Path backup, Collection<ChunkSelection> chunks) throws IOException {
        RegionStorageInfo info = new RegionStorageInfo("vwr", Level.OVERWORLD, "chunk");
        Map<String, Set<ChunkSelection>> grouped = new TreeMap<>();
        for (ChunkSelection chunk : chunks) {
            String name = "r." + Math.floorDiv(chunk.x(), 32) + "." + Math.floorDiv(chunk.z(), 32) + ".mca";
            grouped.computeIfAbsent(name, ignored -> new HashSet<>()).add(chunk);
        }
        int verified = 0;
        for (var group : grouped.entrySet()) {
            String name = group.getKey();
            try (RegionFile current = new RegionFile(info, currentRegion.resolve(name), currentRegion, false);
                 RegionFile original = new RegionFile(info, backup.resolve(name), backup, false)) {
                for (ChunkSelection selected : group.getValue()) {
                    ChunkPos pos = new ChunkPos(selected.x(), selected.z());
                    CompoundTag tag = read(current, pos);
                    CompoundTag originalTag = read(original, pos);
                    if (tag == null || !"minecraft:full".equals(tag.getString("Status"))
                            || originalTag == null || !tag.getBoolean("isLightOn") || tag.getCompound("Heightmaps").isEmpty()) {
                        throw new IOException("Chunk, heightmaps, or lighting are missing in " + pos);
                    }
                    verifyAttachmentKeys(originalTag, tag, pos);
                    verified++;
                }
            }
        }
        return verified;
    }

    static void verifyAttachmentKeys(CompoundTag original, CompoundTag current, ChunkPos pos) throws IOException {
        Tag saved = original.get("neoforge:attachments");
        if (saved == null) return;
        Tag loaded = current.get("neoforge:attachments");
        if (!(saved instanceof CompoundTag savedCompound) || !(loaded instanceof CompoundTag loadedCompound)
                || !loadedCompound.getAllKeys().containsAll(savedCompound.getAllKeys())) {
            throw new IOException("Mod attachments were lost after reload in " + pos);
        }
    }

    private static boolean isAir(Tag tag) {
        if (!(tag instanceof CompoundTag state)) return false;
        String name = state.getString("Name");
        return name.equals("minecraft:air") || name.equals("minecraft:cave_air") || name.equals("minecraft:void_air");
    }

    private static Map<Integer, CompoundTag> sections(CompoundTag chunk) {
        Map<Integer, CompoundTag> result = new HashMap<>();
        for (Tag tag : chunk.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag section = (CompoundTag) tag;
            result.put((int) section.getByte("Y"), section);
        }
        return result;
    }

    private static CompoundTag read(RegionFile region, ChunkPos pos) throws IOException {
        try (DataInputStream input = region.getChunkDataInputStream(pos)) {
            return input == null ? null : NbtIo.read(input, NbtAccounter.create(64L * 1024 * 1024));
        }
    }

    private record PaletteView(ListTag palette, long[] data, int bits, Tag missing) {
        static PaletteView of(CompoundTag section, String key, boolean biome) {
            Tag fallback;
            if (biome) fallback = null;
            else {
                CompoundTag air = new CompoundTag();
                air.putString("Name", "minecraft:air");
                fallback = air;
            }
            if (section == null || !section.contains(key, Tag.TAG_COMPOUND)) return new PaletteView(null, null, 0, fallback);
            CompoundTag states = section.getCompound(key);
            ListTag palette = states.getList("palette", biome ? Tag.TAG_STRING : Tag.TAG_COMPOUND);
            if (palette.isEmpty()) throw new IllegalArgumentException("Empty section palette");
            int bits = Math.max(biome ? 1 : 4, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            return new PaletteView(palette, states.getLongArray("data"), bits, fallback);
        }

        boolean isMissing() { return palette == null; }

        Tag value(int index) {
            if (palette == null) return missing;
            if (palette.size() == 1) return palette.get(0);
            int perLong = 64 / bits;
            if (index / perLong >= data.length) throw new IllegalArgumentException("Truncated palette data");
            int selected = (int) ((data[index / perLong] >>> ((index % perLong) * bits)) & ((1L << bits) - 1));
            if (selected >= palette.size()) throw new IllegalArgumentException("Invalid palette index");
            return palette.get(selected);
        }
    }
}
