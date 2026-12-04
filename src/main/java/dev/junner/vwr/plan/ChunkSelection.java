package dev.junner.vwr.plan;

public record ChunkSelection(int x, int z) implements Comparable<ChunkSelection> {
    @Override
    public int compareTo(ChunkSelection other) {
        int byX = Integer.compare(x, other.x);
        return byX != 0 ? byX : Integer.compare(z, other.z);
    }
}
