# Spigot 1.8.8 storage smoke

`ReleaseSmoke.java` is a temporary Bukkit plugin used to exercise Guilds persistence on a real Spigot 1.8.8 server. It inserts a guild, changes the name in memory and verifies the one minute autosave wrote it, removes the guild and verifies the queued deletion, then checks restart loading and post-deletion absence on later starts.

## Run

Use a disposable BuildTools Spigot 1.8.8 server, Java 11, the Guilds shaded jar, Vault 1.7.3 and the test economy/permission provider from `../snapshot-ticks`. Compile with a Java 11 compiler while targeting Java 8 bytecode:

```sh
javac -source 8 -target 8 \
  -cp /path/to/spigot-1.8.8.jar:/path/to/Guilds.jar \
  -d classes ReleaseSmoke.java
cp plugin.yml classes/plugin.yml
jar cf ReleaseSmoke.jar -C classes .
```

Add `ReleaseSmoke.jar` to `plugins/` and create `plugins/ReleaseSmoke/phase.txt` with `fresh`. Start the server with Guilds configured for the backend under test and wait for it to stop itself after autosave. Change the phase file to `delete`, restart, then change it to `deleted` and restart again. Each phase logs a `RELEASE_*` marker and stops the server. Use clean disposable plugin data/database tables for each backend because the smoke test uses a fixed guild UUID.

For SQL runs, configure the normal Guilds SQL host, port, database, table prefix, username and password. The SQLite run uses Guilds' normal `plugins/Guilds/guilds.db` file, including Spigot 1.8.8's parent-loaded SQLite driver.

The checked-in results were collected on BuildTools Spigot `git-Spigot-3c60ece-741a1bd` and Temurin Java 11.0.32.1. This covers storage operations and restart persistence; it does not exercise player commands or migration command confirmation.
