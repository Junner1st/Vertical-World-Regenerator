package org.junner.vwr.job;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShadowWorldTest {
    @TempDir Path temp;

    @Test
    void copiesSeedMetadataWithoutTerrainOrPlayerData() throws IOException {
        Path original = Files.createDirectory(temp.resolve("world"));
        Files.writeString(original.resolve("level.dat"), "seed and settings");
        Files.createDirectories(original.resolve("datapacks"));
        Files.writeString(original.resolve("datapacks/custom.zip"), "pack");
        Files.createDirectories(original.resolve("region"));
        Files.writeString(original.resolve("region/r.0.0.mca"), "terrain");
        Files.createDirectories(original.resolve("playerdata"));
        Files.writeString(original.resolve("playerdata/player.dat"), "player");
        Files.createDirectories(original.resolve("vwr-backup-old"));
        Files.writeString(original.resolve("vwr-backup-old/r.0.0.mca"), "backup");
        Path shadow = temp.resolve("world_vwr_shadow");
        ShadowWorld.prepare(original, shadow);
        assertEquals("seed and settings", Files.readString(shadow.resolve("level.dat")));
        assertEquals("pack", Files.readString(shadow.resolve("datapacks/custom.zip")));
        assertFalse(Files.exists(shadow.resolve("region")));
        assertFalse(Files.exists(shadow.resolve("playerdata")));
        assertFalse(Files.exists(shadow.resolve("vwr-backup-old")));
    }

    @Test
    void readsTheCurrentJavaCommand() throws IOException {
        List<String> command = ShadowLauncher.currentCommand();
        assertFalse(command.isEmpty());
        assertTrue(command.getFirst().contains("java"));
    }

    @Test
    void launchCommandOverridesWorldAndPort() {
        List<String> command = ShadowLauncher.command("java", List.of("-jar", "server.jar", "--world", "world", "--port=25565"),
                "shadow", temp.resolve("manifest.json"));
        assertTrue(command.contains("-Dvwr.shadowManifest=" + temp.resolve("manifest.json").toAbsolutePath()));
        assertEquals(List.of("--world", "shadow", "--port", "0", "--nogui"), command.subList(command.size() - 5, command.size()));
        assertFalse(command.contains("25565"));
    }
}
