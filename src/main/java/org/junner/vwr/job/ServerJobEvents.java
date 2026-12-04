package org.junner.vwr.job;

import org.junner.vwr.VerticalWorldRegenerator;
import org.junner.vwr.merge.OfflineMerger;
import org.junner.vwr.merge.MergeOptions;
import org.junner.vwr.merge.ChunkIntegrityVerifier;
import org.junner.vwr.merge.ErosionFootprint;
import org.junner.vwr.plan.RegenerationPlan;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Runs the generation process and offline merge after the original world lock is released. */
@EventBusSubscriber(modid = VerticalWorldRegenerator.MOD_ID)
public final class ServerJobEvents {
    private static Path pendingManifest;
    private static RegenerationPlan pendingPlan;
    private static Path rollbackManifest;
    private static Path retryManifest;

    private ServerJobEvents() {}

    public static void schedule(MinecraftServer server, RegenerationPlan plan, GenerationManifest manifest) throws IOException {
        if (pendingManifest != null || rollbackManifest != null || retryManifest != null) {
            throw new IOException("A VWR operation is already scheduled");
        }
        Path path = RegenerationPlan.root(server).resolve("vwr-job.json");
        if (java.nio.file.Files.exists(path)) {
            GenerationManifest previous = GenerationManifest.read(path);
            if (previous.state.equals("failed") && !previous.backup.isBlank()) {
                throw new IOException("Failed job has a backup; run rollback before starting again");
            }
            if (!previous.state.equals("verified") && !previous.state.equals("failed") && !previous.state.equals("rolled_back")) {
                throw new IOException("Previous VWR job is still active: " + previous.state);
            }
        }
        manifest.write(path);
        pendingPlan = plan;
        pendingManifest = path;
    }

    public static void scheduleRollback(MinecraftServer server) throws IOException {
        if (pendingManifest != null || rollbackManifest != null || retryManifest != null) throw new IOException("A VWR operation is already scheduled");
        Path path = RegenerationPlan.root(server).resolve("vwr-job.json");
        GenerationManifest job = GenerationManifest.read(path);
        if (job.backup.isBlank()) throw new IOException("No VWR backup is available");
        rollbackManifest = path;
    }

    public static void scheduleMergeRetry(MinecraftServer server) throws IOException {
        if (pendingManifest != null || rollbackManifest != null || retryManifest != null) {
            throw new IOException("A VWR operation is already scheduled");
        }
        Path path = RegenerationPlan.root(server).resolve("vwr-job.json");
        if (!java.nio.file.Files.isRegularFile(path)) {
            throw new IOException("No completed shadow generation is available for retry");
        }
        GenerationManifest job = GenerationManifest.read(path);
        if ((!job.state.equals("rolled_back") && !job.state.equals("failed"))
                || job.completed != job.chunks.size() || job.shadow.isBlank()
                || !job.shadow.startsWith(rootName(server) + "_vwr_shadow_")
                || job.shadow.contains("/") || job.shadow.contains("\\")) {
            throw new IOException("No completed shadow generation is available for retry");
        }
        Path root = RegenerationPlan.root(server);
        if (!java.nio.file.Files.isDirectory(root.resolveSibling(job.shadow))) {
            throw new IOException("Generated shadow world is missing");
        }
        if (!job.backup.isBlank() && java.nio.file.Files.exists(Path.of(job.backup))) {
            throw new IOException("An existing backup requires rollback before retry");
        }
        job.backup = "";
        job.error = "";
        job.allowCrossingStructures = true;
        job.structureConflictMode = "force";
        job.state = "retry_pending";
        job.write(path);
        retryManifest = path;
    }

    private static String rootName(MinecraftServer server) {
        return RegenerationPlan.root(server).getFileName().toString();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (System.getProperty("vwr.shadowManifest") != null) return;
        if (retryManifest != null) {
            Path path = retryManifest;
            retryManifest = null;
            try {
                GenerationManifest job = GenerationManifest.read(path);
                Path root = RegenerationPlan.root(event.getServer());
                RegenerationPlan plan = new RegenerationPlan();
                plan.dimension = job.dimension;
                mergeGenerated(path, job, root, root.resolveSibling(job.shadow), plan);
            } catch (Exception error) {
                recordFailure(path, error);
            }
            return;
        }
        if (rollbackManifest != null) {
            Path path = rollbackManifest;
            rollbackManifest = null;
            try {
                GenerationManifest job = GenerationManifest.read(path);
                Path root = RegenerationPlan.root(event.getServer());
                Path backup = Path.of(job.backup).toAbsolutePath().normalize();
                if (!backup.getParent().equals(root) || !backup.getFileName().toString().startsWith("vwr-backup-")) {
                    throw new IOException("Backup path is outside the world directory");
                }
                RegenerationPlan plan = new RegenerationPlan();
                plan.dimension = job.dimension;
                OfflineMerger.restore(plan.dimensionPath(event.getServer()).resolve("region"), backup);
                job.state = "rolled_back";
                job.write(path);
            } catch (Exception error) {
                recordFailure(path, error);
            }
            return;
        }
        if (pendingManifest == null) return;
        Path path = pendingManifest;
        RegenerationPlan plan = pendingPlan;
        pendingManifest = null;
        pendingPlan = null;
        try {
            GenerationManifest manifest = GenerationManifest.read(path);
            Path original = RegenerationPlan.root(event.getServer());
            if (manifest.shadow.isBlank() || manifest.shadow.contains("/") || manifest.shadow.contains("\\")) {
                throw new IOException("Invalid shadow world name");
            }
            Path shadow = original.resolveSibling(manifest.shadow);
            manifest.state = "preparing";
            manifest.write(path);
            ShadowWorld.prepare(original, shadow);
            manifest.state = "generating";
            manifest.write(path);
            Process child = ShadowLauncher.start(shadow.getFileName().toString(), path, original.resolve("vwr-shadow.log"));
            if (!child.waitFor(24, TimeUnit.HOURS)) {
                child.destroyForcibly();
                throw new IOException("Shadow server exceeded the 24-hour limit");
            }
            manifest = GenerationManifest.read(path);
            if (child.exitValue() != 0 || !manifest.state.equals("generated")) {
                throw new IOException("Shadow generation failed; see vwr-shadow.log: " + manifest.error);
            }
            mergeGenerated(path, manifest, original, shadow, plan);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            recordFailure(path, error);
        } catch (Exception error) {
            recordFailure(path, error);
        }
    }

    private static void mergeGenerated(Path path, GenerationManifest manifest, Path original,
                                       Path shadow, RegenerationPlan plan) throws IOException {
        Path backup = original.resolve("vwr-backup-" + System.currentTimeMillis());
        manifest.backup = backup.toString();
        manifest.state = "merging";
        manifest.write(path);
        Path originalRegion = plan.dimensionPath(original).resolve("region");
        Path shadowDimension = originalRegion.startsWith(original) ? shadow.resolve(original.relativize(originalRegion)) : null;
        if (shadowDimension == null) throw new IOException("Dimension path escapes the original world");
        MergeOptions options = new MergeOptions(manifest.overwriteAir, manifest.mergeBiomes, manifest.mergeStructures,
                manifest.mergeBlockEntities, manifest.mergeTicks, manifest.mergeEntities,
                manifest.allowCrossingStructures, "erode".equals(manifest.structureConflictMode));
        ErosionFootprint footprint = options.erodeCrossingStructures()
                ? ErosionFootprint.scan(originalRegion, shadowDimension, manifest.chunks, manifest.minY, manifest.maxY)
                : new ErosionFootprint(java.util.Set.copyOf(manifest.chunks),
                        java.util.Set.copyOf(manifest.chunks), java.util.Map.of());
        if (footprint.chunks().size() != manifest.chunks.size()) {
            manifest.chunks = new java.util.ArrayList<>(new java.util.TreeSet<>(footprint.chunks()));
            manifest.completed = manifest.chunks.size();
            manifest.write(path);
        }
        int merged = OfflineMerger.merge(originalRegion, shadowDimension, backup,
                footprint, manifest.minY, manifest.maxY, options);
        if (merged != manifest.chunks.size()) throw new IOException("Incomplete region merge");
        try {
            int verified = ChunkIntegrityVerifier.verifyMerged(originalRegion, shadowDimension,
                    backup, manifest.chunks, manifest.minY, manifest.maxY, options, footprint);
            if (verified != merged) throw new IOException("Incomplete offline chunk verification");
        } catch (IOException | RuntimeException failure) {
            OfflineMerger.restore(originalRegion, backup);
            throw failure;
        }
        manifest.offlineVerified = true;
        manifest.state = "merged";
        manifest.write(path);
    }

    private static void recordFailure(Path path, Exception error) {
        try {
            GenerationManifest manifest = GenerationManifest.read(path);
            if (!manifest.backup.isBlank() && !java.nio.file.Files.exists(Path.of(manifest.backup))) {
                manifest.state = "rolled_back";
                manifest.backup = "";
            } else {
                manifest.state = "failed";
            }
            manifest.error = error.toString();
            manifest.write(path);
        } catch (IOException ignored) {
            // Leave the original failure visible in the dedicated VWR log.
        }
        try {
            java.nio.file.Files.writeString(path.resolveSibling("vwr-job.log"), error + System.lineSeparator(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // The job manifest remains the primary failure report.
        }
    }
}
