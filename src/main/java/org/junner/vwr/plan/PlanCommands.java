package org.junner.vwr.plan;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.junner.vwr.VerticalWorldRegenerator;
import org.junner.vwr.job.GenerationManifest;
import org.junner.vwr.job.ServerJobEvents;
import org.junner.vwr.job.ShadowGenerationEvents;
import org.junner.vwr.job.RelightEvents;
import org.junner.vwr.merge.ChunkIntegrityVerifier;
import org.junner.vwr.merge.MergeOptions;
import java.util.ArrayList;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import java.io.IOException;
import java.util.function.Consumer;

@EventBusSubscriber(modid = VerticalWorldRegenerator.MOD_ID)
public final class PlanCommands {
    private static PreviewScan previewScan;

    private static final class PreviewScan {
        final FileTime planModified;
        final String dimension;
        final int minY;
        final int maxY;
        volatile int scanned;
        volatile int total = -1;
        volatile int selected;
        volatile String error;
        volatile boolean done;

        PreviewScan(FileTime planModified, RegenerationPlan plan) {
            this.planModified = planModified;
            this.dimension = plan.dimension;
            this.minY = plan.regeneration.minY;
            this.maxY = plan.regeneration.maxY;
        }
    }

    private PlanCommands() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("vwr").requires(source -> source.hasPermission(2))
                .then(Commands.literal("world").then(Commands.argument("dimension", ResourceLocationArgument.id())
                        .executes(ctx -> update(ctx.getSource(), plan -> plan.dimension = ResourceLocationArgument.getId(ctx, "dimension").toString()))))
                .then(Commands.literal("height").then(Commands.argument("min", IntegerArgumentType.integer())
                        .then(Commands.argument("max", IntegerArgumentType.integer())
                                .executes(ctx -> update(ctx.getSource(), plan -> {
                                    plan.regeneration.minY = IntegerArgumentType.getInteger(ctx, "min");
                                    plan.regeneration.maxY = IntegerArgumentType.getInteger(ctx, "max");
                                    plan.regeneration.heightSelected = true;
                                })))))
                .then(Commands.literal("selection")
                        .then(Commands.literal("existing").executes(ctx -> update(ctx.getSource(), plan -> {
                            plan.selection = "existing";
                            plan.csv = "";
                        })))
                        .then(Commands.literal("csv").then(Commands.argument("file", StringArgumentType.greedyString())
                                .executes(ctx -> update(ctx.getSource(), plan -> {
                                    plan.selection = "csv";
                                    plan.csv = StringArgumentType.getString(ctx, "file");
                                })))))
                .then(Commands.literal("preview").executes(ctx -> preview(ctx.getSource())))
                .then(Commands.literal("start").executes(ctx -> start(ctx.getSource())))
                .then(Commands.literal("retry").then(Commands.literal("force")
                        .executes(ctx -> retryMerge(ctx.getSource()))))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("rollback").executes(ctx -> rollback(ctx.getSource())))
                .then(Commands.literal("pause").executes(ctx -> pause(ctx.getSource(), true)))
                .then(Commands.literal("resume").executes(ctx -> pause(ctx.getSource(), false)))
                .then(Commands.literal("verify").executes(ctx -> verify(ctx.getSource()))));
    }

    private static int update(CommandSourceStack source, Consumer<RegenerationPlan> change) {
        try {
            if (previewScan != null && !previewScan.done) {
                throw new IOException("Preview scan is running; wait for it to finish before changing the plan");
            }
            RegenerationPlan plan = RegenerationPlan.load(source.getServer());
            change.accept(plan);
            plan.validate();
            plan.save(source.getServer());
            previewScan = null;
            source.sendSuccess(() -> Component.literal("VWR plan saved."), false);
            return 1;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int start(CommandSourceStack source) {
        try {
            if (previewScan != null && !previewScan.done) {
                throw new IOException("Preview scan is running; wait for it to finish before starting");
            }
            MinecraftServer server = source.getServer();
            if (!server.isDedicatedServer()) throw new IOException("VWR requires a dedicated server");
            if (server.getPlayerList().getPlayerCount() != 0) throw new IOException("All players must disconnect before starting");
            RegenerationPlan plan = RegenerationPlan.load(server);
            var level = selectedLevel(server, plan);
            validateHeight(plan, level.getMinBuildHeight(), level.getMaxBuildHeight());
            var chunks = plan.selectedChunks(server);
            if (chunks.isEmpty()) throw new IOException("Selection is empty");
            GenerationManifest manifest = new GenerationManifest();
            manifest.dimension = plan.dimension;
            manifest.minY = plan.regeneration.minY;
            manifest.maxY = plan.regeneration.maxY;
            manifest.maxInflightChunks = plan.performance.maxInflightChunks;
            manifest.adaptiveConcurrency = plan.performance.adaptiveConcurrency;
            manifest.checkpointSeconds = plan.safety.checkpointIntervalSeconds;
            manifest.overwriteAir = plan.regeneration.overwriteAir;
            manifest.mergeBiomes = plan.regeneration.mergeBiomes;
            manifest.mergeStructures = plan.regeneration.mergeStructures;
            manifest.mergeBlockEntities = plan.regeneration.mergeBlockEntities;
            manifest.mergeTicks = plan.regeneration.mergeTicks;
            manifest.mergeEntities = plan.regeneration.mergeEntities;
            manifest.structureConflictMode = plan.regeneration.structureConflictMode;
            manifest.allowCrossingStructures = !"fail".equals(plan.regeneration.structureConflictMode);
            manifest.chunks = new ArrayList<>(chunks);
            manifest.shadow = RegenerationPlan.root(server).getFileName() + "_vwr_shadow_" + System.currentTimeMillis();
            ServerJobEvents.schedule(server, plan, manifest);
            source.sendSuccess(() -> Component.literal("VWR job scheduled for " + chunks.size()
                    + " chunks. The server is stopping for isolated generation and offline merge."), true);
            server.halt(false);
            return 1;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int verify(CommandSourceStack source) {
        try {
            MinecraftServer server = source.getServer();
            var file = RegenerationPlan.root(server).resolve("vwr-job.json");
            GenerationManifest job = GenerationManifest.read(file);
            if (!job.state.equals("verified") || job.relit != job.chunks.size()) {
                throw new IOException("Job has not finished verification: " + job.state);
            }
            var root = RegenerationPlan.root(server);
            var backup = java.nio.file.Path.of(job.backup).toAbsolutePath().normalize();
            if (!backup.getParent().equals(root) || !Files.isDirectory(backup)) {
                throw new IOException("Backup is missing or outside the world directory");
            }
            if (job.shadow.isBlank() || job.shadow.contains("/") || job.shadow.contains("\\")) {
                throw new IOException("Invalid shadow world name");
            }
            RegenerationPlan plan = new RegenerationPlan();
            plan.dimension = job.dimension;
            var currentRegion = plan.dimensionPath(server).resolve("region");
            server.saveAllChunks(true, true, false);
            int verified = ChunkIntegrityVerifier.verifyRelit(currentRegion, backup, job.chunks);
            source.sendSuccess(() -> Component.literal("VWR verified " + verified
                    + " relit chunks. Offline comparison: " + (job.offlineVerified ? "passed" : "not recorded") + "."), false);
            return 1;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int retryMerge(CommandSourceStack source) {
        try {
            MinecraftServer server = source.getServer();
            if (!server.isDedicatedServer() || server.getPlayerList().getPlayerCount() != 0) {
                throw new IOException("Forced merge requires a dedicated server with no connected players");
            }
            ServerJobEvents.scheduleMergeRetry(server);
            source.sendSuccess(() -> Component.literal("VWR forced merge scheduled using the completed shadow world."
                    + " The server is stopping; crossing structures will be reported in vwr-structure-conflicts.csv."), true);
            server.halt(false);
            return 1;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int pause(CommandSourceStack source, boolean paused) {
        try {
            if (!ShadowGenerationEvents.setPaused(paused) && !RelightEvents.setPaused(paused)) {
                throw new IOException("No active generation or relight job on this server");
            }
            source.sendSuccess(() -> Component.literal("VWR job " + (paused ? "paused" : "resumed") + "."), true);
            return 1;
        } catch (IOException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int rollback(CommandSourceStack source) {
        try {
            MinecraftServer server = source.getServer();
            if (!server.isDedicatedServer() || server.getPlayerList().getPlayerCount() != 0) {
                throw new IOException("Rollback requires a dedicated server with no connected players");
            }
            ServerJobEvents.scheduleRollback(server);
            source.sendSuccess(() -> Component.literal("VWR rollback scheduled. The server is stopping to restore the backup."), true);
            server.halt(false);
            return 1;
        } catch (IOException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int status(CommandSourceStack source) {
        try {
            var file = RegenerationPlan.root(source.getServer()).resolve("vwr-job.json");
            if (!Files.isRegularFile(file)) throw new IOException("No VWR job has been started");
            GenerationManifest job = GenerationManifest.read(file);
            source.sendSuccess(() -> Component.literal("VWR " + job.state + ": " + job.completed + "/"
                    + job.chunks.size() + " shadow chunks, " + job.relit + "/"
                    + job.chunks.size() + " relit chunks. " + job.error), false);
            return 1;
        } catch (IOException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static net.minecraft.server.level.ServerLevel selectedLevel(MinecraftServer server, RegenerationPlan plan) throws IOException {
        ResourceLocation dimension = ResourceLocation.parse(plan.dimension);
        var level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dimension));
        if (level == null) throw new IOException("Dimension is not loaded: " + dimension);
        return level;
    }

    private static void validateHeight(RegenerationPlan plan, int minBuildY, int maxBuildY) throws IOException {
        plan.requireHeightRange();
        if (plan.regeneration.minY < minBuildY || plan.regeneration.maxY >= maxBuildY) {
            throw new IOException("Height must fit " + minBuildY + " through " + (maxBuildY - 1));
        }
    }

    private static int preview(CommandSourceStack source) {
        try {
            MinecraftServer server = source.getServer();
            if (previewScan != null && !previewScan.done) {
                return showPreview(source, previewScan);
            }
            RegenerationPlan plan = RegenerationPlan.load(server);
            ResourceLocation dimension = ResourceLocation.parse(plan.dimension);
            var level = selectedLevel(server, plan);
            validateHeight(plan, level.getMinBuildHeight(), level.getMaxBuildHeight());
            Path root = RegenerationPlan.root(server);
            Path file = root.resolve("vwr-plan.json");
            FileTime modified = Files.exists(file) ? Files.getLastModifiedTime(file) : null;
            if (previewScan != null && java.util.Objects.equals(previewScan.planModified, modified)) {
                return showPreview(source, previewScan);
            }
            PreviewScan scan = new PreviewScan(modified, plan);
            previewScan = scan;
            Thread worker = new Thread(() -> {
                try {
                    var selected = plan.selectedChunks(root, count -> scan.total = count,
                            count -> scan.scanned = count);
                    scan.selected = selected.size();
                } catch (IOException | RuntimeException error) {
                    scan.error = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                } finally {
                    scan.done = true;
                }
            }, "VWR preview scanner");
            worker.setDaemon(true);
            worker.start();
            source.sendSuccess(() -> Component.literal("VWR preview scan started for " + dimension
                    + ". Run /vwr preview again to check progress."), false);
            return 1;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int showPreview(CommandSourceStack source, PreviewScan scan) {
        if (!scan.done) {
            String progress = scan.total < 0 ? "reading region headers"
                    : "checking full chunks: " + scan.scanned + "/" + scan.total
                    + " (" + (scan.total == 0 ? 100 : 100L * scan.scanned / scan.total) + "%)";
            source.sendSuccess(() -> Component.literal("VWR preview scanning " + scan.dimension + ": "
                    + progress + ". Run /vwr preview again to check progress."), false);
            return 1;
        } else if (scan.error != null) {
            source.sendFailure(Component.literal("VWR preview failed: " + scan.error));
            previewScan = null;
            return 0;
        } else {
            source.sendSuccess(() -> Component.literal("VWR preview: " + scan.selected + " chunks in "
                    + scan.dimension + ", Y " + scan.minY + " through " + scan.maxY + " (inclusive)."), false);
            return 1;
        }
    }
}
