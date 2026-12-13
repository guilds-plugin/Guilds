package me.glaremasters.guilds.database;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderedPersistenceWriterTest {

    @Test
    void executesSubmittedWorkInOrderWithoutOverlap() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicBoolean active = new AtomicBoolean();
        AtomicBoolean overlapped = new AtomicBoolean();
        List<Integer> order = Collections.synchronizedList(new ArrayList<>());

        writer.submit(() -> {
            active.set(true);
            firstStarted.countDown();
            await(releaseFirst);
            order.add(1);
            active.set(false);
        });
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS));
        writer.submit(() -> {
            if (!active.compareAndSet(false, true)) overlapped.set(true);
            order.add(2);
            active.set(false);
        });

        releaseFirst.countDown();
        writer.drain();
        writer.shutdown();

        assertEquals(List.of(1, 2), order);
        assertFalse(overlapped.get());
    }

    @Test
    void drainWaitsForEveryTaskAndReportsFailuresAfterLaterWorkRuns() {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        AtomicBoolean laterTaskRan = new AtomicBoolean();
        writer.submit(() -> {
            throw new IllegalStateException("expected test failure");
        });
        writer.submit(() -> laterTaskRan.set(true));

        assertThrows(IOException.class, writer::drain);
        assertTrue(laterTaskRan.get());
        assertDoesNotThrow(writer::shutdown);
    }

    @Test
    void deletionStaysBehindAnEarlierSave() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        AtomicReference<String> storedRecord = new AtomicReference<>();
        CountDownLatch saveStarted = new CountDownLatch(1);
        CountDownLatch finishSave = new CountDownLatch(1);

        writer.submit(() -> {
            saveStarted.countDown();
            await(finishSave);
            storedRecord.set("guild-json");
        });
        assertTrue(saveStarted.await(5, TimeUnit.SECONDS));
        writer.submit(() -> storedRecord.set(null));
        finishSave.countDown();
        writer.drain();
        writer.shutdown();

        assertNull(storedRecord.get());
    }

    @Test
    void shutdownWaitsForQueuedWorkAndRejectsNewSubmissions() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter(executor);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        writer.submit(() -> {
            started.countDown();
            await(release);
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));

        ExecutorService shutdownThread = Executors.newSingleThreadExecutor();
        Future<?> shutdown = shutdownThread.submit(() -> {
            try {
                writer.shutdown();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(50);
        assertFalse(shutdown.isDone());
        release.countDown();
        shutdown.get(5, TimeUnit.SECONDS);
        shutdownThread.shutdownNow();

        assertTrue(executor.isTerminated());
        assertThrows(IllegalStateException.class, () -> writer.submit(() -> {}));
    }

    @Test
    void trySubmitReportsMigrationPauseWithoutThrowing() throws Exception {
        OrderedPersistenceWriter writer = new OrderedPersistenceWriter();
        writer.pauseAndDrain();

        assertFalse(writer.trySubmit(() -> {}));

        writer.resume();
        assertTrue(writer.trySubmit(() -> {}));
        writer.shutdown();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for latch");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

}
