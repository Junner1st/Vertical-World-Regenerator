package org.junner.vwr.plan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionScannerTest {
    @TempDir Path directory;

    @Test
    void readsNegativeRegionCoordinatesAndLocationSlots() throws IOException {
        byte[] region = new byte[3 * 4096];
        ByteBuffer.wrap(region).putInt(0, 0x00000201).putInt(4 * 127, 0x00000201);
        Files.write(directory.resolve("r.-2.3.mca"), region);
        assertEquals(Set.of(new ChunkSelection(-64, 96), new ChunkSelection(-33, 99)),
                RegionScanner.scan(directory));
    }

    @Test
    void acceptsAnUnpaddedFinalSector() throws IOException {
        byte[] region = new byte[2 * 4096 + 100];
        ByteBuffer.wrap(region).putInt(0x00000201);
        Files.write(directory.resolve("r.0.0.mca"), region);
        assertEquals(Set.of(new ChunkSelection(0, 0)), RegionScanner.scan(directory));
    }

    @Test
    void rejectsCorruptLocationTable() throws IOException {
        byte[] region = new byte[8192];
        ByteBuffer.wrap(region).putInt(0x00000401);
        Files.write(directory.resolve("r.0.0.mca"), region);
        assertThrows(IOException.class, () -> RegionScanner.scan(directory));
    }

    @Test
    void ignoresEmptyRegionPlaceholders() throws IOException {
        Files.createFile(directory.resolve("r.8.19.mca"));
        assertEquals(Set.of(), RegionScanner.scan(directory));
    }

    @Test
    void reportsTheSizeOfAPartialHeader() throws IOException {
        Files.write(directory.resolve("r.8.19.mca"), new byte[100]);
        IOException error = assertThrows(IOException.class, () -> RegionScanner.scan(directory));
        assertTrue(error.getMessage().contains("100 bytes"));
    }
}
