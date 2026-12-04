package org.junner.vwr.merge;

public record MergeOptions(boolean overwriteAir, boolean mergeBiomes, boolean mergeStructures,
                           boolean mergeBlockEntities, boolean mergeTicks, boolean mergeEntities,
                           boolean allowCrossingStructures, boolean erodeCrossingStructures) {
    public static final MergeOptions DEFAULT = new MergeOptions(true, true, true, true, true, false, false, false);

    public MergeOptions(boolean overwriteAir, boolean mergeBiomes, boolean mergeStructures,
                        boolean mergeBlockEntities, boolean mergeTicks, boolean mergeEntities,
                        boolean allowCrossingStructures) {
        this(overwriteAir, mergeBiomes, mergeStructures, mergeBlockEntities, mergeTicks, mergeEntities,
                allowCrossingStructures, false);
    }

    public MergeOptions(boolean overwriteAir, boolean mergeBiomes, boolean mergeStructures,
                        boolean mergeBlockEntities, boolean mergeTicks, boolean mergeEntities) {
        this(overwriteAir, mergeBiomes, mergeStructures, mergeBlockEntities, mergeTicks, mergeEntities, false, false);
    }
}
