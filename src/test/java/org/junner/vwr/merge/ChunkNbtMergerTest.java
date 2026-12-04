package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import java.util.Map;
import java.util.List;
import java.util.Set;
import org.junner.vwr.plan.ChunkSelection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChunkNbtMergerTest {
    private static CompoundTag chunk(String block) {
        CompoundTag chunk = new CompoundTag();
        chunk.putInt("xPos", -2);
        chunk.putInt("zPos", 3);
        chunk.putString("Status", "minecraft:full");
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) 17);
        CompoundTag states = new CompoundTag();
        ListTag palette = new ListTag();
        CompoundTag state = new CompoundTag();
        state.putString("Name", block);
        palette.add(state);
        states.put("palette", palette);
        section.put("block_states", states);
        section.putByteArray("SkyLight", new byte[2048]);
        CompoundTag biomes = new CompoundTag();
        ListTag biomePalette = new ListTag();
        biomePalette.add(StringTag.valueOf("minecraft:plains"));
        biomes.put("palette", biomePalette);
        section.put("biomes", biomes);
        ListTag sections = new ListTag();
        sections.add(section);
        chunk.put("sections", sections);
        chunk.put("block_entities", new ListTag());
        chunk.put("block_ticks", new ListTag());
        chunk.put("fluid_ticks", new ListTag());
        chunk.putBoolean("isLightOn", true);
        chunk.put("Heightmaps", new CompoundTag());
        chunk.putString("custom_data", "retain");
        return chunk;
    }

    @Test
    void partialSectionKeepsLowerBlocksAndReplacesUpperBlocks() {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag generated = chunk("minecraft:air");
        CompoundTag merged = ChunkNbtMerger.merge(original, generated, 273, 287);
        CompoundTag states = merged.getList("sections", 10).getCompound(0).getCompound("block_states");
        assertEquals(2, states.getList("palette", 10).size());
        assertEquals(0, PaletteMergeTestAccess.read(states, 0, 4));
        assertEquals(1, PaletteMergeTestAccess.read(states, 256, 4));
        assertEquals("retain", merged.getString("custom_data"));
        assertFalse(merged.contains("Heightmaps"));
        assertFalse(merged.contains("isLightOn"));
        assertFalse(merged.getList("sections", 10).getCompound(0).contains("SkyLight"));
    }

    @Test
    void overwriteAirCanBeDisabled() {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag generated = chunk("minecraft:air");
        CompoundTag merged = ChunkNbtMerger.merge(original, generated, 272, 287,
                Map.of(), Map.of(), new MergeOptions(false, true, true, true, true, false));
        CompoundTag states = merged.getList("sections", 10).getCompound(0).getCompound("block_states");
        assertEquals("minecraft:stone", states.getList("palette", 10).getCompound(0).getString("Name"));
    }

    @Test
    void partialTopBiomeCellStaysFromOriginalWorld() {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag generated = chunk("minecraft:air");
        generated.getList("sections", 10).getCompound(0).getCompound("biomes")
                .getList("palette", 8).set(0, StringTag.valueOf("minecraft:desert"));
        CompoundTag merged = ChunkNbtMerger.merge(original, generated, 272, 286);
        CompoundTag biomes = merged.getList("sections", 10).getCompound(0).getCompound("biomes");
        ListTag palette = biomes.getList("palette", 8);
        assertEquals("minecraft:desert", palette.getString(PaletteMergeTestAccess.read(biomes, 32, 1, 8)));
        assertEquals("minecraft:plains", palette.getString(PaletteMergeTestAccess.read(biomes, 48, 1, 8)));
    }

    @Test
    void rejectsDifferentChunkCoordinates() {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag generated = chunk("minecraft:air");
        generated.putInt("xPos", 99);
        assertThrows(IllegalArgumentException.class, () -> ChunkNbtMerger.merge(original, generated, 272, 287));
    }

    @Test
    void erosionImportsOnlyNonAirInsideCrossingPieceBelowBoundary() {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag generated = chunk("minecraft:air");
        addSection(original, 16, "minecraft:stone");
        addSection(generated, 16, "minecraft:air");
        CompoundTag states = generated.getList("sections", 10).getCompound(1).getCompound("block_states");
        CompoundTag gold = new CompoundTag();
        gold.putString("Name", "minecraft:gold_block");
        states.getList("palette", 10).add(gold);
        long[] data = new long[256];
        data[64] = 1; // Y=260, local X=0, local Z=0.
        states.putLongArray("data", data);
        ChunkSelection pos = new ChunkSelection(-2, 3);
        ErosionFootprint footprint = new ErosionFootprint(Set.of(pos), Set.of(pos), Map.of(pos,
                List.of(new int[]{-32, 260, 48, -31, 287, 48})));
        MergeOptions options = new MergeOptions(true, true, true, true, true, false, true, true);
        CompoundTag merged = ChunkNbtMerger.merge(original, generated, 272, 287,
                Map.of(), Map.of(), options, footprint);
        CompoundTag result = merged.getList("sections", 10).getCompound(0).getCompound("block_states");
        ListTag palette = result.getList("palette", 10);
        assertEquals("minecraft:gold_block", palette.getCompound(PaletteMergeTestAccess.read(result, 1024, 4)).getString("Name"));
        assertEquals("minecraft:stone", palette.getCompound(PaletteMergeTestAccess.read(result, 1025, 4)).getString("Name"));
        assertEquals("minecraft:stone", palette.getCompound(PaletteMergeTestAccess.read(result, 1026, 4)).getString("Name"));
        CompoundTag upper = merged.getList("sections", 10).getCompound(1).getCompound("block_states");
        ListTag upperPalette = upper.getList("palette", 10);
        assertEquals("minecraft:stone", upperPalette.getCompound(PaletteMergeTestAccess.read(upper, 0, 4)).getString("Name"));
        assertEquals("minecraft:air", upperPalette.getCompound(PaletteMergeTestAccess.read(upper, 2, 4)).getString("Name"));
    }

    private static void addSection(CompoundTag chunk, int sectionY, String block) {
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) sectionY);
        CompoundTag states = new CompoundTag();
        ListTag palette = new ListTag();
        CompoundTag state = new CompoundTag();
        state.putString("Name", block);
        palette.add(state);
        states.put("palette", palette);
        section.put("block_states", states);
        chunk.getList("sections", 10).add(section);
    }

    private static final class PaletteMergeTestAccess {
        static int read(CompoundTag tag, int index, int minimumBits) {
            return read(tag, index, minimumBits, 10);
        }

        static int read(CompoundTag tag, int index, int minimumBits, int paletteTag) {
            int size = tag.getList("palette", paletteTag).size();
            if (size == 1) return 0;
            int bits = Math.max(minimumBits, 32 - Integer.numberOfLeadingZeros(size - 1));
            int perLong = 64 / bits;
            long word = tag.getLongArray("data")[index / perLong];
            return (int) ((word >>> (index % perLong * bits)) & ((1L << bits) - 1));
        }
    }
}
