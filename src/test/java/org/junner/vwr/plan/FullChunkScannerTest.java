package org.junner.vwr.plan;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FullChunkScannerTest {
    @TempDir Path regionDirectory;

    @Test
    void excludesIncompleteProtoChunks() throws IOException {
        RegionStorageInfo info = new RegionStorageInfo("test", Level.OVERWORLD, "chunk");
        try (RegionFile region = new RegionFile(info, regionDirectory.resolve("r.0.0.mca"), regionDirectory, false)) {
            write(region, 0, "minecraft:full");
            write(region, 1, "minecraft:structure_starts");
        }
        Set<ChunkSelection> allocated = RegionScanner.scan(regionDirectory);
        assertEquals(Set.of(new ChunkSelection(0, 0), new ChunkSelection(1, 0)), allocated);
        List<Integer> progress = new ArrayList<>();
        assertEquals(Set.of(new ChunkSelection(0, 0)), FullChunkScanner.scan(regionDirectory, allocated, progress::add));
        assertEquals(List.of(1, 2), progress);
    }

    private void write(RegionFile region, int x, String status) throws IOException {
        CompoundTag tag = new CompoundTag();
        tag.putString("Status", status);
        tag.putInt("xPos", x);
        tag.putInt("zPos", 0);
        try (DataOutputStream output = region.getChunkDataOutputStream(new ChunkPos(x, 0))) {
            NbtIo.write(tag, output);
        }
    }
}
