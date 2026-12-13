# SQL upsert benchmark

`run.sh` compares the current prepared upsert batch with the previous per-record `SELECT EXISTS` plus insert/update pattern. It uses the JDBC URL and credentials supplied through environment variables, creates a uniquely named temporary table, and drops it after the run.

The fixture is 500 small JSON rows, with five warmups and ten timed iterations per method. Each method writes to its own table so it measures changed rows on every iteration. Timed methods alternate order. The CSV records each iteration and the JDBC driver's database product/version; it never writes credentials or the URL. This measures database write throughput only, not Gson serialization or Bukkit tick time.

The checked-in `results-*-local.csv` files are reproducible local Docker measurements, not results from the production database. They used Java 11.0.32.1, MySQL 8.4.11, and MariaDB 11.4.14. Across ten 500-row samples, median elapsed time was 1,447.3 ms per-record vs 1,157.7 ms batch on MySQL (20.0% lower), and 535.8 ms vs 352.2 ms on MariaDB (34.3% lower). The median of per-sample throughput was 345.5 vs 431.9 rows/s (25.0% higher) on MySQL and 933.8 vs 1,420.0 rows/s (52.1% higher) on MariaDB. These results are directional and do not establish production latency or physical disk-write savings.

Run it with the same endpoint and JDBC options used by the production deployment:

```sh
GUILDS_SQL_BENCHMARK_BACKEND=mysql \
GUILDS_SQL_BENCHMARK_URL='jdbc:mysql://db-host:3306/guilds' \
GUILDS_SQL_BENCHMARK_USER='guilds' \
GUILDS_SQL_BENCHMARK_PASSWORD='...' \
benchmarks/sql-upserts/run.sh
```

Set `GUILDS_SQL_BENCHMARK_OUTPUT` to choose another CSV path. Use a disposable database or a database account with permission to create and drop tables. Do not use this against a live production database unless that write is approved.
