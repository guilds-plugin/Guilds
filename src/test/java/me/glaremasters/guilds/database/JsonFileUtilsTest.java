package me.glaremasters.guilds.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class JsonFileUtilsTest {
    @TempDir
    Path tempDir;

    @Test
    void findsCanonicalJsonPath() throws IOException {
        Path folder = Files.createDirectory(tempDir.resolve("guilds"));
        Path record = Files.createFile(folder.resolve("guild-id.json"));

        assertEquals(record.toFile(), JsonFileUtils.findDataFile(folder.toFile(), "guild-id"));
    }

    @Test
    void findsExistingFilesWithLegacyExtensions() throws IOException {
        Path folder = Files.createDirectory(tempDir.resolve("guilds"));
        Path record = Files.createFile(folder.resolve("guild-id.backup"));

        assertEquals(record.toFile(), JsonFileUtils.findDataFile(folder.toFile(), "guild-id"));
    }

    @Test
    void doesNotResolveAnIdOutsideTheDataFolder() throws IOException {
        Path folder = Files.createDirectory(tempDir.resolve("guilds"));
        Files.createFile(tempDir.resolve("outside.json"));

        assertNull(JsonFileUtils.findDataFile(folder.toFile(), "../outside"));
    }

    @Test
    void removesTemporaryFileWhenWriteThrowsRuntimeException() throws IOException {
        Path target = tempDir.resolve("atomic.json");

        try (org.mockito.MockedStatic<Files> files = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            files.when(() -> Files.write(any(Path.class), any(byte[].class)))
                    .thenThrow(new IllegalStateException("simulated write failure"));

            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> JsonFileUtils.writeAtomically(target.toFile(), "payload"));
        }

        try (Stream<Path> files = Files.list(tempDir)) {
            assertNull(files.findAny().orElse(null));
        }
    }

    @Test
    void missingDirectoryReturnsNoRecord() {
        File missingFolder = tempDir.resolve("missing").toFile();

        assertNull(JsonFileUtils.findDataFile(missingFolder, "guild-id"));
    }
}
