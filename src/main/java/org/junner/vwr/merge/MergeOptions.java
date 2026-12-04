package org.junner.vwr.merge;

public record MergeOptions(boolean overwriteAir, boolean mergeBiomes, boolean mergeStructures,
                           boolean mergeBlockEntities, boolean mergeTicks, boolean mergeEntities,
                           boolean allowCrossingStructures) {
    public static final MergeOptions DEFAULT = new MergeOptions(true, true, true, true, true, false, false);

    public MergeOptions(boolean overwriteAir, boolean mergeBiomes, boolean mergeStructures,
                        boolean mergeBlockEntities, boolean mergeTicks, boolean mergeEntities) {
        this(overwriteAir, mergeBiomes, mergeStructures, mergeBlockEntities, mergeTicks, mergeEntities, false);
    }
}
