package org.junner.vwr.job;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.junner.vwr.plan.ChunkSelection;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

public final class GenerationManifest {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public String dimension;
    public List<ChunkSelection> chunks = new ArrayList<>();
    public int completed;
    public int minY;
    public int maxY;
    public int relit;
    public int maxInflightChunks = 64;
    public boolean adaptiveConcurrency = true;
    public int checkpointSeconds = 30;
    public boolean overwriteAir = true;
    public boolean mergeBiomes = true;
    public boolean mergeStructures = true;
    public boolean mergeBlockEntities = true;
    public boolean mergeTicks = true;
    public boolean mergeEntities = false;
    public boolean allowCrossingStructures = false;
    public String structureConflictMode = "fail";
    public boolean offlineVerified = false;
    public String backup = "";
    public String shadow = "";
    public String state = "pending";
    public String error = "";

    public static GenerationManifest read(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path)) {
            GenerationManifest manifest = GSON.fromJson(reader, GenerationManifest.class);
            if (manifest == null || manifest.dimension == null || ResourceLocation.tryParse(manifest.dimension) == null
                    || manifest.state == null || manifest.backup == null || manifest.shadow == null || manifest.error == null
                    || manifest.chunks == null
                    || manifest.chunks.isEmpty() || manifest.completed < 0 || manifest.completed > manifest.chunks.size() || manifest.minY > manifest.maxY || manifest.relit < 0 || manifest.relit > manifest.chunks.size()
                    || manifest.maxInflightChunks < 1 || manifest.maxInflightChunks > 64
                    || (!"fail".equals(manifest.structureConflictMode)
                        && !"force".equals(manifest.structureConflictMode)
                        && !"erode".equals(manifest.structureConflictMode))
                    || manifest.checkpointSeconds < 1 || manifest.checkpointSeconds > 3600) {
                throw new IOException("Invalid VWR generation manifest");
            }
            return manifest;
        } catch (JsonParseException error) {
            throw new IOException("Invalid VWR generation manifest JSON", error);
        }
    }

    public void write(Path path) throws IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temporary)) {
            GSON.toJson(this, writer);
        }
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
