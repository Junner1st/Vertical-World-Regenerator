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
                .then(Commands.literal("preview").executes(ctx -> preview(ctx.getSource()))));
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

    private static int preview(CommandSourceStack source) {
        try {
            MinecraftServer server = source.getServer();
            RegenerationPlan plan = RegenerationPlan.load(server);
            ResourceLocation dimension = ResourceLocation.parse(plan.dimension);
            var level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dimension));
            if (level == null) throw new IOException("Dimension is not loaded: " + dimension);
            if (plan.minY < level.getMinBuildHeight() || plan.maxY >= level.getMaxBuildHeight()) {
                throw new IOException("Height must fit " + level.getMinBuildHeight() + " through " + (level.getMaxBuildHeight() - 1));
            }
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
