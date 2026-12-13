package me.glaremasters.guilds.database;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MigrationLifecycleTest {

    @Test
    void abortResumesSubmissionsAndReleasesShutdownWaiters() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        MigrationLifecycle migration = new MigrationLifecycle(writer);
        CountDownLatch waiterStarted = new CountDownLatch(1);
        AtomicBoolean waitReturned = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            waiterStarted.countDown();
            migration.await();
            waitReturned.set(true);
        });

        migration.begin();
        assertFalse(writer.trySubmit(() -> {}));
        waiter.start();
        assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));
        assertFalse(waitReturned.get());

        migration.finish();
        waiter.join(5_000);

        assertTrue(waitReturned.get());
        assertFalse(migration.isMigrating());
        assertTrue(writer.trySubmit(() -> {}));
        writer.shutdown();
    }

    @Test
    void failedDrainAbortsMigrationAndReopensWriter() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        MigrationLifecycle migration = new MigrationLifecycle(writer);
        writer.submit(() -> { throw new IllegalStateException("expected failure"); });

        assertThrows(IOException.class, migration::begin);

        assertFalse(migration.isMigrating());
        assertTrue(writer.trySubmit(() -> {}));
        writer.shutdown();
    }

    @Test
    void cleanupReleasesMigrationWaitersEvenIfWriterWasAlreadyStopped() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        MigrationLifecycle migration = new MigrationLifecycle(writer);
        migration.begin();
        writer.shutdown();

        migration.finish();
        migration.await();

        assertFalse(migration.isMigrating());
    }

    @Test
    void retainsDeletionRejectedDuringMigrationUntilWriterResumes() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        MigrationLifecycle migration = new MigrationLifecycle(writer);
        Set<String> pendingDeletes = ConcurrentHashMap.newKeySet();
        pendingDeletes.add("guild-id");

        migration.begin();
        assertFalse(writer.trySubmit(() -> pendingDeletes.remove("guild-id")));
        assertTrue(pendingDeletes.contains("guild-id"));

        migration.finish();
        for (String id : pendingDeletes) writer.submit(() -> pendingDeletes.remove(id));
        writer.drain();
        writer.shutdown();

        assertTrue(pendingDeletes.isEmpty());
    }

    @Test
    void partialStartupShutdownClosesUnusedWriter() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        MigrationLifecycle migration = new MigrationLifecycle(writer);

        migration.shutdown();

        assertFalse(writer.trySubmit(() -> {}));
    }

    @Test
    void shutdownWaitsForMigrationCleanupBeforeStoppingWriter() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        MigrationLifecycle migration = new MigrationLifecycle(writer);
        CountDownLatch shutdownStarted = new CountDownLatch(1);
        AtomicBoolean shutdownFinished = new AtomicBoolean();

        migration.begin();
        Thread shutdown = new Thread(() -> {
            shutdownStarted.countDown();
            migration.await();
            try {
                migration.shutdown();
                shutdownFinished.set(true);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        shutdown.start();

        assertTrue(shutdownStarted.await(5, TimeUnit.SECONDS));
        Thread.sleep(50L);
        assertFalse(shutdownFinished.get());
        assertFalse(writer.trySubmit(() -> {}));

        migration.finish();
        shutdown.join(5_000L);

        assertTrue(shutdownFinished.get());
        assertFalse(writer.trySubmit(() -> {}));
    }
}
