package dev.junner.vwr.job;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.junner.vwr.plan.ChunkSelection;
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
    public String backup = "";
    public String shadow = "";
    public String state = "pending";
    public String error = "";

    public static GenerationManifest read(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path)) {
            GenerationManifest manifest = GSON.fromJson(reader, GenerationManifest.class);
            if (manifest == null || ResourceLocation.tryParse(manifest.dimension) == null || manifest.chunks == null
                    || manifest.chunks.isEmpty() || manifest.completed < 0 || manifest.completed > manifest.chunks.size() || manifest.minY > manifest.maxY || manifest.relit < 0 || manifest.relit > manifest.chunks.size()) {
                throw new IOException("Invalid VWR generation manifest");
            }
            return manifest;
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
