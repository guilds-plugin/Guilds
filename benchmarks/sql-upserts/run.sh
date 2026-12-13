#!/usr/bin/env bash
set -euo pipefail

: "${GUILDS_SQL_BENCHMARK_BACKEND:?Set to mysql, mariadb, or sqlite}"
: "${GUILDS_SQL_BENCHMARK_URL:?Set to the JDBC URL used by the intended database configuration}"
export GUILDS_RUN_SQL_BENCHMARK=true
export GUILDS_SQL_BENCHMARK_OUTPUT="${GUILDS_SQL_BENCHMARK_OUTPUT:-build/benchmarks/sql-upserts/results.csv}"
./gradlew testJava11 --tests 'me.glaremasters.guilds.database.SqlJsonBatchWriterBenchmarkTest' --rerun-tasks --no-daemon --console=plain
