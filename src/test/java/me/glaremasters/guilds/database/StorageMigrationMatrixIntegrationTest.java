package me.glaremasters.guilds.database;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.arena.Arena;
import me.glaremasters.guilds.cooldowns.Cooldown;
import me.glaremasters.guilds.database.arenas.ArenaAdapter;
import me.glaremasters.guilds.database.challenges.ChallengeAdapter;
import me.glaremasters.guilds.database.cooldowns.CooldownAdapter;
import me.glaremasters.guilds.database.guild.GuildAdapter;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildChallenge;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.sqlobject.SqlObjectPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Exercises serialized migration writes for every distinct pair of configured storage providers. */
class StorageMigrationMatrixIntegrationTest {
    private static final List<DatabaseBackend> BACKENDS = Arrays.asList(
            DatabaseBackend.JSON, DatabaseBackend.SQLITE, DatabaseBackend.MYSQL, DatabaseBackend.MARIADB);
    private Gson previousGson;

    @TempDir
    Path tempDir;

    @TestFactory
    Stream<DynamicTest> migratesEveryDirectedBackendPair() {
        return BACKENDS.stream().flatMap(source -> BACKENDS.stream()
                .filter(target -> source != target)
                .map(target -> DynamicTest.dynamicTest(source + " to " + target,
                        () -> verifyMigration(source, target))));
    }

    @TestFactory
    Stream<DynamicTest> migrationWriteFailuresLeaveSourceReadableAndCanBeRetried() {
        return BACKENDS.stream().map(target -> DynamicTest.dynamicTest("retry into " + target,
                () -> verifyFailedWriteCanRetry(target)));
    }

    @AfterEach
    void restoreGson() throws Exception {
        if (previousGson != null) setGson(previousGson);
    }

    private void verifyMigration(DatabaseBackend sourceBackend, DatabaseBackend targetBackend) throws Exception {
        requireSqlEndpoint(sourceBackend);
        requireSqlEndpoint(targetBackend);
        previousGson = getGson();
        setGson(new GsonBuilder().create());
        String prefix = "migration_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + "_";
        Store source = store(sourceBackend, prefix + "s_", prefix + "source");
        Store target = store(targetBackend, prefix + "t_", prefix + "target");
        try {
            Guild guild = new Guild(UUID.randomUUID());
            guild.setName("migration-guild");
            Arena arena = new Arena(UUID.randomUUID(), "migration-arena");
            Guild left = new Guild(UUID.randomUUID());
            Guild right = new Guild(UUID.randomUUID());
            left.setName("left");
            right.setName("right");
            GuildChallenge challenge = new GuildChallenge(UUID.randomUUID(), 0L, left, right,
                    false, false, false, false, 0, 0, new ArrayList<>(), new ArrayList<>(),
                    arena, null, null, null, null);
            Cooldown cooldown = new Cooldown(UUID.randomUUID(), Cooldown.Type.Request,
                    UUID.randomUUID(), System.currentTimeMillis() + 60_000);
            snapshot(guild, arena, challenge, cooldown).writeTo(source.adapter, true);

            String staleId = UUID.randomUUID().toString();
            Map<String, String> stale = Collections.singletonMap(staleId,
                    "{\"id\":\"" + staleId + "\",\"name\":\"stale\"}");
            target.adapter.getGuildAdapter().saveGuildRecords(stale);

            capture(source).withGuildDeletes(Collections.singleton(staleId)).writeTo(target.adapter, true);

            assertEquals("migration-guild", target.guilds.getGuild(guild.getId().toString()).getName());
            assertTrue(target.arenas.getAllArenas().stream().anyMatch(saved -> saved.getId().equals(arena.getId())));
            assertTrue(target.challenges.challengeExists(challenge.getId().toString()));
            assertEquals(1, target.cooldowns.getAllCooldowns().size());
            assertFalse(target.guilds.guildExists(staleId));
        } finally {
            source.close();
            target.close();
        }
    }

    private void verifyFailedWriteCanRetry(DatabaseBackend targetBackend) throws Exception {
        requireSqlEndpoint(targetBackend);
        previousGson = getGson();
        setGson(new GsonBuilder().create());
        String prefix = "migration_retry_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + "_";
        Store source = store(DatabaseBackend.JSON, prefix + "s_", prefix + "source");
        Store target = store(targetBackend, prefix + "t_", prefix + "target");
        try {
            Guild guild = new Guild(UUID.randomUUID());
            guild.setName("retry-guild");
            PersistenceSnapshot snapshot = snapshot(guild, new Arena(UUID.randomUUID(), "retry-arena"),
                    null, null);
            snapshot.writeTo(source.adapter, false);

            if (targetBackend == DatabaseBackend.JSON) {
                Path guildData = tempDir.resolve(prefix + "target/data");
                java.nio.file.Files.deleteIfExists(guildData);
                java.nio.file.Files.write(guildData, new byte[] {1});
                org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                        () -> snapshot.writeTo(target.adapter, false));
                java.nio.file.Files.delete(guildData);
                java.nio.file.Files.createDirectories(guildData);
            } else {
                target.adapter.getDatabaseManager().getJdbi().useHandle(handle ->
                        handle.execute("DROP TABLE " + prefix + "t_guild"));
                org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                        () -> snapshot.writeTo(target.adapter, false));
                target.guilds.createContainer();
            }

            assertEquals("retry-guild", source.guilds.getGuild(guild.getId().toString()).getName());
            snapshot.writeTo(target.adapter, false);
            assertEquals("retry-guild", target.guilds.getGuild(guild.getId().toString()).getName());
        } finally {
            source.close();
            target.close();
        }
    }

    private Store store(DatabaseBackend backend, String prefix, String folder) throws Exception {
        DatabaseAdapter adapter = mock(DatabaseAdapter.class);
        when(adapter.getBackend()).thenReturn(backend);
        when(adapter.getSqlTablePrefix()).thenReturn(prefix);
        if (backend != DatabaseBackend.JSON) {
            DatabaseManager manager = mock(DatabaseManager.class);
            String jdbcUrl = jdbcUrl(backend, prefix);
            Jdbi jdbi = Jdbi.create(jdbcUrl,
                    System.getenv().getOrDefault("GUILDS_SQL_USER", "root"),
                    System.getenv().getOrDefault("GUILDS_SQL_PASSWORD", ""));
            jdbi.installPlugin(new SqlObjectPlugin());
            when(manager.getJdbi()).thenReturn(jdbi);
            when(adapter.getDatabaseManager()).thenReturn(manager);
        }
        Guilds plugin = mock(Guilds.class);
        when(plugin.getDataFolder()).thenReturn(tempDir.resolve(folder).toFile());
        GuildAdapter guilds = new GuildAdapter(plugin, adapter);
        ArenaAdapter arenas = new ArenaAdapter(plugin, adapter);
        ChallengeAdapter challenges = new ChallengeAdapter(plugin, adapter);
        CooldownAdapter cooldowns = new CooldownAdapter(plugin, adapter);
        guilds.createContainer();
        arenas.createContainer();
        challenges.createContainer();
        cooldowns.createContainer();
        when(adapter.getGuildAdapter()).thenReturn(guilds);
        when(adapter.getArenaAdapter()).thenReturn(arenas);
        when(adapter.getChallengeAdapter()).thenReturn(challenges);
        when(adapter.getCooldownAdapter()).thenReturn(cooldowns);
        return new Store(adapter, guilds, arenas, challenges, cooldowns);
    }

    private PersistenceSnapshot snapshot(Guild guild, Arena arena, GuildChallenge challenge, Cooldown cooldown) {
        Map<String, String> guilds = new LinkedHashMap<>();
        guilds.put(guild.getId().toString(), Guilds.getGson().toJson(guild, Guild.class));
        Map<String, String> arenas = new LinkedHashMap<>();
        if (arena != null) arenas.put(arena.getId().toString(), Guilds.getGson().toJson(arena, Arena.class));
        Map<String, String> challenges = new LinkedHashMap<>();
        if (challenge != null) challenges.put(challenge.getId().toString(), Guilds.getGson().toJson(challenge, GuildChallenge.class));
        return new PersistenceSnapshot(guilds, arenas, challenges,
                cooldown == null ? Collections.emptyList() : Collections.singletonList(cooldown));
    }

    private PersistenceSnapshot capture(Store store) throws Exception {
        Map<String, String> guilds = new LinkedHashMap<>();
        for (Guild guild : store.guilds.getAllGuilds()) {
            guilds.put(guild.getId().toString(), Guilds.getGson().toJson(guild, Guild.class));
        }
        Map<String, String> arenas = new LinkedHashMap<>();
        for (Arena arena : store.arenas.getAllArenas()) {
            arenas.put(arena.getId().toString(), Guilds.getGson().toJson(arena, Arena.class));
        }
        Map<String, String> challenges = new LinkedHashMap<>();
        for (GuildChallenge challenge : store.challenges.getAllChallenges()) {
            challenges.put(challenge.getId().toString(), Guilds.getGson().toJson(challenge, GuildChallenge.class));
        }
        return new PersistenceSnapshot(guilds, arenas, challenges, store.cooldowns.getAllCooldowns());
    }

    private String jdbcUrl(DatabaseBackend backend, String prefix) {
        if (backend == DatabaseBackend.SQLITE) {
            return "jdbc:sqlite:" + tempDir.resolve(prefix + "guilds.db");
        }
        String variable = backend == DatabaseBackend.MYSQL ? "GUILDS_MYSQL_JDBC_URL" : "GUILDS_MARIADB_JDBC_URL";
        String url = System.getenv(variable);
        if (url == null) return backend == DatabaseBackend.MYSQL
                ? "jdbc:mysql://localhost/guilds_test?useSSL=false&allowPublicKeyRetrieval=true"
                : "jdbc:mariadb://localhost/guilds_test";
        return url;
    }

    private static void requireSqlEndpoint(DatabaseBackend backend) {
        if (backend == DatabaseBackend.JSON || backend == DatabaseBackend.SQLITE) return;
        String variable = backend == DatabaseBackend.MYSQL ? "GUILDS_MYSQL_JDBC_URL" : "GUILDS_MARIADB_JDBC_URL";
        Assumptions.assumeTrue(System.getenv(variable) != null, variable + " is not configured");
    }

    private static Gson getGson() throws Exception {
        java.lang.reflect.Field field = Guilds.class.getDeclaredField("gson");
        field.setAccessible(true);
        return (Gson) field.get(null);
    }

    private static void setGson(Gson gson) throws Exception {
        java.lang.reflect.Field field = Guilds.class.getDeclaredField("gson");
        field.setAccessible(true);
        field.set(null, gson);
    }

    private static final class Store {
        private final DatabaseAdapter adapter;
        private final GuildAdapter guilds;
        private final ArenaAdapter arenas;
        private final ChallengeAdapter challenges;
        private final CooldownAdapter cooldowns;

        private Store(DatabaseAdapter adapter, GuildAdapter guilds, ArenaAdapter arenas,
                ChallengeAdapter challenges, CooldownAdapter cooldowns) {
            this.adapter = adapter;
            this.guilds = guilds;
            this.arenas = arenas;
            this.challenges = challenges;
            this.cooldowns = cooldowns;
        }

        private void close() {
            // Jdbi opens and closes each operation handle; no pool is held by this fixture.
        }
    }
}
