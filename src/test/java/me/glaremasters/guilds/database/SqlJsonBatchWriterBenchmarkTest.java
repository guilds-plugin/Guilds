package me.glaremasters.guilds.database;

import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.DatabaseMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

class SqlJsonBatchWriterBenchmarkTest {
    private static final int RECORDS = 500;
    private static final int WARMUPS = 5;
    private static final int MEASUREMENTS = 10;

    @Test
    void comparePerRecordAndBatchWrites() throws Exception {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("GUILDS_RUN_SQL_BENCHMARK")),
                "Set GUILDS_RUN_SQL_BENCHMARK=true to run the database benchmark");
        String url = required("GUILDS_SQL_BENCHMARK_URL");
        DatabaseBackend backend = DatabaseBackend.getByBackendName(required("GUILDS_SQL_BENCHMARK_BACKEND"));
        if (backend == null || backend == DatabaseBackend.JSON) throw new IllegalArgumentException("SQL backend required");
        String user = System.getenv("GUILDS_SQL_BENCHMARK_USER");
        String password = System.getenv("GUILDS_SQL_BENCHMARK_PASSWORD");
        Jdbi jdbi = user == null ? Jdbi.create(url) : Jdbi.create(url, user, password == null ? "" : password);
        String tableId = "guilds_bench_" + UUID.randomUUID().toString().replace("-", "");
        String baselineTable = tableId + "_baseline";
        String batchTable = tableId + "_batch";
        Path output = Paths.get(System.getenv().getOrDefault("GUILDS_SQL_BENCHMARK_OUTPUT",
                "build/benchmarks/sql-upserts/results.csv"));

        try {
            jdbi.useHandle(handle -> {
                handle.execute("CREATE TABLE " + baselineTable + " (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL)");
                handle.execute("CREATE TABLE " + batchTable + " (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL)");
            });
            for (int i = 0; i < WARMUPS; i++) {
                writePerRecord(jdbi, baselineTable, records(i));
                writeBatch(jdbi, backend, batchTable, records(i));
            }

            List<String> rows = new ArrayList<>();
            String database = jdbi.withHandle(handle -> {
                DatabaseMetaData metadata = handle.getConnection().getMetaData();
                return metadata.getDatabaseProductName() + " " + metadata.getDatabaseProductVersion();
            });
            rows.add("# java=" + System.getProperty("java.version") + ", database=" + database
                    + ", records=" + RECORDS + ", warmups=" + WARMUPS
                    + ", measurements=" + MEASUREMENTS);
            rows.add("backend,method,iteration,records,elapsed_ns,rows_per_second");
            for (int i = 0; i < MEASUREMENTS; i++) {
                Map<String, String> payload = records(i + WARMUPS);
                if (i % 2 == 0) {
                    rows.add(csv(backend, "per-record-exists-write", i,
                            timed(() -> writePerRecord(jdbi, baselineTable, payload))));
                    rows.add(csv(backend, "prepared-batch-upsert", i,
                            timed(() -> writeBatch(jdbi, backend, batchTable, payload))));
                } else {
                    rows.add(csv(backend, "prepared-batch-upsert", i,
                            timed(() -> writeBatch(jdbi, backend, batchTable, payload))));
                    rows.add(csv(backend, "per-record-exists-write", i,
                            timed(() -> writePerRecord(jdbi, baselineTable, payload))));
                }
            }
            if (output.getParent() != null) Files.createDirectories(output.getParent());
            Files.write(output, rows);
            System.out.println("SQL benchmark raw results: " + output.toAbsolutePath());
        } finally {
            jdbi.useHandle(handle -> {
                handle.execute("DROP TABLE IF EXISTS " + baselineTable);
                handle.execute("DROP TABLE IF EXISTS " + batchTable);
            });
        }
    }

    private static Map<String, String> records(int iteration) {
        Map<String, String> records = new LinkedHashMap<>();
        for (int i = 0; i < RECORDS; i++) {
            records.put("guild-" + i, "{\"id\":\"guild-" + i + "\",\"name\":\"sample-" + i
                    + "\",\"balance\":" + (i + iteration) + "}");
        }
        return records;
    }

    private static void writePerRecord(Jdbi jdbi, String table, Map<String, String> records) {
        jdbi.useHandle(handle -> records.forEach((id, data) -> {
            boolean exists = handle.createQuery("SELECT EXISTS(SELECT 1 FROM " + table + " WHERE id = :id)")
                    .bind("id", id).mapTo(Boolean.class).one();
            handle.createUpdate(exists
                    ? "UPDATE " + table + " SET data = :data WHERE id = :id"
                    : "INSERT INTO " + table + " (id, data) VALUES (:id, :data)")
                    .bind("id", id).bind("data", data).execute();
        }));
    }

    private static void writeBatch(Jdbi jdbi, DatabaseBackend backend, String table, Map<String, String> records) {
        if (SqlJsonBatchWriter.upsert(jdbi, backend, "", table, records) != 0) {
            throw new IllegalStateException("The SQL batch benchmark had a record write failure");
        }
    }

    private static long timed(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
    }

    private static String csv(DatabaseBackend backend, String method, int iteration, long elapsedNanos) {
        double rowsPerSecond = RECORDS * 1_000_000_000d / elapsedNanos;
        return backend.getBackendName() + "," + method + "," + iteration + "," + RECORDS + "," + elapsedNanos
                + "," + rowsPerSecond;
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("Missing " + key);
        return value;
    }
}
