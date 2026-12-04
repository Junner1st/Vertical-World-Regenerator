package org.junner.vwr.job;

import org.junner.vwr.plan.ChunkSelection;

import java.util.Comparator;

public final class MortonOrder {
    private MortonOrder() {}

    public static final Comparator<ChunkSelection> COMPARATOR = (left, right) ->
            Long.compareUnsigned(code(left), code(right));

    public static long code(ChunkSelection chunk) {
        long x = zigzag(chunk.x());
        long z = zigzag(chunk.z());
        long result = 0;
        for (int bit = 0; bit < 32; bit++) {
            result |= ((x >>> bit) & 1L) << (2 * bit);
            result |= ((z >>> bit) & 1L) << (2 * bit + 1);
        }
        return result;
    }

    private static long zigzag(int value) {
        return ((long) value << 1 ^ value >> 31) & 0xffffffffL;
    }
}
