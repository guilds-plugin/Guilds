package me.glaremasters.guilds.database.cooldowns;

import me.glaremasters.guilds.cooldowns.Cooldown;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.DatabaseBackend;
import me.glaremasters.guilds.database.DatabaseManager;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.sqlobject.SqlObjectPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CooldownAdapterStrictSqlSaveTest {
    @Test
    void nullCollectionReportsIOException() throws Exception {
        try (SqlFixture fixture = new SqlFixture()) {
            assertThrows(IOException.class, () -> fixture.adapter.saveCooldownsStrict(null));
        }
    }

    @Test
    void nullEntryReportsIOExceptionAndLaterValidEntryIsSaved() throws Exception {
        try (SqlFixture fixture = new SqlFixture()) {
            Cooldown valid = new Cooldown(UUID.randomUUID(), Cooldown.Type.Home, UUID.randomUUID(), 123L);

            assertThrows(IOException.class, () -> fixture.adapter.saveCooldownsStrict(Arrays.asList(null, valid)));

            List<Cooldown> stored = fixture.adapter.getAllCooldowns();
            assertEquals(1, stored.size());
            assertEquals(valid.getCooldownOwner(), stored.get(0).getCooldownOwner());
        }
    }

    private static class SqlFixture implements AutoCloseable {
        private final Handle keepAlive;
        private final CooldownAdapter adapter;

        private SqlFixture() throws IOException {
            Jdbi jdbi = Jdbi.create("jdbc:sqlite:file:strict-cooldowns?mode=memory&cache=shared");
            jdbi.installPlugin(new SqlObjectPlugin());
            keepAlive = jdbi.open();
            DatabaseManager manager = Mockito.mock(DatabaseManager.class);
            Mockito.when(manager.getJdbi()).thenReturn(jdbi);
            DatabaseAdapter database = Mockito.mock(DatabaseAdapter.class);
            Mockito.when(database.getBackend()).thenReturn(DatabaseBackend.SQLITE);
            Mockito.when(database.getSqlTablePrefix()).thenReturn("strict_");
            Mockito.when(database.getDatabaseManager()).thenReturn(manager);
            adapter = new CooldownAdapter(null, database);
            adapter.createContainer();
        }

        @Override
        public void close() {
            keepAlive.close();
        }
    }
}
