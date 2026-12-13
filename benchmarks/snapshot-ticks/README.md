# Spigot 1.8.8 autosave tick probe

This compares the first autosave tick on a real Spigot 1.8.8 server before and after asynchronous persistence. It measures the interval between main-thread scheduler callbacks, not total CPU or disk throughput.

## Workload and environment

- Server: BuildTools Spigot 1.8.8, `git-Spigot-3c60ece-741a1bd`.
- Runtime: Eclipse Temurin Java 11.0.32.1, `-Xms512M -Xmx1G`.
- Workload: 1,000 deterministic Guild records, one member each, generated from the checked-in Guild JSON fixture in `src/test/resources/compat/3.5.7.3-guild.json`. Tier and role are set to valid defaults and vaults are empty.
- No players. The same already-generated worlds, Vault 1.7.3 and the included test economy/permission provider were used for both runs. The provider only satisfies Guilds startup hooks; no economy or permission behavior is measured.
- `TickProbe` records monotonic elapsed milliseconds once per tick and writes the trace on shutdown. The first autosave is scheduled at 1,200 ticks. The analyzer reports samples 1,190–1,204 as the autosave window.
- One run per build, 1,395 baseline samples and 1,406 snapshot samples. This is a measured result from one paired workload; the full-trace maxima include server startup and are not used as autosave evidence.

## Reproduce

Build BuildTools Spigot 1.8.8 with Java 8, and build Guilds at the baseline commit `686601c2` and the target commit under test with the repository Gradle wrapper. Use the resulting jars in separate runs of the same server directory. Run the server with Java 11 and these plugins: Guilds, Vault 1.7.3, the compiled `TickProbe` and the compiled test provider in this directory. The test provider sources compile against the Spigot 1.8.8 and Vault jars with Java 8; copy `test-providers-plugin.yml` into its jar as `plugin.yml`.

Copy the legacy fixture to a temporary location and run:

```sh
python3 benchmarks/snapshot-ticks/prepare_data.py \
  /path/to/server/plugins/Guilds/data \
  /path/to/3.5.7.3-guild.json --count 1000
```

Start the server, wait until at least 1,205 ticks have elapsed after startup, then enter `stop`. `TickProbe` writes `plugins/TickProbe/ticks-ms.csv`. Preserve one file from each build and summarize them with:

```sh
python3 benchmarks/snapshot-ticks/analyze.py sync.csv async.csv
```

## Recorded result

| Build | Tick samples | Median | p95 | p99 | Autosave window peak |
|---|---:|---:|---:|---:|---:|
| Synchronous, `686601c2` | 1,395 | 50 ms | 50 ms | 50 ms | 261 ms |
| Snapshot, `fd477b76` | 1,406 | 50 ms | 50 ms | 50 ms | 85 ms |

The observed autosave window peak fell by 176 ms (67.4%) in this pair. This does not establish a server-wide MSPT improvement: it is one sample per build, with no connected players, and the tick probe itself schedules one lightweight task each tick. No CPU, allocation or heap profile was collected.
