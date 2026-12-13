#!/usr/bin/env bash
set -euo pipefail

: "${SERVER_DIR:?Set SERVER_DIR to a prepared Spigot 1.8.8 server directory}"
: "${BASELINE_GUILDS_JAR:?Set BASELINE_GUILDS_JAR to the synchronous build}"
: "${SNAPSHOT_GUILDS_JAR:?Set SNAPSHOT_GUILDS_JAR to the snapshot build}"
: "${TICK_PROBE_JAR:?Set TICK_PROBE_JAR to the compiled TickProbe plugin}"
: "${TEST_PROVIDERS_JAR:?Set TEST_PROVIDERS_JAR to the compiled test provider plugin}"
: "${JAVA11:?Set JAVA11 to a Java 11 executable}"

SPIGOT_JAR=${SPIGOT_JAR:-"$SERVER_DIR/spigot-1.8.8.jar"}
OUTPUT_DIR=${OUTPUT_DIR:-"$SERVER_DIR/benchmark-results"}
PAIRS=${PAIRS:-5}
FIXTURE=${FIXTURE:-"$(dirname "$0")/3.5.7.3-guild.json"}
PREPARE_DATA=$(dirname "$0")/prepare_data.py

mkdir -p "$OUTPUT_DIR" "$SERVER_DIR/plugins/TickProbe" "$SERVER_DIR/plugins/Guilds"
cp "$TICK_PROBE_JAR" "$SERVER_DIR/plugins/TickProbe.jar"
cp "$TEST_PROVIDERS_JAR" "$SERVER_DIR/plugins/TestProviders.jar"

run_one() {
    local label=$1
    local jar=$2
    local trace=$3
    local log="$OUTPUT_DIR/$label.log"
    cp "$jar" "$SERVER_DIR/plugins/Guilds.jar"
    rm -rf "$SERVER_DIR/plugins/Guilds/data"
    python3 "$PREPARE_DATA" "$SERVER_DIR/plugins/Guilds/data" "$FIXTURE" --count 1000
    rm -f "$SERVER_DIR/plugins/TickProbe/ticks-ms.csv"
    (
        cd "$SERVER_DIR"
        timeout --signal=TERM --kill-after=10s 180s \
            "$JAVA11" -Xms512M -Xmx1G -Dguilds.tickProbe.stopAfterSamples=1225 \
            -jar "$SPIGOT_JAR" --nojline
    ) >"$log" 2>&1
    grep -q 'Ready to go!' "$log"
    grep -q 'Stopping server' "$log"
    test -s "$SERVER_DIR/plugins/TickProbe/ticks-ms.csv"
    cp "$SERVER_DIR/plugins/TickProbe/ticks-ms.csv" "$OUTPUT_DIR/$trace"
}

for ((pair = 1; pair <= PAIRS; pair++)); do
    baseline="$BASELINE_GUILDS_JAR"
    snapshot="$SNAPSHOT_GUILDS_JAR"
    if ((pair % 2 == 0)); then
        run_one "pair-$pair-snapshot" "$snapshot" "pair-$(printf '%02d' "$pair")-snapshot.csv"
        run_one "pair-$pair-baseline" "$baseline" "pair-$(printf '%02d' "$pair")-baseline.csv"
    else
        run_one "pair-$pair-baseline" "$baseline" "pair-$(printf '%02d' "$pair")-baseline.csv"
        run_one "pair-$pair-snapshot" "$snapshot" "pair-$(printf '%02d' "$pair")-snapshot.csv"
    fi
done

python3 "$(dirname "$0")/analyze_pairs.py" "$OUTPUT_DIR" "$PAIRS" | tee "$OUTPUT_DIR/summary.txt"
