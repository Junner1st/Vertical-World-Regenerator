package org.junner.vwr.job;

import org.junner.vwr.VerticalWorldRegenerator;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.file.Path;

/** Runs only in a separately launched shadow server selected by a JVM property. */
@EventBusSubscriber(modid = VerticalWorldRegenerator.MOD_ID)
public final class ShadowGenerationEvents {
    private static Path manifestPath;
    private static GenerationManifest manifest;
    private static long lastCheckpoint;

    private ShadowGenerationEvents() {}

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        String configured = System.getProperty("vwr.shadowManifest");
        if (configured == null) return;
        MinecraftServer server = event.getServer();
        if (!server.isDedicatedServer()) throw new IllegalStateException("VWR shadow generation requires a dedicated server");
        try {
            manifestPath = Path.of(configured).toAbsolutePath().normalize();
            manifest = GenerationManifest.read(manifestPath);
            manifest.chunks.sort(MortonOrder.COMPARATOR);
            if (!manifest.state.equals("generation_paused")) manifest.state = "generating";
            manifest.write(manifestPath);
            lastCheckpoint = System.nanoTime();
        } catch (IOException error) {
            throw new IllegalStateException("Cannot start VWR shadow generation", error);
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (manifest == null || manifest.state.equals("generation_paused")) return;
        MinecraftServer server = event.getServer();
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(manifest.dimension));
        ServerLevel level = server.getLevel(key);
        if (level == null) {
            fail(server, "Shadow dimension is unavailable: " + manifest.dimension);
            return;
        }
        try {
            int batch = 0;
            while (manifest.completed < manifest.chunks.size() && batch < manifest.maxInflightChunks
                    && (batch == 0 || !manifest.adaptiveConcurrency || event.hasTime())) {
                var position = manifest.chunks.get(manifest.completed);
                level.getChunk(position.x(), position.z());
                manifest.completed++;
                batch++;
            }
            if (System.nanoTime() - lastCheckpoint > manifest.checkpointSeconds * 1_000_000_000L || manifest.completed == manifest.chunks.size()) {
                manifest.write(manifestPath);
                lastCheckpoint = System.nanoTime();
            }
            if (manifest.completed == manifest.chunks.size()) {
                server.saveAllChunks(true, true, false);
                manifest.state = "generated";
                manifest.write(manifestPath);
                manifest = null;
                server.halt(false);
            }
        } catch (Exception error) {
            fail(server, error.toString());
        }
    }

    public static boolean setPaused(boolean paused) throws IOException {
        if (manifest == null) return false;
        manifest.state = paused ? "generation_paused" : "generating";
        manifest.write(manifestPath);
        return true;
    }

    private static void fail(MinecraftServer server, String message) {
        manifest.state = "failed";
        manifest.error = message;
        try {
            manifest.write(manifestPath);
        } catch (IOException ignored) {
            // The parent process treats a missing completion marker as a failed generation.
        }
        manifest = null;
        server.halt(false);
    }
}
