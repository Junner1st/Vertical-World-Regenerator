package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EntityNbtMergerTest {
    @Test
    void retainsOriginalEntitiesAndImportsOnlySkyEntities() {
        CompoundTag original = chunkWithEntities(50.0);
        CompoundTag generated = chunkWithEntities(300.0, 20.0);
        CompoundTag result = EntityNbtMerger.merge(original, generated, 272, 527);
        ListTag entities = result.getList("Entities", 10);
        assertEquals(2, entities.size());
        assertEquals(50.0, entities.getCompound(0).getList("Pos", 6).getDouble(1));
        assertEquals(300.0, entities.getCompound(1).getList("Pos", 6).getDouble(1));
    }

    private static CompoundTag chunkWithEntities(double... heights) {
        CompoundTag root = new CompoundTag();
        ListTag entities = new ListTag();
        for (double y : heights) {
            CompoundTag entity = new CompoundTag();
            ListTag pos = new ListTag();
            pos.add(DoubleTag.valueOf(0.0));
            pos.add(DoubleTag.valueOf(y));
            pos.add(DoubleTag.valueOf(0.0));
            entity.put("Pos", pos);
            entities.add(entity);
        }
        root.put("Entities", entities);
        return root;
    }
}
