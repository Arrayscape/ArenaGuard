# ArenaGuard

A Paper plugin, written for the Winter Wonderland server, that protects the minigame arenas and can rebuild them.

- **Protection:** inside each arena's box (set in `config.yml`), players can't break or place blocks or use buckets. Fire, TNT, explosions, melting snow and ice, and mobs can't change the arena either. The minigame plugins (BattleArena/ArenaSpleef and TNTRun_reloaded) still work, because they change blocks directly, and ArenaSpleef allows its own floor breaking. Ops in creative mode can still edit the arenas.
- **Rebuilding:** `/resetarena <arena|all> [force]` pastes an arena's schematic from `plugins/WorldEdit/schematics` back where the arena was built. It refuses while players are inside the arena unless you add `force`. `all` rebuilds the arenas one every 2 seconds.

Requires Paper 1.21.4 or later, Java 21, and WorldEdit.

## Permissions

| Permission | Default | Allows |
|---|---|---|
| `arenaguard.reset` | op | `/resetarena` |
| `arenaguard.bypass` | op | Editing protected arenas while in creative mode |

## Configuration

`plugins/ArenaGuard/config.yml` lists each arena: its world, the opposite corners of its box (`min`, `max`), the schematic to paste, where to paste it, and whether to patch grass under its base (`fill-ground`). Restart the server after changing it.

The `config.yml` built into the jar is only a default, and its coordinates are from the server ArenaGuard was first written for. When deploying, copy that server's own `plugins/ArenaGuard/config.yml` along with the jar. Otherwise ArenaGuard protects the wrong areas and `/resetarena` pastes the arenas in the wrong places.

## Building

You only need JDK 21 or later. The Gradle wrapper downloads the right Gradle version itself.

```
./gradlew build
```

The jar is written to `build/libs/ArenaGuard-<version>.jar`. Builds are reproducible: building the same commit again gives a byte-identical jar.

## Releasing a new version

1. Change `version` in `build.gradle`. It's the only place the version is set; the build copies it into `plugin.yml` and the jar's name.
2. Build, test, and commit.
3. Tag the commit, for example `git tag -a v1.2.1 -m "ArenaGuard 1.2.1"`, and push the tag.
