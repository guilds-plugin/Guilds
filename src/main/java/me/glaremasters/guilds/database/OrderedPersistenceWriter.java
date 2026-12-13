package me.glaremasters.guilds.database;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.concurrent.TimeUnit;
import me.glaremasters.guilds.utils.LoggingUtils;

/** Runs immutable persistence work in submission order on one background thread. */
public final class OrderedPersistenceWriter implements AutoCloseable {
    private final ExecutorService executor;
    private final List<Future<?>> pending = new ArrayList<>();
    private final List<IOException> observedFailures = new ArrayList<>();
    private boolean accepting = true;

    public OrderedPersistenceWriter() {
        this(Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Guilds-Persistence");
            thread.setDaemon(true);
            return thread;
        }));
    }

    OrderedPersistenceWriter(ExecutorService executor) {
        this.executor = executor;
    }

    public synchronized Future<?> submit(Runnable work) {
        if (!accepting) {
            throw new IllegalStateException("Persistence writer is shutting down");
        }
        reapCompleted();
        Future<?> future = executor.submit(work);
        pending.add(future);
        return future;
    }

    /** Returns false when a migration or shutdown has paused submissions. */
    public synchronized boolean trySubmit(Runnable work) {
        if (!accepting) return false;
        submit(work);
        return true;
    }

    public synchronized Future<?> submit(PersistenceSnapshot snapshot, DatabaseAdapter adapter,
            boolean includeCooldowns) {
        return submit(() -> {
            try {
                snapshot.writeTo(adapter, includeCooldowns);
            } catch (IOException e) {
                throw new PersistenceFailureException(e);
            }
        });
    }

    public synchronized boolean hasPendingWork() {
        reapCompleted();
        return pending.stream().anyMatch(future -> !future.isDone());
    }

    /** Waits for every task submitted before this call and reports any failures. */
    public void drain() throws IOException {
        List<Future<?>> work;
        List<IOException> previouslyObserved;
        synchronized (this) {
            work = new ArrayList<>(pending);
            previouslyObserved = new ArrayList<>(observedFailures);
            observedFailures.clear();
        }

        IOException failure = null;
        for (IOException observed : previouslyObserved) failure = appendFailure(failure, observed);
        boolean interrupted = false;
        for (Future<?> future : work) {
            while (true) {
                try {
                    future.get();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                    IOException interruptedFailure = new IOException("Interrupted while waiting for persistence work", e);
                    if (failure == null) failure = interruptedFailure;
                    else failure.addSuppressed(interruptedFailure);
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    IOException taskFailure = new IOException("A persistence task failed", cause);
                    if (failure == null) failure = taskFailure;
                    else failure.addSuppressed(taskFailure);
                    break;
                }
            }
        }
        if (work.stream().allMatch(Future::isDone)) {
            synchronized (this) {
                pending.removeAll(work);
            }
        }
        if (failure != null) {
            if (interrupted) Thread.currentThread().interrupt();
            throw failure;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    /** Prevents new submissions until {@link #resume()} and waits for all prior work. */
    public void pauseAndDrain() throws IOException {
        synchronized (this) {
            if (!accepting) throw new IllegalStateException("Persistence writer is already paused");
            accepting = false;
        }
        try {
            drain();
        } catch (IOException | RuntimeException e) {
            synchronized (this) {
                accepting = true;
            }
            throw e;
        }
    }

    public synchronized void resume() {
        if (executor.isShutdown()) throw new IllegalStateException("Persistence writer is shut down");
        accepting = true;
    }

    /** Stops accepting work, completes queued work, and shuts down the worker. */
    public void shutdown() throws IOException {
        synchronized (this) {
            accepting = false;
            executor.shutdown();
        }
        IOException failure = null;
        try {
            drain();
        } catch (IOException e) {
            failure = e;
        }
        boolean interrupted = false;
        while (!executor.isTerminated()) {
            try {
                if (!executor.awaitTermination(1, TimeUnit.SECONDS)) continue;
            } catch (InterruptedException e) {
                interrupted = true;
                IOException interruptedFailure = new IOException("Interrupted while shutting down the persistence worker", e);
                if (failure == null) failure = interruptedFailure;
                else failure.addSuppressed(interruptedFailure);
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        shutdown();
    }

    private static final class PersistenceFailureException extends RuntimeException {
        private PersistenceFailureException(IOException cause) {
            super(cause);
        }
    }

    private void reapCompleted() {
        for (int index = 0; index < pending.size();) {
            Future<?> future = pending.get(index);
            if (!future.isDone()) {
                index++;
                continue;
            }
            try {
                future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                index++;
            } catch (ExecutionException e) {
                IOException failure = new IOException("An asynchronous persistence task failed", e.getCause());
                LoggingUtils.log(Level.SEVERE, failure.getMessage(), failure.getCause());
                observedFailures.add(failure);
            }
            pending.remove(index);
        }
    }

    private static IOException appendFailure(IOException failure, IOException next) {
        if (failure == null) return next;
        failure.addSuppressed(next);
        return failure;
    }
}
