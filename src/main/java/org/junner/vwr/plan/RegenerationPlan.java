package org.junner.vwr.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntConsumer;

public final class RegenerationPlan {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public String dimension = "minecraft:overworld";
    public String selection = "existing";
    public String csv = "";
    public Regeneration regeneration = new Regeneration();
    public Performance performance = new Performance();
    public Safety safety = new Safety();

    public static final class Regeneration {
        @SerializedName("min_y") public Integer minY;
        @SerializedName("max_y") public Integer maxY;
        @SerializedName("height_selected") public boolean heightSelected;
        public String strategy = "shadow_world";
        @SerializedName("structure_conflict_mode") public String structureConflictMode = "fail";
        @SerializedName("overwrite_air") public boolean overwriteAir = true;
        @SerializedName("merge_biomes") public boolean mergeBiomes = true;
        @SerializedName("merge_structures") public boolean mergeStructures = true;
        @SerializedName("merge_block_entities") public boolean mergeBlockEntities = true;
        @SerializedName("merge_entities") public boolean mergeEntities = false;
        @SerializedName("merge_ticks") public boolean mergeTicks = true;
        @SerializedName("rebuild_heightmaps") public boolean rebuildHeightmaps = true;
        @SerializedName("rebuild_lighting") public boolean rebuildLighting = true;
        @SerializedName("rebuild_poi") public boolean rebuildPoi = true;
    }

    public static final class Performance {
        @SerializedName("max_inflight_chunks") public int maxInflightChunks = 64;
        @SerializedName("generation_order") public String generationOrder = "morton";
        @SerializedName("adaptive_concurrency") public boolean adaptiveConcurrency = true;
    }

    public static final class Safety {
        public boolean backup = true;
        @SerializedName("maintenance_mode") public boolean maintenanceMode = true;
        @SerializedName("verify_after_merge") public boolean verifyAfterMerge = true;
        @SerializedName("checkpoint_interval_seconds") public int checkpointIntervalSeconds = 30;
    }

    public static Path root(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    public static RegenerationPlan load(MinecraftServer server) throws IOException {
        Path file = root(server).resolve("vwr-plan.json");
        if (!Files.exists(file)) return new RegenerationPlan();
        try (Reader reader = Files.newBufferedReader(file)) {
            RegenerationPlan plan = GSON.fromJson(reader, RegenerationPlan.class);
            if (plan == null) throw new IOException("Empty VWR plan");
            plan.validate();
            return plan;
        } catch (JsonParseException error) {
            throw new IOException("Invalid VWR plan JSON", error);
        }
    }

    public void save(MinecraftServer server) throws IOException {
        validate();
        Path file = root(server).resolve("vwr-plan.json");
        try (Writer writer = Files.newBufferedWriter(file)) {
            GSON.toJson(this, writer);
        }
    }

    public void validate() {
        ResourceLocation id = dimension == null ? null : ResourceLocation.tryParse(dimension);
        if (id == null || regeneration == null || performance == null || safety == null
                || (regeneration.minY == null) != (regeneration.maxY == null)
                || (regeneration.minY != null && regeneration.minY > regeneration.maxY)
                || (!"existing".equals(selection) && !"csv".equals(selection))
                || (selection.equals("csv") && (csv == null || csv.isBlank()))
                || !"shadow_world".equals(regeneration.strategy)
                || (!"fail".equals(regeneration.structureConflictMode)
                    && !"force".equals(regeneration.structureConflictMode)
                    && !"erode".equals(regeneration.structureConflictMode))
                || ("erode".equals(regeneration.structureConflictMode) && !regeneration.mergeStructures)
                || !"morton".equals(performance.generationOrder)
                || performance.maxInflightChunks < 1 || performance.maxInflightChunks > 64
                || safety.checkpointIntervalSeconds < 1 || safety.checkpointIntervalSeconds > 3600
                || !safety.backup || !safety.maintenanceMode || !safety.verifyAfterMerge
                || !regeneration.rebuildHeightmaps || !regeneration.rebuildLighting || !regeneration.rebuildPoi
) {
            throw new IllegalArgumentException("Invalid or unsupported VWR plan settings");
        }
    }

    public void requireHeightRange() {
        if (!regeneration.heightSelected || regeneration.minY == null) {
            throw new IllegalArgumentException("Set height with /vwr height <min_y> <max_y> before preview or start");
        }
    }

    public Path dimensionPath(MinecraftServer server) {
        return dimensionPath(root(server));
    }

    public Path dimensionPath(Path root) {
        ResourceLocation id = ResourceLocation.parse(dimension);
        if (id.equals(Level.OVERWORLD.location())) return root;
        if (id.equals(Level.NETHER.location())) return root.resolve("DIM-1");
        if (id.equals(Level.END.location())) return root.resolve("DIM1");
        return root.resolve("dimensions").resolve(id.getNamespace()).resolve(id.getPath());
    }

    public Set<ChunkSelection> selectedChunks(MinecraftServer server) throws IOException {
        return selectedChunks(root(server), ignored -> {}, ignored -> {});
    }

    public Set<ChunkSelection> selectedChunks(Path root, IntConsumer total, IntConsumer progress) throws IOException {
        Path region = dimensionPath(root).resolve("region");
        Set<ChunkSelection> allocated = RegionScanner.scan(region);
        total.accept(allocated.size());
        Set<ChunkSelection> existing = FullChunkScanner.scan(region, allocated, progress);
        if (selection.equals("existing")) return existing;
        Path file = root.resolve(csv).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) throw new IOException("CSV must be a file inside the world directory");
        Set<ChunkSelection> selected = new TreeSet<>();
        int lineNumber = 0;
        for (String line : Files.readAllLines(file)) {
            lineNumber++;
            if (line.isBlank() || line.strip().startsWith("#") || line.strip().equalsIgnoreCase("x,z")) continue;
            String[] columns = line.split(",", -1);
            if (columns.length != 2) throw new IOException("Invalid CSV line " + lineNumber);
            try {
                selected.add(new ChunkSelection(Integer.parseInt(columns[0].strip()), Integer.parseInt(columns[1].strip())));
            } catch (NumberFormatException error) {
                throw new IOException("Invalid CSV coordinates at line " + lineNumber, error);
            }
        }
        if (!existing.containsAll(selected)) throw new IOException("CSV includes chunks that do not exist in the selected world");
        return selected;
    }
}
