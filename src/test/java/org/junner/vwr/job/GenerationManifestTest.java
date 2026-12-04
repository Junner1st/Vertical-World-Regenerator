package org.junner.vwr.job;

import org.junner.vwr.plan.ChunkSelection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GenerationManifestTest {
    @TempDir Path temp;

    @Test
    void roundTripsGenerationProgress() throws IOException {
        Path path = temp.resolve("manifest.json");
        GenerationManifest job = new GenerationManifest();
        job.dimension = "minecraft:overworld";
        job.chunks = List.of(new ChunkSelection(-1, 4), new ChunkSelection(0, 0));
        job.completed = 1;
        job.structureConflictMode = "erode";
        job.write(path);
        GenerationManifest restored = GenerationManifest.read(path);
        assertEquals(1, restored.completed);
        assertEquals(job.chunks, restored.chunks);
        assertEquals("minecraft:overworld", restored.dimension);
        assertEquals("erode", restored.structureConflictMode);
    }

    @Test
    void nearbyChunksSortBeforeDistantChunks() {
        assertTrue(MortonOrder.COMPARATOR.compare(new ChunkSelection(1, -1), new ChunkSelection(100, 100)) < 0);
    }

    @Test
    void rejectsMalformedOrIncompleteManifest() throws IOException {
        Path path = temp.resolve("manifest.json");
        Files.writeString(path, "{broken");
        assertThrows(IOException.class, () -> GenerationManifest.read(path));
        Files.writeString(path, "{\"dimension\":null,\"chunks\":[{\"x\":0,\"z\":0}]}");
        assertThrows(IOException.class, () -> GenerationManifest.read(path));
    }
}
