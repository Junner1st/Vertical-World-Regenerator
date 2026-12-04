package dev.junner.vwr.merge;

public record MergeOptions(boolean overwriteAir, boolean mergeBiomes, boolean mergeStructures,
                           boolean mergeBlockEntities, boolean mergeTicks, boolean mergeEntities) {
    public static final MergeOptions DEFAULT = new MergeOptions(true, true, true, true, true, false);
}
