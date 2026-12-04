package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/** Handles the compact, non-crossing-long palette layout used by 1.21.1 chunk sections. */
final class PaletteMerge {
    private PaletteMerge() {}

    static CompoundTag merge(CompoundTag original, CompoundTag generated, int firstY, int lastY,
                             boolean biome, boolean overwriteAir) {
        return merge(original, generated, firstY, lastY, biome, overwriteAir, ignored -> false);
    }

    static CompoundTag merge(CompoundTag original, CompoundTag generated, int firstY, int lastY,
                             boolean biome, boolean overwriteAir, IntPredicate erode) {
        int size = biome ? 64 : 4096;
        int width = biome ? 4 : 16;
        int minimumBits = biome ? 1 : 4;
        List<Tag> palette = new ArrayList<>();
        int[] values = new int[size];
        for (int i = 0; i < size; i++) {
            int y = i / (width * width);
            boolean intrusive = !biome && erode.test(i);
            boolean inside = (y >= firstY && y <= lastY) || intrusive;
            CompoundTag owner = inside ? generated : original;
            ListTag ownerPalette = owner.getList("palette", biome ? Tag.TAG_STRING : Tag.TAG_COMPOUND);
            int index = read(owner, i, minimumBits, ownerPalette.size());
            Tag value = ownerPalette.get(index);
            if (inside && !biome && (!overwriteAir || intrusive) && isAir((CompoundTag) value)) {
                ownerPalette = original.getList("palette", Tag.TAG_COMPOUND);
                value = ownerPalette.get(read(original, i, minimumBits, ownerPalette.size()));
            }
            int destination = palette.indexOf(value);
            if (destination < 0) {
                destination = palette.size();
                palette.add(value.copy());
            }
            values[i] = destination;
        }
        CompoundTag result = new CompoundTag();
        ListTag resultPalette = new ListTag();
        palette.forEach(resultPalette::add);
        result.put("palette", resultPalette);
        if (palette.size() > 1) {
            int bits = Math.max(minimumBits, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            int perLong = 64 / bits;
            long[] data = new long[(size + perLong - 1) / perLong];
            for (int i = 0; i < size; i++) data[i / perLong] |= (long) values[i] << ((i % perLong) * bits);
            result.putLongArray("data", data);
        }
        return result;
    }

    private static boolean isAir(CompoundTag state) {
        String name = state.getString("Name");
        return name.equals("minecraft:air") || name.equals("minecraft:cave_air") || name.equals("minecraft:void_air");
    }

    static boolean isAirAt(CompoundTag section, int index) {
        if (section == null || !section.contains("block_states", Tag.TAG_COMPOUND)) return true;
        CompoundTag states = section.getCompound("block_states");
        ListTag palette = states.getList("palette", Tag.TAG_COMPOUND);
        return isAir(palette.getCompound(read(states, index, 4, palette.size())));
    }

    private static int read(CompoundTag states, int index, int minimumBits, int paletteSize) {
        if (paletteSize == 0) throw new IllegalArgumentException("Empty chunk palette");
        if (paletteSize == 1) return 0;
        int bits = Math.max(minimumBits, 32 - Integer.numberOfLeadingZeros(paletteSize - 1));
        int perLong = 64 / bits;
        long[] data = states.getLongArray("data");
        if (index / perLong >= data.length) {
            throw new IllegalArgumentException("Truncated chunk palette data");
        }
        int value = (int) ((data[index / perLong] >>> ((index % perLong) * bits)) & ((1L << bits) - 1));
        if (value >= paletteSize) throw new IllegalArgumentException("Invalid chunk palette index");
        return value;
    }
}
