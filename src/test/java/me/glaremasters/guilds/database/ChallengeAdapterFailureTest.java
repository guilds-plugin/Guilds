package me.glaremasters.guilds.database;

import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.database.challenges.ChallengeAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChallengeAdapterFailureTest {
    @TempDir
    Path tempDir;

    @Test
    void singleRecordJsonWriteFailurePropagatesAndCanBeRetried() throws Exception {
        Guilds guilds = mock(Guilds.class);
        when(guilds.getDataFolder()).thenReturn(tempDir.toFile());
        DatabaseAdapter database = mock(DatabaseAdapter.class);
        when(database.getBackend()).thenReturn(DatabaseBackend.JSON);
        ChallengeAdapter adapter = new ChallengeAdapter(guilds, database);
        adapter.createContainer();

        String id = UUID.randomUUID().toString();
        Path blockedRecord = tempDir.resolve("challenges").resolve(id + ".json");
        Files.createDirectory(blockedRecord);
        Map<String, String> record = Map.of(id, "{\"completed\":true}");

        assertThrows(IOException.class, () -> adapter.saveChallengeRecords(record));

        Files.delete(blockedRecord);
        adapter.saveChallengeRecords(record);
        assertTrue(Files.isRegularFile(blockedRecord));
    }
}
