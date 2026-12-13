package me.glaremasters.guilds.database;

import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SqlJsonBatchWriterTest {
    @TempDir
    Path tempDir;

    @Test
    void sqliteBatchUpsertsRecordsAndSkipsUnchangedRows() {
        Jdbi jdbi = Jdbi.create("jdbc:sqlite:" + tempDir.resolve("guilds.db"));
        jdbi.useHandle(handle -> {
            handle.execute("CREATE TABLE guild (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL)");
            handle.execute("CREATE TABLE writes (count INTEGER NOT NULL)");
            handle.execute("INSERT INTO writes VALUES (0)");
            handle.execute("CREATE TRIGGER count_guild_updates AFTER UPDATE ON guild BEGIN "
                    + "UPDATE writes SET count = count + 1; END");
        });

        Map<String, String> records = new LinkedHashMap<>();
        records.put("guild-one", "{\"name\":\"one\"}");
        records.put("guild-two", "{\"name\":\"two\"}");
        SqlJsonBatchWriter.upsert(jdbi, DatabaseBackend.SQLITE, "", "guild", records);
        SqlJsonBatchWriter.upsert(jdbi, DatabaseBackend.SQLITE, "", "guild", records);

        assertEquals(Long.valueOf(2), jdbi.withHandle(handle -> handle.createQuery("SELECT count(*) FROM guild")
                .mapTo(Long.class).one()));
        assertEquals(Long.valueOf(0), jdbi.withHandle(handle -> handle.createQuery("SELECT count FROM writes")
                .mapTo(Long.class).one()));

        records.put("guild-one", "{\"name\":\"updated\"}");
        SqlJsonBatchWriter.upsert(jdbi, DatabaseBackend.SQLITE, "", "guild", records);

        assertEquals(Long.valueOf(1), jdbi.withHandle(handle -> handle.createQuery("SELECT count FROM writes")
                .mapTo(Long.class).one()));
        assertEquals("{\"name\":\"updated\"}", jdbi.withHandle(handle -> handle.createQuery(
                "SELECT data FROM guild WHERE id = 'guild-one'").mapTo(String.class).one()));
    }
}
