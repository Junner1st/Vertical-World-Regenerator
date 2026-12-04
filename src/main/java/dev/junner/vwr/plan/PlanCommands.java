package dev.junner.vwr.plan;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import dev.junner.vwr.VerticalWorldRegenerator;
import dev.junner.vwr.job.GenerationManifest;
import dev.junner.vwr.job.ServerJobEvents;
import dev.junner.vwr.job.ShadowGenerationEvents;
import dev.junner.vwr.job.RelightEvents;
import java.util.ArrayList;
import java.nio.file.Files;

import java.io.IOException;
import java.util.function.Consumer;

@EventBusSubscriber(modid = VerticalWorldRegenerator.MOD_ID)
public final class PlanCommands {
    private PlanCommands() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("vwr").requires(source -> source.hasPermission(2))
                .then(Commands.literal("world").then(Commands.argument("dimension", StringArgumentType.word())
                        .executes(ctx -> update(ctx.getSource(), plan -> plan.dimension = StringArgumentType.getString(ctx, "dimension")))))
                .then(Commands.literal("height").then(Commands.argument("min", IntegerArgumentType.integer())
                        .then(Commands.argument("max", IntegerArgumentType.integer())
                                .executes(ctx -> update(ctx.getSource(), plan -> {
                                    plan.minY = IntegerArgumentType.getInteger(ctx, "min");
                                    plan.maxY = IntegerArgumentType.getInteger(ctx, "max");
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
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("rollback").executes(ctx -> rollback(ctx.getSource())))
                .then(Commands.literal("pause").executes(ctx -> pause(ctx.getSource(), true)))
                .then(Commands.literal("resume").executes(ctx -> pause(ctx.getSource(), false)))
                .then(Commands.literal("verify").executes(ctx -> verify(ctx.getSource()))));
    }

    private static int update(CommandSourceStack source, Consumer<RegenerationPlan> change) {
        try {
            RegenerationPlan plan = RegenerationPlan.load(source.getServer());
            change.accept(plan);
            plan.validate();
            plan.save(source.getServer());
            source.sendSuccess(() -> Component.literal("VWR plan saved."), false);
            return 1;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }

    private static int start(CommandSourceStack source) {
        try {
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
            manifest.minY = plan.minY;
            manifest.maxY = plan.maxY;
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
            if (job.backup.isBlank() || !Files.isDirectory(java.nio.file.Path.of(job.backup))) {
                throw new IOException("Backup is missing");
            }
            RegenerationPlan plan = new RegenerationPlan();
            plan.dimension = job.dimension;
            var existing = RegionScanner.scan(plan.dimensionPath(server).resolve("region"));
            if (!existing.containsAll(job.chunks)) throw new IOException("One or more merged chunks are missing");
            source.sendSuccess(() -> Component.literal("VWR verified " + job.chunks.size()
                    + " chunks; lighting completed and backup is present."), false);
            return 1;
        } catch (IOException error) {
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
                    + job.chunks.size() + " shadow chunks. " + job.error), false);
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
        if (plan.minY < minBuildY || plan.maxY >= maxBuildY) {
            throw new IOException("Height must fit " + minBuildY + " through " + (maxBuildY - 1));
        }
    }

    private static int preview(CommandSourceStack source) {
        try {
            MinecraftServer server = source.getServer();
            RegenerationPlan plan = RegenerationPlan.load(server);
            ResourceLocation dimension = ResourceLocation.parse(plan.dimension);
            var level = selectedLevel(server, plan);
            validateHeight(plan, level.getMinBuildHeight(), level.getMaxBuildHeight());
            int count = plan.selectedChunks(server).size();
            source.sendSuccess(() -> Component.literal("VWR preview: " + count + " chunks in " + dimension
                    + ", Y " + plan.minY + " through " + plan.maxY + " (inclusive)."), false);
            return count;
        } catch (IOException | IllegalArgumentException error) {
            source.sendFailure(Component.literal("VWR: " + error.getMessage()));
            return 0;
        }
    }
}
