# Vertical World Regenerator

Vertical World Regenerator (VWR) migrates a selected height range of existing Minecraft chunks to new world generation on NeoForge 1.21.1. It generates matching chunks in a temporary server, merges them after the original server closes, then rebuilds lighting and point of interest data when the original server restarts. Player data is preserved. The `erode` structure mode can change blocks outside the selected height range where crossing structures extend.

## Requirements

- Java 21 and NeoForge 21.1.248 or newer on Minecraft 1.21.1.
- A dedicated server. The original launch command must be reusable by a child Java process on the same machine.
- Enough free space for a temporary world and backups of affected region, entity, and POI files.
- A test copy of the world for the first run with each world generation mod combination.

VWR copies the original `level.dat`, datapacks, and world metadata into a temporary sibling world. It launches the child server with the original Java command, so both worlds use the same mod and configuration directories.

## Commands

All commands require operator permission level 2 or higher. `/vwr start` and `/vwr rollback` require an empty dedicated server and stop it automatically.

| Command | Action |
| --- | --- |
| `/vwr world minecraft:overworld` | Select the dimension. |
| `/vwr height <min_y> <max_y>` | Select an inclusive Y range. |
| `/vwr selection existing` | Select every fully generated chunk in the dimension. |
| `/vwr selection csv chunks.csv` | Select coordinates from a CSV inside the world directory. |
| `/vwr preview` | Count selected chunks and validate the height range. |
| `/vwr start` | Stop the server, create a shadow world, generate chunks, back up files, and merge. |
| `/vwr retry force` | Reuse a completed shadow world and merge despite structures crossing the selected height boundary. Requires no connected players. |
| `/vwr pause` | Pause generation or relighting in the currently running process. |
| `/vwr resume` | Resume a paused generation or relighting job. |
| `/vwr status` | Show the saved job state, shadow generation count, and relighting count. |
| `/vwr verify` | Confirm saved chunks, lighting, heightmaps, and preserved mod attachment keys after restart. |
| `/vwr rollback` | Stop the server and restore the affected region, entity, and POI files from backup. |

The height range has no default. Set it explicitly for the selected dimension before `/vwr preview` or `/vwr start`. Plans saved by older versions must also run `/vwr height` again to confirm the range. The CSV format is `x,z`, with an optional `x,z` header, blank lines, and `#` comments. Only chunks with saved `minecraft:full` status are eligible. This prevents partially generated ProtoChunks from being treated as existing terrain.

If a completed generation fails because a structure crosses the migration boundary, `/vwr retry force` reuses its shadow world without generating the chunks again. It preserves original crossing structure records and skips crossing generated structure records while still merging blocks in the selected height range. The forced merge writes the structure ID, starting chunk, and world-space piece bounds to `vwr-structure-conflicts.csv` in the selected dimension folder. Review the resulting structures in-game; pieces crossing the boundary may be visually incomplete.

Set `regeneration.structure_conflict_mode` in `vwr-plan.json` before `/vwr start` to choose the behavior in advance:

| Value | Behavior |
| --- | --- |
| `fail` | Default. Stop without changing the world if a structure crosses the height boundary. |
| `force` | Merge selected heights, cut crossing structures at the boundary, and report conflicts. |
| `erode` | Import whole crossing structure records. Inside each crossing structure piece, generated non-air blocks replace original blocks at any height; generated air preserves original blocks. The selected height range outside those pieces follows normal merge settings. Neighboring chunks touched by the pieces are included and backed up. |

`erode` requires every touched chunk to be fully generated in both worlds; otherwise the merge stops before writing the original world. Its scope is each structure piece's saved bounding box, which may also contain generated terrain. Check the backup and resulting structures before discarding the shadow world.

## Typical workflow

```text
/vwr world minecraft:overworld
/vwr height <min_y> <max_y>
/vwr selection existing
/vwr preview
/vwr start
```

After `/vwr start`, the original server remains stopped while a temporary server generates the selected chunks. The child process writes to `vwr-shadow.log` in the original world directory. The parent merges only after the child exits and the original world's session lock is released. Restart the original server to finish relighting, then run `/vwr status` and `/vwr verify`. The job manifest is `vwr-job.json` in the original world directory. Keep the backup until the migrated world has been checked in game.

RCON can run `vwr status` while the server process is running. It cannot report the offline merge while the original server is stopped. During relighting, the status command shows `relit/total` chunks; the same fields are saved in `vwr-job.json`.

The child server uses an ephemeral game port. If RCON is configured, its `/vwr pause`, `/vwr resume`, and `/vwr status` commands can be used while generation runs. Progress is also written to `vwr-job.json` at the configured checkpoint interval. The original server's commands are unavailable while it is stopped.

## Configuration

VWR writes `vwr-plan.json` inside the world directory. Commands update its dimension, selection, and height. The remaining settings can be edited before `/vwr start`:

```json
{
  "dimension": "minecraft:overworld",
  "selection": "existing",
  "csv": "",
  "regeneration": {
    "height_selected": false,
    "strategy": "shadow_world",
    "structure_conflict_mode": "fail",
    "overwrite_air": true,
    "merge_biomes": true,
    "merge_structures": true,
    "merge_block_entities": true,
    "merge_entities": false,
    "merge_ticks": true,
    "rebuild_heightmaps": true,
    "rebuild_lighting": true,
    "rebuild_poi": true
  },
  "performance": {
    "max_inflight_chunks": 64,
    "generation_order": "morton",
    "adaptive_concurrency": true
  },
  "safety": {
    "backup": true,
    "maintenance_mode": true,
    "verify_after_merge": true,
    "checkpoint_interval_seconds": 30
  }
}
```

`/vwr height` writes `min_y`, `max_y`, and `height_selected: true` into the plan. If editing the JSON manually, set all three fields before previewing or starting a job.

The first release supports the isolated process shadow world strategy and Morton generation order. `max_inflight_chunks` bounds how many chunks VWR requests in one server tick; Minecraft handles the underlying world generation workers. Adaptive concurrency also respects the server tick time budget. Backups, maintenance mode, verification, and rebuilding heightmaps, lighting, and POI are required safety steps. Disabling them is rejected. Biomes, structures, block entities, scheduled ticks, and generated entities can be included or omitted. Generated entities are omitted by default; original entities are always kept. With `overwrite_air: false`, generated air leaves original blocks in place.

## Merge and recovery behavior

VWR copies whole chunk sections where possible and merges individual blocks at unaligned Y boundaries. Biomes have 4-block vertical resolution, so a partial biome cell at a boundary stays from the original world. It merges block entities and scheduled ticks by Y; `erode` also considers their positions within crossing structure pieces. In `fail` mode, it imports structure starts whose pieces lie wholly inside the selected range, keeps original structures outside it, and rejects structures that cross a boundary or conflict under the same structure ID. `force` cuts crossing structures; `erode` imports their complete starts and extends non-air block merging into their piece boxes. Structure references to imported starts are added in selected and neighboring existing chunks; references to replaced starts are removed. These neighboring region files are also backed up. Unrelated chunk tags, including mod attachments, remain from the original chunk.

The merge backs up affected region and POI files, and entity files when entity import is enabled. It also tracks affected chunks so rollback can remove newly created external `.mcc` files. It reads each written chunk back before advancing and compares block and biome values with the backup and generated world before restart. A passed comparison is recorded as `offlineVerified` in the job manifest. On a merge or comparison error, it restores the backup. On the next normal startup, chunk loading recalculates heightmaps and POI consistency, and VWR explicitly schedules lighting. Players are disconnected while maintenance is in progress. `/vwr verify` checks the relit saved chunks and reports whether the offline comparison was recorded; ordinary ticks can change blocks after that comparison. `/vwr rollback` restores the backup after the server releases its world lock. A failed job with a backup must be rolled back before another job can start.

## Build & Test


```sh
./gradlew build
./gradlew test
```

## Validation

Unit tests cover region scanning, full chunk selection, palette boundaries, structure handling, entity selection, backups, and rollback. The complete lifecycle was tested on a disposable NeoForge 1.21.1 world: preview, isolated generation, offline merge, relighting, verification, and byte-identical region rollback. A Sky Lands: Reimagined 0.9.5.1 test migrated an existing chunk containing newly generated sky blocks and checked 163,840 block positions against the backup and shadow world. A separate migration imported a `skylands:golden_archipelago` structure start with 25 pieces and updated references in neighboring existing chunks. Offline comparison and post-restart verification passed, and rollback restored the affected region byte for byte. Compatibility with other world generation mods still requires a test run using their exact versions and settings.
