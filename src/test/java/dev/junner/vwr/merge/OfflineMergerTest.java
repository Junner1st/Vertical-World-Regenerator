package dev.junner.vwr.merge;

import dev.junner.vwr.plan.ChunkSelection;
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
        assertThrows(IOException.class, () -> ChunkIntegrityVerifier.verifyRelit(original, Set.of(new ChunkSelection(0, 0))));
        assertEquals("minecraft:air", read(original).getList("sections", 10).getCompound(0)
                .getCompound("block_states").getList("palette", 10).getCompound(0).getString("Name"));
        Files.writeString(poi.resolve("r.0.0.mca"), "changed poi");
        OfflineMerger.restore(original, backup);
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
        OfflineMerger.restore(original, backup);
        assertEquals(1, readEntity(originalEntities).getList("Entities", 10).size());
        assertEquals(50.0, readEntity(originalEntities).getList("Entities", 10).getCompound(0).getList("Pos", 6).getDouble(1));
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
        CompoundTag chunk = new CompoundTag();
        chunk.putInt("xPos", 0);
        chunk.putInt("zPos", 0);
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
        try (RegionFile region = new RegionFile(info, directory.resolve("r.0.0.mca"), directory, false);
             DataOutputStream output = region.getChunkDataOutputStream(pos)) {
            NbtIo.write(chunk, output);
        }
    }

    private CompoundTag read(Path directory) throws IOException {
        try (RegionFile region = new RegionFile(info, directory.resolve("r.0.0.mca"), directory, false);
             DataInputStream input = region.getChunkDataInputStream(pos)) {
            assertNotNull(input);
            return NbtIo.read(input, NbtAccounter.create(64 * 1024 * 1024));
        }
    }
}
