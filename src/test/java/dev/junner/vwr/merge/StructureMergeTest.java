package dev.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StructureMergeTest {
    @Test
    void importsSkyStartAndFiltersReferences() {
        CompoundTag original = chunkWithStructure("vwr:ground", 40, 60, 1L);
        CompoundTag generated = chunkWithStructure("vwr:sky", 300, 320, 2L);
        StructureMerge.merge(original, generated, 272, 527,
                Map.of("vwr:sky", Set.of(2L)), Map.of());
        CompoundTag structures = original.getCompound("structures");
        assertTrue(structures.getCompound("starts").contains("vwr:ground"));
        assertTrue(structures.getCompound("starts").contains("vwr:sky"));
        assertArrayEquals(new long[]{2L}, structures.getCompound("References").getLongArray("vwr:sky"));
    }

    @Test
    void rejectsCrossingStructure() {
        CompoundTag crossing = chunkWithStructure("vwr:crossing", 260, 280, 1L);
        assertThrows(IllegalArgumentException.class, () -> StructureMerge.startsInside(crossing, 272, 527));
    }

    private static CompoundTag chunkWithStructure(String id, int low, int high, long reference) {
        CompoundTag chunk = new CompoundTag();
        CompoundTag structures = new CompoundTag();
        CompoundTag starts = new CompoundTag();
        CompoundTag start = new CompoundTag();
        ListTag pieces = new ListTag();
        CompoundTag piece = new CompoundTag();
        piece.putIntArray("BB", new int[]{0, low, 0, 15, high, 15});
        pieces.add(piece);
        start.put("Children", pieces);
        starts.put(id, start);
        structures.put("starts", starts);
        CompoundTag references = new CompoundTag();
        references.putLongArray(id, new long[]{reference});
        structures.put("References", references);
        chunk.put("structures", structures);
        return chunk;
    }
}
