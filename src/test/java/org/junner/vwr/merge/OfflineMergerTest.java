package org.junner.vwr.merge;

import org.junner.vwr.plan.ChunkSelection;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OfflineMergerTest {
    @TempDir Path temp;
    private final RegionStorageInfo info = new RegionStorageInfo("test", Level.OVERWORLD, "chunk");
    private final ChunkPos pos = new ChunkPos(0, 0);

    @Test
    void mergesAndRestoresRegionWithBackup() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        Path generated = Files.createDirectory(temp.resolve("generated"));
        Path poi = Files.createDirectory(temp.resolve("poi"));
        Files.writeString(poi.resolve("r.0.0.mca"), "original poi");
        write(original, "minecraft:stone");
        write(generated, "minecraft:air");
        Path backup = temp.resolve("backup");
        assertEquals(1, OfflineMerger.merge(original, generated, backup, Set.of(new ChunkSelection(0, 0)), 272, 287));
        assertEquals(1, ChunkIntegrityVerifier.verifyMerged(original, generated, backup,
                Set.of(new ChunkSelection(0, 0)), 272, 287, MergeOptions.DEFAULT));
        assertThrows(IOException.class, () -> ChunkIntegrityVerifier.verifyRelit(original, backup, Set.of(new ChunkSelection(0, 0))));
        assertEquals("minecraft:air", read(original).getList("sections", 10).getCompound(0)
                .getCompound("block_states").getList("palette", 10).getCompound(0).getString("Name"));
        Files.writeString(original.resolve("c.0.0.mcc"), "new external chunk data");
        Files.writeString(poi.resolve("r.0.0.mca"), "changed poi");
        OfflineMerger.restore(original, backup);
        assertFalse(Files.exists(original.resolve("c.0.0.mcc")));
        assertFalse(Files.exists(original.resolve("affected-chunks.csv")));
        assertEquals("original poi", Files.readString(poi.resolve("r.0.0.mca")));
        assertEquals("minecraft:stone", read(original).getList("sections", 10).getCompound(0)
                .getCompound("block_states").getList("palette", 10).getCompound(0).getString("Name"));
    }

    @Test
    void importsGeneratedEntitiesAndRestoresTheirRegion() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        write(original, "minecraft:stone");
        Path originalEntities = Files.createDirectory(temp.resolve("entities"));
        // The generated entity directory is a sibling of the generated terrain region.
        Path generatedRoot = Files.createDirectory(temp.resolve("shadow"));
        Path generatedTerrain = Files.createDirectory(generatedRoot.resolve("region"));
        Path shadowEntities = Files.createDirectory(generatedRoot.resolve("entities"));
        write(generatedTerrain, "minecraft:air");
        writeEntity(originalEntities, 50.0);
        writeEntity(shadowEntities, 300.0);
        Path backup = temp.resolve("entity-backup");
        OfflineMerger.merge(original, generatedTerrain, backup, Set.of(new ChunkSelection(0, 0)), 272, 319,
                new MergeOptions(true, true, true, true, true, true));
        assertEquals(2, readEntity(originalEntities).getList("Entities", 10).size());
        Files.writeString(originalEntities.resolve("c.0.0.mcc"), "new external entity data");
        OfflineMerger.restore(original, backup);
        assertFalse(Files.exists(originalEntities.resolve("c.0.0.mcc")));
        assertEquals(1, readEntity(originalEntities).getList("Entities", 10).size());
        assertEquals(50.0, readEntity(originalEntities).getList("Entities", 10).getCompound(0).getList("Pos", 6).getDouble(1));
    }

    @Test
    void updatesAndRestoresReferencesInUnselectedExistingChunks() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        Path generated = Files.createDirectory(temp.resolve("generated"));
        ChunkPos neighbor = new ChunkPos(1, 0);
        write(original, "minecraft:stone");
        writeAt(original, neighbor, chunkAt(neighbor, "minecraft:stone"));
        write(generated, "minecraft:air");
        CompoundTag generatedStart = read(generated);
        CompoundTag structures = new CompoundTag();
        CompoundTag starts = new CompoundTag();
        CompoundTag start = new CompoundTag();
        CompoundTag piece = new CompoundTag();
        piece.putIntArray("BB", new int[]{8, 300, 0, 20, 320, 15});
        ListTag children = new ListTag();
        children.add(piece);
        start.put("Children", children);
        starts.put("test:sky_structure", start);
        structures.put("starts", starts);
        generatedStart.put("structures", structures);
        writeAt(generated, pos, generatedStart);

        Path backup = temp.resolve("backup");
        assertEquals(1, OfflineMerger.merge(original, generated, backup,
                Set.of(new ChunkSelection(0, 0)), 272, 527));
        assertArrayEquals(new long[]{pos.toLong()}, readAt(original, neighbor).getCompound("structures")
                .getCompound("References").getLongArray("test:sky_structure"));
        assertEquals(1, ChunkIntegrityVerifier.verifyMerged(original, generated, backup,
                Set.of(new ChunkSelection(0, 0)), 272, 527, MergeOptions.DEFAULT));
        OfflineMerger.restore(original, backup);
        assertEquals(0, readAt(original, neighbor).getCompound("structures")
                .getCompound("References").getLongArray("test:sky_structure").length);
    }

    @Test
    void backsUpReferenceChangesAcrossRegionBoundaries() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        Path generated = Files.createDirectory(temp.resolve("generated"));
        ChunkPos startPos = new ChunkPos(31, 0);
        ChunkPos neighbor = new ChunkPos(32, 0);
        writeAt(original, startPos, chunkAt(startPos, "minecraft:stone"));
        writeAt(original, neighbor, chunkAt(neighbor, "minecraft:stone"));
        CompoundTag source = chunkAt(startPos, "minecraft:air");
        CompoundTag structures = new CompoundTag();
        CompoundTag starts = new CompoundTag();
        CompoundTag start = new CompoundTag();
        CompoundTag piece = new CompoundTag();
        piece.putIntArray("BB", new int[]{504, 300, 0, 516, 320, 15});
        ListTag children = new ListTag();
        children.add(piece);
        start.put("Children", children);
        starts.put("test:cross_region", start);
        structures.put("starts", starts);
        source.put("structures", structures);
        writeAt(generated, startPos, source);

        Path backup = temp.resolve("backup");
        assertEquals(1, OfflineMerger.merge(original, generated, backup,
                Set.of(new ChunkSelection(31, 0)), 272, 527));
        assertTrue(Files.isRegularFile(backup.resolve("r.1.0.mca")));
        assertArrayEquals(new long[]{startPos.toLong()}, readAt(original, neighbor).getCompound("structures")
                .getCompound("References").getLongArray("test:cross_region"));
        OfflineMerger.restore(original, backup);
        assertEquals(0, readAt(original, neighbor).getCompound("structures")
                .getCompound("References").getLongArray("test:cross_region").length);
    }

    @Test
    void forcedMergeReportsCrossingStructureCoordinates() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        Path generated = Files.createDirectory(temp.resolve("generated"));
        write(original, "minecraft:stone");
        CompoundTag source = chunkAt(pos, "minecraft:air");
        CompoundTag start = new CompoundTag();
        CompoundTag piece = new CompoundTag();
        piece.putIntArray("BB", new int[]{2, 260, 4, 14, 280, 12});
        ListTag children = new ListTag();
        children.add(piece);
        start.put("Children", children);
        CompoundTag structures = new CompoundTag();
        CompoundTag starts = new CompoundTag();
        starts.put("test:crossing", start);
        structures.put("starts", starts);
        source.put("structures", structures);
        writeAt(generated, pos, source);
        MergeOptions forced = new MergeOptions(true, true, true, true, true, false, true);
        Path backup = temp.resolve("backup");
        assertEquals(1, OfflineMerger.merge(original, generated, backup,
                Set.of(new ChunkSelection(0, 0)), 272, 527, forced));
        assertTrue(Files.readString(temp.resolve("vwr-structure-conflicts.csv"))
                .contains("generated,test:crossing,piece_crosses_boundary,0,0,2,260,4,14,280,12"));
        assertFalse(read(original).getCompound("structures").getCompound("starts").contains("test:crossing"));
        assertEquals("minecraft:air", read(original).getList("sections", 10).getCompound(0)
                .getCompound("block_states").getList("palette", 10).getCompound(0).getString("Name"));
        OfflineMerger.restore(original, backup);
        assertEquals("minecraft:stone", read(original).getList("sections", 10).getCompound(0)
                .getCompound("block_states").getList("palette", 10).getCompound(0).getString("Name"));
    }

    @Test
    void crossingStructureFailsBeforeCreatingBackupOrChangingOriginal() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        Path generated = Files.createDirectory(temp.resolve("generated"));
        write(original, "minecraft:stone");
        CompoundTag source = chunkAt(pos, "minecraft:air");
        CompoundTag structures = new CompoundTag();
        CompoundTag starts = new CompoundTag();
        CompoundTag start = new CompoundTag();
        CompoundTag piece = new CompoundTag();
        piece.putIntArray("BB", new int[]{2, 260, 4, 14, 280, 12});
        ListTag children = new ListTag();
        children.add(piece);
        start.put("Children", children);
        starts.put("test:crossing", start);
        structures.put("starts", starts);
        source.put("structures", structures);
        writeAt(generated, pos, source);
        Path backup = temp.resolve("backup");
        assertThrows(IllegalArgumentException.class, () -> OfflineMerger.merge(original, generated, backup,
                Set.of(new ChunkSelection(0, 0)), 272, 527));
        assertFalse(Files.exists(backup));
        assertEquals("minecraft:stone", read(original).getList("sections", 10).getCompound(0)
                .getCompound("block_states").getList("palette", 10).getCompound(0).getString("Name"));
    }

    @Test
    void erosionExpandsToNeighborAndRollbackRestoresBothChunks() throws IOException {
        Path original = Files.createDirectory(temp.resolve("original"));
        Path generated = Files.createDirectory(temp.resolve("generated"));
        ChunkPos neighbor = new ChunkPos(1, 0);
        CompoundTag oldStart = chunkAt(pos, "minecraft:stone");
        CompoundTag oldNeighbor = chunkAt(neighbor, "minecraft:stone");
        addSection(oldStart, 16, "minecraft:stone");
        addSection(oldNeighbor, 16, "minecraft:stone");
        writeAt(original, pos, oldStart);
        writeAt(original, neighbor, oldNeighbor);
        CompoundTag newStart = chunkAt(pos, "minecraft:air");
        CompoundTag newNeighbor = chunkAt(neighbor, "minecraft:air");
        addSection(newStart, 16, "minecraft:gold_block");
        addSection(newNeighbor, 16, "minecraft:gold_block");
        CompoundTag piece = new CompoundTag();
        piece.putIntArray("BB", new int[]{14, 260, 0, 17, 280, 0});
        ListTag children = new ListTag();
        children.add(piece);
        CompoundTag start = new CompoundTag();
        start.put("Children", children);
        CompoundTag starts = new CompoundTag();
        starts.put("test:intrusion", start);
        CompoundTag structures = new CompoundTag();
        structures.put("starts", starts);
        newStart.put("structures", structures);
        writeAt(generated, pos, newStart);
        writeAt(generated, neighbor, newNeighbor);

        ErosionFootprint footprint = ErosionFootprint.scan(original, generated,
                Set.of(new ChunkSelection(0, 0)), 272, 287);
        assertEquals(Set.of(new ChunkSelection(0, 0), new ChunkSelection(1, 0)), footprint.chunks());
        MergeOptions erosion = new MergeOptions(true, true, true, true, true, false, true, true);
        Path backup = temp.resolve("backup");
        assertEquals(2, OfflineMerger.merge(original, generated, backup, footprint, 272, 287, erosion));
        assertTrue(readAt(original, pos).getCompound("structures").getCompound("starts").contains("test:intrusion"));
        assertEquals(2, ChunkIntegrityVerifier.verifyMerged(original, generated, backup,
                footprint.chunks(), 272, 287, erosion, footprint));
        assertEquals("minecraft:gold_block", blockAt(readAt(original, neighbor), 16, 4, 0, 0));
        assertEquals("minecraft:stone", blockAt(readAt(original, neighbor), 16, 4, 2, 0));
        assertEquals("minecraft:stone", blockAt(readAt(original, neighbor), 17, 0, 0, 0));
        assertEquals("minecraft:stone", blockAt(readAt(original, neighbor), 17, 0, 2, 0));
        assertEquals("minecraft:air", blockAt(readAt(original, pos), 17, 0, 2, 0));
        OfflineMerger.restore(original, backup);
        assertEquals("minecraft:stone", blockAt(readAt(original, neighbor), 16, 4, 0, 0));
        assertFalse(readAt(original, pos).getCompound("structures").getCompound("starts").contains("test:intrusion"));
    }

    private static String blockAt(CompoundTag chunk, int sectionY, int localY, int localX, int localZ) {
        for (net.minecraft.nbt.Tag tag : chunk.getList("sections", 10)) {
            CompoundTag section = (CompoundTag) tag;
            if (section.getByte("Y") != sectionY) continue;
            CompoundTag states = section.getCompound("block_states");
            ListTag palette = states.getList("palette", 10);
            if (palette.size() == 1) return palette.getCompound(0).getString("Name");
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            int index = localY * 256 + localZ * 16 + localX;
            int perLong = 64 / bits;
            int value = (int) ((states.getLongArray("data")[index / perLong] >>> ((index % perLong) * bits)) & ((1L << bits) - 1));
            return palette.getCompound(value).getString("Name");
        }
        throw new AssertionError("Missing section " + sectionY);
    }

    private static void addSection(CompoundTag chunk, int sectionY, String block) {
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) sectionY);
        CompoundTag states = new CompoundTag();
        ListTag palette = new ListTag();
        CompoundTag state = new CompoundTag();
        state.putString("Name", block);
        palette.add(state);
        states.put("palette", palette);
        section.put("block_states", states);
        chunk.getList("sections", 10).add(section);
    }

    private void writeEntity(Path directory, double y) throws IOException {
        CompoundTag root = new CompoundTag();
        ListTag entities = new ListTag();
        CompoundTag entity = new CompoundTag();
        ListTag position = new ListTag();
        position.add(DoubleTag.valueOf(0.0));
        position.add(DoubleTag.valueOf(y));
        position.add(DoubleTag.valueOf(0.0));
        entity.put("Pos", position);
        entities.add(entity);
        root.put("Entities", entities);
        try (RegionFile region = new RegionFile(info, directory.resolve("r.0.0.mca"), directory, false);
             DataOutputStream output = region.getChunkDataOutputStream(pos)) {
            NbtIo.write(root, output);
        }
    }

    private CompoundTag readEntity(Path directory) throws IOException {
        try (RegionFile region = new RegionFile(info, directory.resolve("r.0.0.mca"), directory, false);
             DataInputStream input = region.getChunkDataInputStream(pos)) {
            return NbtIo.read(input, NbtAccounter.create(64 * 1024 * 1024));
        }
    }

    private void write(Path directory, String block) throws IOException {
        writeAt(directory, pos, chunkAt(pos, block));
    }

    private CompoundTag chunkAt(ChunkPos position, String block) {
        CompoundTag chunk = new CompoundTag();
        chunk.putInt("xPos", position.x);
        chunk.putInt("zPos", position.z);
        chunk.putString("Status", "minecraft:full");
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) 17);
        CompoundTag states = new CompoundTag();
        ListTag palette = new ListTag();
        CompoundTag state = new CompoundTag();
        state.putString("Name", block);
        palette.add(state);
        states.put("palette", palette);
        section.put("block_states", states);
        ListTag sections = new ListTag();
        sections.add(section);
        chunk.put("sections", sections);
        return chunk;
    }

    private void writeAt(Path directory, ChunkPos position, CompoundTag chunk) throws IOException {
        try (RegionFile region = new RegionFile(info, directory.resolve(regionName(position)), directory, false);
             DataOutputStream output = region.getChunkDataOutputStream(position)) {
            NbtIo.write(chunk, output);
        }
    }

    private CompoundTag read(Path directory) throws IOException {
        return readAt(directory, pos);
    }

    private CompoundTag readAt(Path directory, ChunkPos position) throws IOException {
        try (RegionFile region = new RegionFile(info, directory.resolve(regionName(position)), directory, false);
             DataInputStream input = region.getChunkDataInputStream(position)) {
            assertNotNull(input);
            return NbtIo.read(input, NbtAccounter.create(64 * 1024 * 1024));
        }
    }

    private static String regionName(ChunkPos position) {
        return "r." + Math.floorDiv(position.x, 32) + "." + Math.floorDiv(position.z, 32) + ".mca";
    }
}
