package me.glaremasters.guilds.database.cooldowns;

import com.google.gson.GsonBuilder;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.cooldowns.Cooldown;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.DatabaseBackend;
import me.glaremasters.guilds.database.cooldowns.provider.CooldownJsonProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CooldownAdapterStrictSaveTest {
    @TempDir Path temp;

    @BeforeAll
    static void initializeGson() throws Exception {
        Field gson = Guilds.class.getDeclaredField("gson");
        gson.setAccessible(true);
        gson.set(null, new GsonBuilder().setPrettyPrinting().create());
    }

    @Test
    void preservesExistingRowsAndUsesCaseInsensitiveTypeMatching() throws Exception {
        CooldownAdapter adapter = adapter("existing");
        adapter.createContainer();
        UUID owner = UUID.randomUUID();
        adapter.createCooldown(Cooldown.Type.Home, owner, 111L);
        UUID newOwner = UUID.randomUUID();

        adapter.saveCooldownsStrict(Arrays.asList(
                cooldown(Cooldown.Type.Home, owner, 222L),
                cooldown(Cooldown.Type.Join, newOwner, 333L)));

        List<Cooldown> stored = adapter.getAllCooldowns();
        assertEquals(2, stored.size());
        assertEquals(owner, stored.get(0).getCooldownOwner());
        assertEquals(111L, stored.get(0).getCooldownExpiry());
        assertEquals(newOwner, stored.get(1).getCooldownOwner());
    }

    @Test
    void persistsOnlyTheFirstInputDuplicate() throws Exception {
        CooldownAdapter adapter = adapter("duplicates");
        adapter.createContainer();
        UUID owner = UUID.randomUUID();

        adapter.saveCooldownsStrict(Arrays.asList(
                cooldown(Cooldown.Type.Request, owner, 111L),
                cooldown(Cooldown.Type.Request, owner, 222L)));

        assertEquals(1, adapter.getAllCooldowns().size());
        assertEquals(111L, adapter.getAllCooldowns().get(0).getCooldownExpiry());
    }

    @Test
    void emptyBatchDoesNotChangeFile() throws Exception {
        CooldownAdapter adapter = adapter("empty");
        adapter.createContainer();
        Path file = temp.resolve("empty/cooldowns/cooldowns.json");
        byte[] before = Files.readAllBytes(file);

        adapter.saveCooldownsStrict(Collections.emptyList());

        org.junit.jupiter.api.Assertions.assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void strictWriteFailureKeepsExistingFileAndReportsFailure() throws Exception {
        File folder = temp.resolve("failure/cooldowns").toFile();
        CooldownJsonProvider seed = new CooldownJsonProvider(folder);
        seed.createContainer(null);
        seed.createCooldown(null, "home", UUID.randomUUID().toString(), new java.sql.Timestamp(111L));
        Path file = folder.toPath().resolve("cooldowns.json");
        byte[] before = Files.readAllBytes(file);
        CooldownJsonProvider failing = new CooldownJsonProvider(folder) {
            @Override
            protected void writeCooldownFile(File target, List<Cooldown> cooldowns) throws IOException {
                throw new IOException("simulated write failure");
            }
        };

        assertThrows(IOException.class, () -> failing.saveCooldownsStrict(Arrays.asList(
                cooldown(Cooldown.Type.Join, UUID.randomUUID(), 222L),
                cooldown(Cooldown.Type.Buffs, UUID.randomUUID(), 333L))));
        org.junit.jupiter.api.Assertions.assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(1, seed.getAllCooldowns(null).size());
    }

    @Test
    void malformedExistingJsonReportsIOException() throws Exception {
        CooldownAdapter adapter = adapter("malformed");
        adapter.createContainer();
        Path file = temp.resolve("malformed/cooldowns/cooldowns.json");
        Files.write(file, "[null]".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThrows(IOException.class, () -> adapter.saveCooldownsStrict(
                Collections.singletonList(cooldown(Cooldown.Type.Home, UUID.randomUUID(), 222L))));
    }

    @Test
    void invalidInputsAreReportedAfterLaterValidCooldownsAreSaved() throws Exception {
        CooldownAdapter adapter = adapter("partial");
        adapter.createContainer();
        Cooldown valid = cooldown(Cooldown.Type.Join, UUID.randomUUID(), 333L);

        assertThrows(IOException.class, () -> adapter.saveCooldownsStrict(Arrays.asList(
                null,
                cooldown(Cooldown.Type.Home, UUID.randomUUID(), null),
                valid)));

        List<Cooldown> stored = adapter.getAllCooldowns();
        assertEquals(1, stored.size());
        assertEquals(valid.getCooldownOwner(), stored.get(0).getCooldownOwner());
    }

    @Test
    void batchWriteFailureFallsBackToPerRecordWrites() throws Exception {
        File folder = temp.resolve("fallback/cooldowns").toFile();
        CooldownJsonProvider seed = new CooldownJsonProvider(folder);
        seed.createContainer(null);
        UUID existingOwner = UUID.randomUUID();
        seed.createCooldown(null, "home", existingOwner.toString(), new java.sql.Timestamp(111L));
        int[] writes = {0};
        CooldownJsonProvider fallback = new CooldownJsonProvider(folder) {
            @Override
            protected void writeCooldownFile(File target, List<Cooldown> cooldowns) throws IOException {
                if (++writes[0] == 1) throw new IOException("simulated batch write failure");
                super.writeCooldownFile(target, cooldowns);
            }
        };
        UUID duplicateOwner = UUID.randomUUID();
        UUID laterOwner = UUID.randomUUID();

        fallback.saveCooldownsStrict(Arrays.asList(
                cooldown(Cooldown.Type.Home, existingOwner, 222L),
                cooldown(Cooldown.Type.Join, duplicateOwner, 333L),
                cooldown(Cooldown.Type.Join, duplicateOwner, 444L),
                cooldown(Cooldown.Type.Buffs, laterOwner, 555L)));

        List<Cooldown> stored = fallback.getAllCooldowns(null);
        assertEquals(3, stored.size());
        assertEquals(existingOwner, stored.get(0).getCooldownOwner());
        assertEquals(333L, stored.get(1).getCooldownExpiry());
        assertEquals(laterOwner, stored.get(2).getCooldownOwner());
        assertEquals(3, writes[0]);
    }

    @Test
    void failedFallbackRecordDoesNotPreventLaterRecordFromSaving() throws Exception {
        File folder = temp.resolve("partial-fallback/cooldowns").toFile();
        CooldownJsonProvider seed = new CooldownJsonProvider(folder);
        seed.createContainer(null);
        UUID existingOwner = UUID.randomUUID();
        seed.createCooldown(null, "home", existingOwner.toString(), new java.sql.Timestamp(111L));
        int[] writes = {0};
        CooldownJsonProvider fallback = new CooldownJsonProvider(folder) {
            @Override
            protected void writeCooldownFile(File target, List<Cooldown> cooldowns) throws IOException {
                writes[0]++;
                if (writes[0] <= 2) throw new IOException("simulated write failure " + writes[0]);
                super.writeCooldownFile(target, cooldowns);
            }
        };
        UUID firstOwner = UUID.randomUUID();
        UUID laterOwner = UUID.randomUUID();

        assertThrows(IOException.class, () -> fallback.saveCooldownsStrict(Arrays.asList(
                cooldown(Cooldown.Type.Join, firstOwner, 222L),
                cooldown(Cooldown.Type.Buffs, laterOwner, 333L))));

        List<Cooldown> stored = fallback.getAllCooldowns(null);
        assertEquals(2, stored.size());
        assertEquals(existingOwner, stored.get(0).getCooldownOwner());
        assertEquals(laterOwner, stored.get(1).getCooldownOwner());
        assertEquals(3, writes[0]);
    }

    @Test
    void completedBatchWithReportedFailureDoesNotDuplicateDuringFallback() throws Exception {
        File folder = temp.resolve("ambiguous-fallback/cooldowns").toFile();
        CooldownJsonProvider seed = new CooldownJsonProvider(folder);
        seed.createContainer(null);
        int[] writes = {0};
        CooldownJsonProvider fallback = new CooldownJsonProvider(folder) {
            @Override
            protected void writeCooldownFile(File target, List<Cooldown> cooldowns) throws IOException {
                writes[0]++;
                if (writes[0] == 1) {
                    super.writeCooldownFile(target, cooldowns);
                    throw new IOException("simulated ambiguous completion");
                }
                super.writeCooldownFile(target, cooldowns);
            }
        };
        UUID firstOwner = UUID.randomUUID();
        UUID secondOwner = UUID.randomUUID();

        fallback.saveCooldownsStrict(Arrays.asList(
                cooldown(Cooldown.Type.Home, firstOwner, 111L),
                cooldown(Cooldown.Type.Join, secondOwner, 222L)));

        List<Cooldown> stored = fallback.getAllCooldowns(null);
        assertEquals(2, stored.size());
        assertEquals(firstOwner, stored.get(0).getCooldownOwner());
        assertEquals(secondOwner, stored.get(1).getCooldownOwner());
        assertEquals(1, writes[0]);
    }

    private CooldownAdapter adapter(String name) throws IOException {
        Guilds guilds = Mockito.mock(Guilds.class);
        Mockito.when(guilds.getDataFolder()).thenReturn(temp.resolve(name).toFile());
        DatabaseAdapter db = Mockito.mock(DatabaseAdapter.class);
        Mockito.when(db.getBackend()).thenReturn(DatabaseBackend.JSON);
        return new CooldownAdapter(guilds, db);
    }

    private Cooldown cooldown(Cooldown.Type type, UUID owner, Long expiry) {
        return new Cooldown(UUID.randomUUID(), type, owner, expiry);
    }
}
