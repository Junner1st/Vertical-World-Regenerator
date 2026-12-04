package dev.junner.vwr.job;

import dev.junner.vwr.VerticalWorldRegenerator;
import dev.junner.vwr.plan.RegenerationPlan;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.io.IOException;
import java.nio.file.Files;

/** Keeps players out while a merged world is being rebuilt or a job failed. */
@EventBusSubscriber(modid = VerticalWorldRegenerator.MOD_ID)
public final class MaintenanceEvents {
    private MaintenanceEvents() {}

    @SubscribeEvent
    public static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        var player = event.getEntity();
        if (!(player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)) return;
        var file = RegenerationPlan.root(serverPlayer.getServer()).resolve("vwr-job.json");
        if (!Files.isRegularFile(file)) return;
        try {
            String state = GenerationManifest.read(file).state;
            if (!state.equals("verified") && !state.equals("rolled_back")) {
                serverPlayer.connection.disconnect(Component.literal("VWR maintenance is in progress (" + state + ")."));
            }
        } catch (IOException error) {
            serverPlayer.connection.disconnect(Component.literal("VWR cannot read its job state; world access is paused."));
        }
    }
}
