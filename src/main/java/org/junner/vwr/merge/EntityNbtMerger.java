package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Keeps original entities and optionally imports generated entities in the selected height range. */
final class EntityNbtMerger {
    private EntityNbtMerger() {}

    static CompoundTag merge(CompoundTag original, CompoundTag generated, int minY, int maxY) {
        CompoundTag result = original == null ? generated.copy() : original.copy();
        ListTag entities = original == null ? new ListTag() : original.getList("Entities", Tag.TAG_COMPOUND).copy();
        for (Tag entry : generated.getList("Entities", Tag.TAG_COMPOUND)) {
            CompoundTag entity = (CompoundTag) entry;
            ListTag position = entity.getList("Pos", Tag.TAG_DOUBLE);
            if (position.size() < 3) throw new IllegalArgumentException("Generated entity has no position");
            double y = position.getDouble(1);
            if (y >= minY && y < maxY + 1.0) entities.add(entity.copy());
        }
        result.put("Entities", entities);
        return result;
    }
}
