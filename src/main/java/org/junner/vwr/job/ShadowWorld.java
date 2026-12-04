package org.junner.vwr.job;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;

/** Copies world metadata without terrain, so worldgen runs with the original seed and settings. */
public final class ShadowWorld {
    private static final Set<String> TERRAIN_DIRECTORIES = Set.of("region", "entities", "poi");
    private static final Set<String> PRIVATE_DIRECTORIES = Set.of("playerdata", "advancements", "stats");

    private ShadowWorld() {}

    public static void prepare(Path original, Path shadow) throws IOException {
        if (!Files.isRegularFile(original.resolve("level.dat")) || Files.exists(shadow)) {
            throw new IOException("Original level.dat is missing or shadow world already exists");
        }
        if (!shadow.toAbsolutePath().normalize().getParent().equals(original.toAbsolutePath().normalize().getParent())) {
            throw new IOException("Shadow world must be a sibling of the original world");
        }
        Files.createDirectory(shadow);
        try (var walk = Files.walk(original)) {
            for (Path source : walk.toList()) {
                if (source.equals(original)) continue;
                Path relative = original.relativize(source);
                if (skip(relative)) continue;
                if (Files.isSymbolicLink(source)) throw new IOException("World contains a symbolic link: " + source);
                Path destination = shadow.resolve(relative);
                if (Files.isDirectory(source)) {
                    Files.createDirectories(destination);
                } else if (Files.isRegularFile(source)) {
                    Files.copy(source, destination, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        }
    }

    private static boolean skip(Path relative) {
        for (Path part : relative) {
            String name = part.toString();
            if (TERRAIN_DIRECTORIES.contains(name) || PRIVATE_DIRECTORIES.contains(name) || name.startsWith("vwr-")) return true;
        }
        String leaf = relative.getFileName().toString();
        return leaf.equals("session.lock") || leaf.startsWith("vwr-") || leaf.equals("vwr-plan.json");
    }
}
