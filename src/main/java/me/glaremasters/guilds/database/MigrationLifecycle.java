package me.glaremasters.guilds.database;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import me.glaremasters.guilds.utils.LoggingUtils;

/** Coordinates migration pauses with persistence submissions and plugin shutdown. */
public final class MigrationLifecycle {
    private final OrderedPersistenceWriter writer;
    private final AtomicBoolean migrating = new AtomicBoolean();
    private volatile CountDownLatch finished = new CountDownLatch(0);

    public MigrationLifecycle(OrderedPersistenceWriter writer) {
        this.writer = writer;
    }

    public boolean isMigrating() {
        return migrating.get();
    }

    public void begin() throws IOException {
        if (!migrating.compareAndSet(false, true)) {
            throw new IOException("A storage migration is already in progress");
        }
        finished = new CountDownLatch(1);
        try {
            writer.pauseAndDrain();
        } catch (IOException | RuntimeException e) {
            finish();
            throw e;
        }
    }

    /** Resumes persistence and releases shutdown waiters even if the writer has stopped. */
    public void finish() {
        try {
            writer.resume();
        } catch (IllegalStateException e) {
            LoggingUtils.warn("Persistence writer could not resume after storage migration cleanup.", e);
        } finally {
            migrating.set(false);
            finished.countDown();
        }
    }

    public void await() {
        boolean interrupted = false;
        while (migrating.get()) {
            try {
                finished.await();
            } catch (InterruptedException e) {
                interrupted = true;
                LoggingUtils.warn("Interrupted while waiting for storage migration before shutdown; continuing to wait to protect the database.", e);
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    public void shutdown() throws IOException {
        writer.shutdown();
    }
}
