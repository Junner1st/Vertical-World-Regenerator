package dev.junner.vwr.job;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reuses the original dedicated server launch command with an isolated world folder. */
public final class ShadowLauncher {
    private ShadowLauncher() {}

    public static List<String> command(String executable, List<String> arguments, String worldName, Path manifest) {
        if (worldName.isBlank() || worldName.contains("/") || worldName.contains("\\")) {
            throw new IllegalArgumentException("Invalid shadow world name");
        }
        List<String> result = new ArrayList<>();
        result.add(executable);
        result.add("-Dvwr.shadowManifest=" + manifest.toAbsolutePath());
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            if (argument.equals("--world") || argument.equals("--port")) {
                if (++i >= arguments.size()) throw new IllegalArgumentException("Incomplete server launch argument");
                continue;
            }
            if (argument.startsWith("--world=") || argument.startsWith("--port=")) continue;
            result.add(argument);
        }
        result.add("--world");
        result.add(worldName);
        result.add("--port");
        result.add("0");
        result.add("--nogui");
        return result;
    }

    public static Process start(String worldName, Path manifest, Path logFile) throws IOException {
        ProcessHandle.Info info = ProcessHandle.current().info();
        String executable = info.command().orElseThrow(() -> new IOException("Cannot determine Java executable"));
        List<String> args = List.of(info.arguments().orElseThrow(() -> new IOException("Cannot determine server arguments")));
        List<String> command = command(executable, args, worldName, manifest);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);
        builder.redirectOutput(logFile.toFile());
        return builder.start();
    }
}
