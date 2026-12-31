# Development status

Last updated 31 December 2026.

**Status:** Working, with one suspected bug in the Nether and the End.

## Testing

- 2.4.0, which has the same code as the current version, loaded a world on 1.20.1 together with Carry On
- The current code builds in Docker (checked 31 December 2026)
- "Loaded a world" means the game started with the mod and entered a world. Each feature was not retested one by one

## Next steps

1. Store the dimension with each entry in `PENDING_CAPTURES` and `PENDING_RELEASES`. Both queues are shared by all dimensions, so a dimension that ticks first can drop work that belongs to another one. `PENDING_LEADER_REPLACEMENTS` already handles this correctly
2. Add a config for mob types, distances and limits
3. Add item stacking, or remove it from the description in `fabric.mod.json`

## Building

You need JDK 21. To build without installing Java, use Docker:

```bash
docker run --rm -v "$PWD":/project -w /project eclipse-temurin:21-jdk sh gradlew build --no-daemon
```

The mod is written to `build/libs/`. Files ending in `-sources.jar` are not for the `mods` folder.

The Minecraft, loader, Fabric API and mod versions are set in `gradle.properties`. Keep `depends` in `src/main/resources/fabric.mod.json` in line with them.

Set `ENABLED = true` in `MobStackDebug.java` to show debug messages in chat.
