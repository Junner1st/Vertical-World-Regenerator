package org.junner.vwr.job;

import org.junner.vwr.VerticalWorldRegenerator;
import org.junner.vwr.plan.RegenerationPlan;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** Finishes lighting and POI consistency after a merged world is reopened. */
@EventBusSubscriber(modid = VerticalWorldRegenerator.MOD_ID)
public final class RelightEvents {
    private static GenerationManifest job;
    private static Path path;
    private static CompletableFuture<ChunkAccess> active;

    private RelightEvents() {}

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        if (System.getProperty("vwr.shadowManifest") != null) return;
        path = RegenerationPlan.root(event.getServer()).resolve("vwr-job.json");
        if (!Files.isRegularFile(path)) return;
        try {
            GenerationManifest candidate = GenerationManifest.read(path);
            if (candidate.state.equals("merged") || candidate.state.equals("relighting")
                    || candidate.state.equals("relight_paused")) {
                job = candidate;
                if (!job.state.equals("relight_paused")) job.state = "relighting";
                job.write(path);
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read VWR relight job", error);
        }
    }

    public static boolean setPaused(boolean paused) throws IOException {
        if (job == null) return false;
        job.state = paused ? "relight_paused" : "relighting";
        job.write(path);
        return true;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (job == null || job.state.equals("relight_paused")) return;
        MinecraftServer server = event.getServer();
        try {
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(job.dimension)));
            if (level == null) throw new IOException("Merged dimension is unavailable");
            if (active != null) {
                if (!active.isDone()) return;
                active.join().setUnsaved(true);
                active = null;
                job.relit++;
                if (job.relit % 16 == 0) job.write(path);
            }
            if (job.relit == job.chunks.size()) {
                server.saveAllChunks(true, true, false);
                job.state = "verified";
                job.write(path);
                job = null;
                return;
            }
            var position = job.chunks.get(job.relit);
            ChunkAccess chunk = level.getChunk(position.x(), position.z());
            chunk.initializeLightSources();
            var light = level.getChunkSource().getLightEngine();
            active = light.initializeLight(chunk, true).thenCompose(initialized -> light.lightChunk(initialized, false));
        } catch (Exception error) {
            job.state = "failed";
            job.error = "Relighting failed: " + error;
            try { job.write(path); } catch (IOException ignored) {}
            job = null;
            active = null;
        }
    }
}
