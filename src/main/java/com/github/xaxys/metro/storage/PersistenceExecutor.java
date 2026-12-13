package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.state.RegistryDelta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Single-threaded FIFO write queue wrapping a {@link MetroStorage} backend (spec 3).
 *
 * <p>Mutations update {@code MetroRegistry} on the Bukkit main thread and enqueue their
 * {@link StorageOp} batch here so fsync never stalls the server tick loop while strict ordering
 * is preserved. {@link #shutdownAndClose(long)} drains all queued batches before closing the
 * underlying storage.
 */
public final class PersistenceExecutor implements AutoCloseable {

    public static final long DEFAULT_SHUTDOWN_TIMEOUT_MS = 30000L;

    private final MetroStorage storage;
    private final StorageLogger logger;
    private final ExecutorService executor;
    private final Object lifecycleLock = new Object();
    private final AtomicInteger pendingBatches = new AtomicInteger();
    private final AtomicLong completedBatches = new AtomicLong();
    private final AtomicLong failedBatches = new AtomicLong();
    private volatile String lastErrorKey;
    private volatile boolean shutdown;
    private volatile boolean closed;

    public PersistenceExecutor(MetroStorage storage, StorageLogger logger) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.logger = logger == null ? StorageLogger.NOOP : logger;
        this.executor = Executors.newSingleThreadExecutor(new PersistenceThreadFactory());
    }

    public CompletableFuture<Void> submit(RegistryDelta delta) {
        Objects.requireNonNull(delta, "delta");
        return submit(StorageOp.fromDelta(delta));
    }

    public CompletableFuture<Void> submit(List<StorageOp> ops) {
        Objects.requireNonNull(ops, "ops");
        if (ops.isEmpty()) {
            synchronized (lifecycleLock) {
                if (shutdown) {
                    return failedFuture(new StorageException("storage.error.executor-shutdown"));
                }
            }
            return CompletableFuture.completedFuture(null);
        }
        final List<StorageOp> batch = Collections.unmodifiableList(new ArrayList<StorageOp>(ops));
        final CompletableFuture<Void> future = new CompletableFuture<Void>();
        synchronized (lifecycleLock) {
            if (shutdown) {
                future.completeExceptionally(new StorageException("storage.error.executor-shutdown"));
                return future;
            }
            pendingBatches.incrementAndGet();
            try {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        runBatch(batch, future);
                    }
                });
            } catch (RejectedExecutionException e) {
                pendingBatches.decrementAndGet();
                future.completeExceptionally(new StorageException("storage.error.executor-shutdown", e));
            }
        }
        return future;
    }

    /**
     * Blocks until every batch submitted before this call has finished executing on the
     * persistence thread. If shutdown is in progress, awaits executor drain instead of returning
     * early; if already closed, throws {@link StorageException}.
     */
    public void flush() throws StorageException {
        Future<Void> barrier = null;
        boolean awaitShutdownDrain = false;
        synchronized (lifecycleLock) {
            if (closed) {
                throw new StorageException("storage.error.executor-shutdown");
            }
            if (shutdown) {
                awaitShutdownDrain = true;
            } else {
                try {
                    barrier = executor.submit(new Callable<Void>() {
                        @Override
                        public Void call() {
                            return null;
                        }
                    });
                } catch (RejectedExecutionException e) {
                    awaitShutdownDrain = true;
                }
            }
        }
        if (awaitShutdownDrain) {
            try {
                while (!executor.isTerminated()) {
                    if (executor.awaitTermination(50L, TimeUnit.MILLISECONDS)) {
                        return;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new StorageException("storage.error.flush-interrupted", e);
            }
            return;
        }
        try {
            barrier.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StorageException("storage.error.flush-interrupted", e);
        } catch (ExecutionException e) {
            throw new StorageException("storage.error.flush-failed", e.getCause());
        }
    }

    /**
     * Stops accepting new batches, drains all queued batches up to {@code timeoutMillis}, and
     * closes the underlying {@link MetroStorage}.
     *
     * @return {@code true} if all queued batches drained before the timeout elapsed
     */
    public boolean shutdownAndClose(long timeoutMillis) throws StorageException {
        synchronized (lifecycleLock) {
            if (closed) {
                return true;
            }
            shutdown = true;
            executor.shutdown();
        }
        boolean drained = awaitDrain(Math.max(0L, timeoutMillis));
        if (!drained) {
            int remaining = pendingBatches.get();
            logger.warn("storage.shutdown-timeout", Long.valueOf(timeoutMillis), Integer.valueOf(remaining));
            executor.shutdownNow();
            awaitDrain(2000L);
        }
        StorageException closeError = null;
        synchronized (lifecycleLock) {
            if (!closed) {
                closed = true;
                try {
                    storage.close();
                } catch (StorageException e) {
                    closeError = e;
                    logger.severe(e, "storage.close-failed", e.errorKey());
                }
            }
        }
        if (closeError != null) {
            throw closeError;
        }
        return drained;
    }

    @Override
    public void close() throws StorageException {
        shutdownAndClose(DEFAULT_SHUTDOWN_TIMEOUT_MS);
    }

    public MetroStorage storage() {
        return storage;
    }

    public int pendingBatches() {
        return pendingBatches.get();
    }

    public long completedBatches() {
        return completedBatches.get();
    }

    public long failedBatches() {
        return failedBatches.get();
    }

    public String lastErrorKey() {
        return lastErrorKey;
    }

    public boolean isShutdown() {
        return shutdown;
    }

    /** Key/value diagnostics snapshot for {@code /metro debug storage}. */
    public Map<String, String> diagnostics() {
        Map<String, String> map = new LinkedHashMap<String, String>(storage.diagnostics());
        map.put("queue.pending", Integer.toString(pendingBatches.get()));
        map.put("queue.completed", Long.toString(completedBatches.get()));
        map.put("queue.failed", Long.toString(failedBatches.get()));
        map.put("queue.shutdown", Boolean.toString(shutdown));
        String errorKey = lastErrorKey;
        if (errorKey != null) {
            map.put("queue.last_error", errorKey);
        }
        return Collections.unmodifiableMap(map);
    }

    private void runBatch(List<StorageOp> batch, CompletableFuture<Void> future) {
        try {
            storage.apply(batch);
            completedBatches.incrementAndGet();
            future.complete(null);
        } catch (Throwable t) {
            failedBatches.incrementAndGet();
            String errorKey = t instanceof StorageException
                    ? ((StorageException) t).errorKey()
                    : t.getClass().getSimpleName();
            lastErrorKey = errorKey;
            logger.severe(t, "storage.write-failed", errorKey);
            future.completeExceptionally(t);
        } finally {
            pendingBatches.decrementAndGet();
        }
    }

    private boolean awaitDrain(long timeoutMillis) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        boolean interrupted = false;
        try {
            while (true) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    return executor.isTerminated();
                }
                try {
                    if (executor.awaitTermination(remainingNanos, TimeUnit.NANOSECONDS)) {
                        return true;
                    }
                    return executor.isTerminated();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static CompletableFuture<Void> failedFuture(Throwable error) {
        CompletableFuture<Void> future = new CompletableFuture<Void>();
        future.completeExceptionally(error);
        return future;
    }

    private static final class PersistenceThreadFactory implements ThreadFactory {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "Metro-Persistence");
            thread.setDaemon(false);
            return thread;
        }
    }
}
