package me.glaremasters.guilds.database;

import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.PreparedBatch;

import java.util.Map;

/** Writes JSON records with one dialect-specific upsert batch. */
public final class SqlJsonBatchWriter {

    private SqlJsonBatchWriter() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
    }

    public static void upsert(Jdbi jdbi, DatabaseBackend backend, String prefix, String table,
                              Map<String, String> records) {
        if (records.isEmpty()) return;

        final String statement;
        if (backend == DatabaseBackend.MYSQL || backend == DatabaseBackend.MARIADB) {
            statement = "INSERT INTO " + prefix + table + " (id, data) VALUES (:id, :data) "
                    + "ON DUPLICATE KEY UPDATE data = VALUES(data)";
        } else if (backend == DatabaseBackend.SQLITE) {
            statement = "INSERT INTO " + prefix + table + " (id, data) VALUES (:id, :data) "
                    + "ON CONFLICT(id) DO UPDATE SET data = excluded.data WHERE data IS NOT excluded.data";
        } else {
            throw new IllegalArgumentException("SQL JSON upsert does not support backend " + backend);
        }

        jdbi.useHandle(handle -> {
            PreparedBatch batch = handle.prepareBatch(statement);
            records.forEach((id, data) -> batch.bind("id", id).bind("data", data).add());
            batch.execute();
        });
    }
}
