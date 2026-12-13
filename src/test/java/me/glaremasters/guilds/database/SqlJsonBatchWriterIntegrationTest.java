package me.glaremasters.guilds.database;

import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SqlJsonBatchWriterIntegrationTest {
    @Test
    void mysqlBatchUpsertsRecords() throws Exception {
        verifyBackend("GUILDS_MYSQL_JDBC_URL", DatabaseBackend.MYSQL);
    }

    @Test
    void mariaDbBatchUpsertsRecords() throws Exception {
        verifyBackend("GUILDS_MARIADB_JDBC_URL", DatabaseBackend.MARIADB);
    }

    private static void verifyBackend(String urlVariable, DatabaseBackend backend) throws Exception {
        String url = System.getenv(urlVariable);
        Assumptions.assumeTrue(url != null && !url.isEmpty(), urlVariable + " is not configured");
        String user = System.getenv().getOrDefault("GUILDS_SQL_USER", "root");
        String password = System.getenv().getOrDefault("GUILDS_SQL_PASSWORD", "");
        Jdbi jdbi = Jdbi.create(url, user, password);
        String table = "guilds_upsert_test";
        jdbi.useHandle(handle -> {
            handle.execute("DROP TABLE IF EXISTS " + table);
            handle.execute("CREATE TABLE " + table + " (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL, "
                    + "updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) "
                    + "ON UPDATE CURRENT_TIMESTAMP(6), CHECK (id <> 'guild-bad'))");
        });

        try {
            Map<String, String> records = new LinkedHashMap<>();
            records.put("guild-one", "{\"name\":\"one\"}");
            records.put("guild-two", "{\"name\":\"two\"}");
            SqlJsonBatchWriter.upsert(jdbi, backend, "", table, records);
            SqlJsonBatchWriter.upsert(jdbi, backend, "", table, records);

            assertEquals(Long.valueOf(2), jdbi.withHandle(handle -> handle.createQuery("SELECT count(*) FROM " + table)
                    .mapTo(Long.class).one()));
            records.put("guild-one", "{\"name\":\"updated\"}");
            SqlJsonBatchWriter.upsert(jdbi, backend, "", table, records);
            assertEquals("updated", jdbi.withHandle(handle -> handle.createQuery(
                    "SELECT JSON_UNQUOTE(JSON_EXTRACT(data, '$.name')) FROM " + table
                            + " WHERE id = 'guild-one'").mapTo(String.class).one()));
            String unchangedTimestamp = jdbi.withHandle(handle -> handle.createQuery(
                    "SELECT updated_at FROM " + table + " WHERE id = 'guild-one'").mapTo(String.class).one());
            Thread.sleep(10);
            SqlJsonBatchWriter.upsert(jdbi, backend, "", table, records);
            assertEquals(unchangedTimestamp, jdbi.withHandle(handle -> handle.createQuery(
                    "SELECT updated_at FROM " + table + " WHERE id = 'guild-one'").mapTo(String.class).one()));

            Map<String, String> partial = new LinkedHashMap<>();
            partial.put("guild-before", "{\"name\":\"before\"}");
            partial.put("guild-bad", "{\"name\":\"bad\"}");
            partial.put("guild-after", "{\"name\":\"after\"}");
            assertEquals(1, SqlJsonBatchWriter.upsert(jdbi, backend, "", table, partial));
            assertEquals(Long.valueOf(4), jdbi.withHandle(handle -> handle.createQuery("SELECT count(*) FROM " + table)
                    .mapTo(Long.class).one()));
            partial.remove("guild-bad");
            assertEquals(0, SqlJsonBatchWriter.upsert(jdbi, backend, "", table, partial));
            assertEquals(Long.valueOf(4), jdbi.withHandle(handle -> handle.createQuery("SELECT count(*) FROM " + table)
                    .mapTo(Long.class).one()));
        } finally {
            jdbi.useHandle(handle -> {
                handle.execute("DROP TABLE IF EXISTS " + table);
            });
        }
    }
}
