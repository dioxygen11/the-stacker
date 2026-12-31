# Development status

Last updated 31 December 2026.

**Status:** Working, but this is an older version. Later fixes are only in the `main` branch.

## Testing

- Loaded a world on 26.1.2, both alone and together with Carry On
- The current code builds in Docker (checked 31 December 2026)
- "Loaded a world" means the game started with the mod and entered a world. Each feature was not retested one by one

## Next steps

1. Port `MobStackStorage` and the later fixes from `main`

## Building

You need JDK 25. To build without installing Java, use Docker:

```bash
docker run --rm -v "$PWD":/project -w /project eclipse-temurin:25-jdk sh gradlew build --no-daemon
```

The mod is written to `build/libs/`. Files ending in `-sources.jar` are not for the `mods` folder.

The Minecraft, loader, Fabric API and mod versions are set in `gradle.properties`. Keep `depends` in `src/main/resources/fabric.mod.json` in line with them.

Differences from `main`: this version stacks almost every mob type, saves stack data on the mob itself, and has no `/stack cleanup` command.
