package me.glaremasters.guilds.database;

import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.PreparedBatch;
import me.glaremasters.guilds.utils.LoggingUtils;

import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.function.Function;
import java.util.Map;

/** Writes JSON records with one dialect-specific upsert batch. */
public final class SqlJsonBatchWriter {

    private SqlJsonBatchWriter() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
    }

    public static <T> Map<String, String> serialize(Collection<T> values, Function<T, String> id,
                                                     Function<T, String> json, String recordType) {
        return serializeResult(values, id, json, recordType).getRecords();
    }

    public static <T> SerializationResult serializeResult(Collection<T> values, Function<T, String> id,
                                                            Function<T, String> json, String recordType) {
        Map<String, String> records = new LinkedHashMap<>();
        int failed = 0;
        for (T value : values) {
            String recordId = null;
            try {
                recordId = id.apply(value);
                records.put(recordId, json.apply(value));
            } catch (RuntimeException e) {
                failed++;
                LoggingUtils.warn("Failed to serialize " + recordType + " record " + recordId
                        + "; the remaining records are still being saved.", e);
            }
        }
        if (failed > 0) {
            LoggingUtils.severe(failed + " " + recordType + " record(s) failed to serialize.");
        }
        return new SerializationResult(records, failed);
    }

    public static final class SerializationResult {
        private final Map<String, String> records;
        private final int failed;

        private SerializationResult(Map<String, String> records, int failed) {
            this.records = records;
            this.failed = failed;
        }

        public Map<String, String> getRecords() { return records; }
        public int getFailed() { return failed; }
    }

    public static int upsert(Jdbi jdbi, DatabaseBackend backend, String prefix, String table,
                              Map<String, String> records) {
        if (records.isEmpty()) return 0;

        final String statement;
        if (backend == DatabaseBackend.MYSQL || backend == DatabaseBackend.MARIADB) {
            statement = "INSERT INTO " + prefix + table + " (id, data) VALUES (:id, :data) "
                    + "ON DUPLICATE KEY UPDATE data = IF(CAST(data AS BINARY) <> CAST(VALUES(data) AS BINARY), "
                    + "VALUES(data), data)";
        } else if (backend == DatabaseBackend.SQLITE) {
            // Spigot 1.8.8 parent-loads SQLite 3.7, which predates UPSERT's ON CONFLICT DO UPDATE.
            statement = "INSERT OR REPLACE INTO " + prefix + table + " (id, data) "
                    + "SELECT :id, :data WHERE NOT EXISTS (SELECT 1 FROM " + prefix + table
                    + " WHERE id = :id AND data = :data)";
        } else {
            throw new IllegalArgumentException("SQL JSON upsert does not support backend " + backend);
        }

        try {
            jdbi.useHandle(handle -> {
                PreparedBatch batch = handle.prepareBatch(statement);
                records.forEach((id, data) -> batch.bind("id", id).bind("data", data).add());
                batch.execute();
            });
            return 0;
        } catch (RuntimeException batchFailure) {
            LoggingUtils.warn(table + " batch save failed; retrying records individually.", batchFailure);
        }

        int failed = 0;
        for (Map.Entry<String, String> record : records.entrySet()) {
            try {
                jdbi.useHandle(handle -> handle.createUpdate(statement)
                        .bind("id", record.getKey()).bind("data", record.getValue()).execute());
            } catch (RuntimeException e) {
                failed++;
                LoggingUtils.warn("Failed to save " + table + " record " + record.getKey()
                        + "; the remaining records are still being saved.", e);
            }
        }
        if (failed > 0) LoggingUtils.severe(failed + " " + table + " record(s) failed to save.");
        return failed;
    }
}
