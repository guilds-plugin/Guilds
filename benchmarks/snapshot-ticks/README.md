# Spigot 1.8.8 autosave tick probe

This compares the first autosave on real Spigot 1.8.8 before and after asynchronous persistence. It measures the interval between main-thread scheduler callbacks around autosave. It does not measure total CPU or disk throughput.

## Workload and environment

- Server: BuildTools Spigot 1.8.8, `git-Spigot-3c60ece-741a1bd`.
- Runtime: Eclipse Temurin Java 11.0.32.1, `-Xms512M -Xmx1G`.
- Workload: 1,000 deterministic Guild records, one member each, generated from the checked-in 3.5.7.3 Guild JSON fixture. Tier and role are valid defaults; vaults are empty.
- No players. The same generated worlds, Vault 1.7.3 and test economy/permission provider are used for both builds. The provider satisfies startup hooks; economy and permission behavior are not measured.
- `TickProbe` records monotonic elapsed milliseconds once per tick. Guilds schedules its first autosave at 1,200 ticks. The analyzer uses samples 1,190–1,204.
- Five paired runs alternate which build runs first. Each run regenerates the same 1,000 records, reuses the same worlds and stops automatically after 1,225 samples.

## Reproduce

Build BuildTools Spigot 1.8.8 with Java 8. Build baseline `686601c2` and snapshot `fd477b76` from source archives with the repository Gradle wrapper. Compile `TickProbe.java` and the test provider against Spigot 1.8.8 and Vault 1.7.3; include `plugin.yml` and `test-providers-plugin.yml` in their jars.

Prepare one server directory with the Spigot jar, generated worlds, Guilds configuration, Vault, test provider and TickProbe. Set these variables and run:

```sh
SERVER_DIR=/path/to/server \
BASELINE_GUILDS_JAR=/path/to/baseline/Guilds.jar \
SNAPSHOT_GUILDS_JAR=/path/to/snapshot/Guilds.jar \
TICK_PROBE_JAR=/path/to/TickProbe.jar \
TEST_PROVIDERS_JAR=/path/to/TestProviders.jar \
JAVA11=/path/to/java11 \
OUTPUT_DIR="$PWD/benchmarks/snapshot-ticks/results" \
PAIRS=5 bash benchmarks/snapshot-ticks/run-paired.sh
```

The harness regenerates guild data for every server run, saves each raw trace and server log, then runs `analyze_pairs.py`. The raw traces and summary are checked in under `results/`.

## Results

| Build | Pairs | Samples per run | Autosave window peak median | Peak range |
|---|---:|---:|---:|---:|
| Synchronous, `686601c2` | 5 | 1,225 | 265 ms | 232–360 ms |
| Snapshot, `fd477b76` | 5 | 1,225 | 96 ms | 86–109 ms |

The median paired peak reduction was 164 ms (63.8%). Pair changes were −146, −164, −169, −251 and −164 ms. The no-player workload and one autosave window do not establish a server-wide MSPT or CPU improvement. No CPU, allocation or heap profile was collected.
