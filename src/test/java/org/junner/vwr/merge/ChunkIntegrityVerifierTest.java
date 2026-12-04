package org.junner.vwr.merge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ChunkIntegrityVerifierTest {
    @Test
    void checksBothSidesOfTheHeightBoundary() throws IOException {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag generated = chunk("minecraft:air");
        CompoundTag merged = ChunkNbtMerger.merge(original, generated, 273, 287);
        merged.putBoolean("isLightOn", true);
        CompoundTag heightmaps = new CompoundTag();
        heightmaps.putLongArray("WORLD_SURFACE", new long[]{1L});
        merged.put("Heightmaps", heightmaps);
        ChunkIntegrityVerifier.verifyChunk(original, generated, merged, 273, 287, MergeOptions.DEFAULT, new ChunkPos(0, 0));
        merged.getList("sections", 10).getCompound(0).getCompound("block_states")
                .getList("palette", 10).getCompound(1).putString("Name", "minecraft:dirt");
        assertThrows(IOException.class, () -> ChunkIntegrityVerifier.verifyChunk(original, generated, merged,
                273, 287, MergeOptions.DEFAULT, new ChunkPos(0, 0)));
    }

    @Test
    void detectsAttachmentsLostAfterReload() throws IOException {
        CompoundTag original = chunk("minecraft:stone");
        CompoundTag attachments = new CompoundTag();
        attachments.putString("example:world_data", "saved");
        original.put("neoforge:attachments", attachments);
        CompoundTag current = original.copy();
        ChunkIntegrityVerifier.verifyAttachmentKeys(original, current, new ChunkPos(0, 0));
        current.remove("neoforge:attachments");
        assertThrows(IOException.class, () -> ChunkIntegrityVerifier.verifyAttachmentKeys(original, current, new ChunkPos(0, 0)));
    }

    private static CompoundTag chunk(String block) {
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
        CompoundTag biomes = new CompoundTag();
        ListTag biomePalette = new ListTag();
        biomePalette.add(StringTag.valueOf("minecraft:plains"));
        biomes.put("palette", biomePalette);
        section.put("biomes", biomes);
        ListTag sections = new ListTag();
        sections.add(section);
        chunk.put("sections", sections);
        return chunk;
    }
}
