package me.glaremasters.guilds.database;

import ch.jalu.configme.SettingsManager;
import ch.jalu.configme.properties.Property;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.arena.Arena;
import me.glaremasters.guilds.configuration.sections.StorageSettings;
import me.glaremasters.guilds.database.arenas.ArenaAdapter;
import me.glaremasters.guilds.database.challenges.ChallengeAdapter;
import me.glaremasters.guilds.database.guild.GuildAdapter;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildChallenge;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.sqlobject.SqlObjectPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class SqlAdapterFailureIntegrationTest {
    private Gson previousGson;

    @Test
    void sqliteAdapterPropagatesOneWriteFailureAndRetriesHealthyRecords() throws Exception {
        verifyAdapter(DatabaseBackend.SQLITE, "jdbc:sqlite:file:adapter-failure?mode=memory&cache=shared");
    }

    @Test
    void mysqlAdapterPropagatesOneWriteFailureAndRetriesHealthyRecords() throws Exception {
        verifyConfiguredBackend("GUILDS_MYSQL_JDBC_URL", DatabaseBackend.MYSQL);
    }

    @Test
    void mariaDbAdapterPropagatesOneWriteFailureAndRetriesHealthyRecords() throws Exception {
        verifyConfiguredBackend("GUILDS_MARIADB_JDBC_URL", DatabaseBackend.MARIADB);
    }

    @Test
    void mariaDbConnectionUsesConfiguredUrlAndSupportsCrud() throws Exception {
        String jdbcUrl = System.getenv("GUILDS_MARIADB_JDBC_URL");
        org.junit.jupiter.api.Assumptions.assumeTrue(jdbcUrl != null && !jdbcUrl.isEmpty(),
                "GUILDS_MARIADB_JDBC_URL is not configured");
        URI url = URI.create(jdbcUrl.replaceFirst("^jdbc:", ""));
        SettingsManager settings = mock(SettingsManager.class);
        when(settings.getProperty(any())).thenAnswer(invocation -> {
            Property<?> property = invocation.getArgument(0);
            if (property == StorageSettings.SQL_POOL_SIZE) return 2;
            if (property == StorageSettings.SQL_POOL_IDLE) return 1;
            if (property == StorageSettings.SQL_POOL_LIFETIME) return 1800000;
            if (property == StorageSettings.SQL_POOL_TIMEOUT) return 5000;
            if (property == StorageSettings.SQL_DATABASE) return url.getPath().substring(1);
            if (property == StorageSettings.SQL_HOST) return url.getHost();
            if (property == StorageSettings.SQL_PORT) return Integer.toString(url.getPort());
            if (property == StorageSettings.SQL_USERNAME) return System.getenv().getOrDefault("GUILDS_SQL_USER", "root");
            if (property == StorageSettings.SQL_PASSWORD) return System.getenv().getOrDefault("GUILDS_SQL_PASSWORD", "");
            if (property == StorageSettings.UTF8) return true;
            return null;
        });

        DatabaseManager manager = new DatabaseManager(settings, DatabaseBackend.MARIADB);
        String table = "guilds_mariadb_datasource_smoke";
        try {
            manager.getJdbi().useHandle(handle -> {
                handle.execute("DROP TABLE IF EXISTS " + table);
                handle.execute("CREATE TABLE " + table + " (id VARCHAR(36) PRIMARY KEY, value VARCHAR(32) NOT NULL)");
                handle.execute("INSERT INTO " + table + " (id, value) VALUES ('smoke', 'inserted')");
                handle.execute("UPDATE " + table + " SET value = 'updated' WHERE id = 'smoke'");
                assertEquals("updated", handle.createQuery("SELECT value FROM " + table + " WHERE id = 'smoke'")
                        .mapTo(String.class).one());
                handle.execute("DELETE FROM " + table + " WHERE id = 'smoke'");
                assertEquals(0, handle.createQuery("SELECT count(*) FROM " + table).mapTo(Integer.class).one());
            });
        } finally {
            manager.getHikari().close();
        }
    }

    @AfterEach
    void restoreGson() throws Exception {
        if (previousGson != null) setGson(previousGson);
    }

    private void verifyConfiguredBackend(String variable, DatabaseBackend backend) throws Exception {
        String url = System.getenv(variable);
        org.junit.jupiter.api.Assumptions.assumeTrue(url != null && !url.isEmpty(), variable + " is not configured");
        verifyAdapter(backend, url);
    }

    private void verifyAdapter(DatabaseBackend backend, String url) throws Exception {
        previousGson = getGson();
        setGson(new GsonBuilder().create());
        Jdbi jdbi = Jdbi.create(url, System.getenv().getOrDefault("GUILDS_SQL_USER", "root"),
                System.getenv().getOrDefault("GUILDS_SQL_PASSWORD", ""));
        jdbi.installPlugin(new SqlObjectPlugin());
        Handle keepAlive = backend == DatabaseBackend.SQLITE ? jdbi.open() : null;

        DatabaseManager manager = mock(DatabaseManager.class);
        when(manager.getJdbi()).thenReturn(jdbi);
        DatabaseAdapter database = mock(DatabaseAdapter.class);
        when(database.getBackend()).thenReturn(backend);
        when(database.getSqlTablePrefix()).thenReturn("adapter_failure_");
        when(database.getDatabaseManager()).thenReturn(manager);
        GuildAdapter adapter = new GuildAdapter(null, database);
        ArenaAdapter arenaAdapter = new ArenaAdapter(null, database);
        ChallengeAdapter challengeAdapter = new ChallengeAdapter(null, database);
        String guildTable = "adapter_failure_guild";
        String arenaTable = "adapter_failure_arena";
        String challengeTable = "adapter_failure_challenge";
        try {
            adapter.createContainer();
            arenaAdapter.createContainer();
            challengeAdapter.createContainer();
            jdbi.useHandle(handle -> {
                String guildCheck = jsonStringValue(backend, "$.name") + " <> 'bad'";
                String arenaCheck = jsonStringValue(backend, "$.name") + " <> 'bad'";
                String challengeCheck = jsonStringValue(backend, "$.arena.name") + " <> 'bad'";
                handle.execute("DROP TABLE IF EXISTS " + guildTable);
                handle.execute("DROP TABLE IF EXISTS " + arenaTable);
                handle.execute("DROP TABLE IF EXISTS " + challengeTable);
                handle.execute("CREATE TABLE " + guildTable + " (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL, CHECK (" + guildCheck + "))");
                handle.execute("CREATE TABLE " + arenaTable + " (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL, CHECK (" + arenaCheck + "))");
                handle.execute("CREATE TABLE " + challengeTable + " (id VARCHAR(36) PRIMARY KEY, data JSON NOT NULL, CHECK (" + challengeCheck + "))");
            });

            Guild goodBefore = guild("before");
            Guild rejected = guild("bad");
            Guild goodAfter = guild("after");
            assertThrows(IOException.class, () -> adapter.saveGuilds(Arrays.asList(goodBefore, rejected, goodAfter)));
            assertEquals(2L, rowCount(jdbi, guildTable));

            assertEquals(2, adapter.getAllGuildIds().size());
            assertThrows(IOException.class, () -> adapter.saveGuild(rejected));
            rejected.setName("recovered");
            adapter.saveGuild(rejected);
            assertEquals(3L, rowCount(jdbi, guildTable));

            Arena goodArena = new Arena(UUID.randomUUID(), "good-before");
            Arena rejectedArena = new Arena(UUID.randomUUID(), "bad");
            Arena laterArena = new Arena(UUID.randomUUID(), "good-after");
            assertThrows(IOException.class, () -> arenaAdapter.saveArenas(Arrays.asList(goodArena, rejectedArena, laterArena)));
            assertEquals(2L, rowCount(jdbi, arenaTable));
            assertThrows(IOException.class, () -> arenaAdapter.saveArena(rejectedArena));
            arenaAdapter.saveArena(new Arena(rejectedArena.getId(), "recovered"));
            assertEquals(3L, rowCount(jdbi, arenaTable));

            Guild left = guild("left");
            Guild right = guild("right");
            GuildChallenge first = challenge("good-before", left, right);
            GuildChallenge rejectedChallenge = challenge("bad", left, right);
            GuildChallenge last = challenge("good-after", left, right);
            Set<GuildChallenge> challengeBatch = new LinkedHashSet<>(Arrays.asList(first, rejectedChallenge, last));
            assertThrows(IOException.class, () -> challengeAdapter.saveChallenges(challengeBatch));
            assertEquals(2L, rowCount(jdbi, challengeTable));
            assertThrows(IOException.class, () -> challengeAdapter.saveChallenge(rejectedChallenge));
            challengeAdapter.saveChallenge(challenge("recovered", left, right, rejectedChallenge.getId()));
            assertEquals(3L, rowCount(jdbi, challengeTable));

            GuildChallenge rejectedRecord = challenge("bad", left, right);
            String rejectedJson = Guilds.getGson().toJson(rejectedRecord, GuildChallenge.class);
            assertThrows(IOException.class, () -> challengeAdapter.saveChallengeRecords(
                    Map.of(rejectedRecord.getId().toString(), rejectedJson)));
            assertEquals(3L, rowCount(jdbi, challengeTable));
            GuildChallenge recoveredRecord = challenge("recovered", left, right, rejectedRecord.getId());
            String recoveredJson = Guilds.getGson().toJson(recoveredRecord, GuildChallenge.class);
            challengeAdapter.saveChallengeRecords(Map.of(recoveredRecord.getId().toString(), recoveredJson));
            assertEquals(4L, rowCount(jdbi, challengeTable));
            String recoveredArenaName = jdbi.withHandle(handle -> handle.createQuery(
                            "SELECT " + jsonStringValue(backend, "$.arena.name") + " FROM " + challengeTable
                                    + " WHERE id = :id")
                    .bind("id", recoveredRecord.getId().toString())
                    .mapTo(String.class)
                    .one());
            assertEquals("recovered", recoveredArenaName);
        } finally {
            jdbi.useHandle(handle -> {
                handle.execute("DROP TABLE IF EXISTS " + guildTable);
                handle.execute("DROP TABLE IF EXISTS " + arenaTable);
                handle.execute("DROP TABLE IF EXISTS " + challengeTable);
            });
            if (keepAlive != null) keepAlive.close();
        }
    }

    private static long rowCount(Jdbi jdbi, String table) {
        return jdbi.withHandle(handle -> handle.createQuery("SELECT count(*) FROM " + table)
                .mapTo(Long.class).one()).longValue();
    }

    private static String jsonStringValue(DatabaseBackend backend, String path) {
        if (backend == DatabaseBackend.SQLITE) return "json_extract(data, '" + path + "')";
        return "JSON_UNQUOTE(JSON_EXTRACT(data, '" + path + "'))";
    }

    private static Guild guild(String name) {
        Guild guild = new Guild(UUID.randomUUID());
        guild.setName(name);
        return guild;
    }

    private static GuildChallenge challenge(String arenaName, Guild challenger, Guild defender) {
        return challenge(arenaName, challenger, defender, UUID.randomUUID());
    }

    private static GuildChallenge challenge(String arenaName, Guild challenger, Guild defender, UUID id) {
        return new GuildChallenge(id, 0L, challenger, defender, false, false, false, false, 0, 0,
                new ArrayList<>(), new ArrayList<>(), new Arena(UUID.randomUUID(), arenaName), null, null, null, null);
    }

    private static Gson getGson() throws Exception {
        Field field = Guilds.class.getDeclaredField("gson");
        field.setAccessible(true);
        return (Gson) field.get(null);
    }

    private static void setGson(Gson gson) throws Exception {
        Field field = Guilds.class.getDeclaredField("gson");
        field.setAccessible(true);
        field.set(null, gson);
    }
}
