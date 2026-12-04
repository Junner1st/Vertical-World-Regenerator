# Vertical World Regenerator

Vertical World Regenerator (VWR) is a NeoForge 1.21.1 server mod for planning and performing vertical world generation migrations. It is intended to keep existing terrain and builds below a chosen height while importing newly generated terrain above it.

## Current development state

This repository is under active development. The planning commands and offline chunk merge library are implemented. The isolated generation runner, server lifecycle integration, lighting and POI rebuild, structure migration, and end-to-end rollback command are not yet connected. **Do not use this version to modify a production world.**

## Build and test

Use Java 21:

```sh
./gradlew build
./gradlew test
```

The mod JAR is written to `build/libs/`.

## Planning commands

Run these on a dedicated server as an operator:

```text
/vwr world minecraft:overworld
/vwr height 272 527
/vwr selection existing
/vwr preview
```

The height range is inclusive. `selection existing` reads chunk locations from the selected dimension's Anvil region files. To use a CSV inside the world directory, use `/vwr selection csv chunks.csv`. The CSV accepts `x,z` coordinates, an optional `x,z` header, blank lines, and comments beginning with `#`. Only already existing chunks may be selected. The plan is saved as `vwr-plan.json` in the world directory.

## Intended migration workflow

1. Scan and validate all selected chunks.
2. Generate matching chunks in an isolated temporary server using the same seed, datapacks, mods, and configuration.
3. Shut down the original server and back up affected region files.
4. Merge the generated vertical range, including block states, biomes, block entities, and scheduled ticks.
5. Rebuild heightmaps, lighting, POI, and structure metadata.
6. Verify the merged world and provide rollback from the backup.

The offline merge library currently handles step 4 and preserves unrelated original chunk NBT. It also removes stale heightmap and light flags for rebuilding. The remaining steps require lifecycle integration and compatibility testing before `/vwr start` can safely be exposed.

## Compatibility

The initial target is NeoForge 21.1 on Minecraft 1.21.1. Sky Lands compatibility, including Split Skylight and structure generation, must be validated against a test world with the actual mod installed.
