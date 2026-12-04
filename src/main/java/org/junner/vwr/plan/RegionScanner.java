package org.junner.vwr.plan;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Reads only the 4 KiB location table of each Anvil region file. */
public final class RegionScanner {
    private static final Pattern NAME = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private RegionScanner() {}

    public static Set<ChunkSelection> scan(Path regionDirectory) throws IOException {
        if (!Files.isDirectory(regionDirectory)) {
            return Collections.emptySet();
        }
        Set<ChunkSelection> chunks = new TreeSet<>();
        try (Stream<Path> files = Files.list(regionDirectory)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Matcher name = NAME.matcher(file.getFileName().toString());
                if (!name.matches()) continue;
                int regionX = Integer.parseInt(name.group(1));
                int regionZ = Integer.parseInt(name.group(2));
                long size = Files.size(file);
                if (size == 0) continue;
                byte[] header = new byte[4096];
                try (InputStream input = Files.newInputStream(file)) {
                    if (input.readNBytes(header, 0, header.length) != header.length) {
                        throw new IOException("Truncated region header (" + size + " bytes; expected at least 4096): " + file);
                    }
                }
                ByteBuffer locations = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN);
                for (int slot = 0; slot < 1024; slot++) {
                    int entry = locations.getInt();
                    int sector = entry >>> 8;
                    int count = entry & 255;
                    if (sector == 0 && count == 0) continue;
                    if (sector < 2 || count == 0 || (long) sector * 4096 >= size) {
                        throw new IOException("Invalid chunk location in " + file + " at slot " + slot);
                    }
                    chunks.add(new ChunkSelection(regionX * 32 + slot % 32, regionZ * 32 + slot / 32));
                }
            }
        }
        return chunks;
    }
}
