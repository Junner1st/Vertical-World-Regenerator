package dev.junner.vwr.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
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

public final class RegenerationPlan {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public String dimension = "minecraft:overworld";
    public String selection = "existing";
    public String csv = "";
    public int minY = 272;
    public int maxY = 527;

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
        ResourceLocation id = ResourceLocation.tryParse(dimension);
        if (id == null || minY > maxY || !Set.of("existing", "csv").contains(selection)) {
            throw new IllegalArgumentException("Invalid VWR plan");
        }
    }

    public Path dimensionPath(MinecraftServer server) {
        ResourceLocation id = ResourceLocation.parse(dimension);
        Path root = root(server);
        if (id.equals(Level.OVERWORLD.location())) return root;
        if (id.equals(Level.NETHER.location())) return root.resolve("DIM-1");
        if (id.equals(Level.END.location())) return root.resolve("DIM1");
        return root.resolve("dimensions").resolve(id.getNamespace()).resolve(id.getPath());
    }

    public Set<ChunkSelection> selectedChunks(MinecraftServer server) throws IOException {
        Path root = root(server);
        Path region = dimensionPath(server).resolve("region");
        Set<ChunkSelection> existing = FullChunkScanner.scan(region, RegionScanner.scan(region));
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
