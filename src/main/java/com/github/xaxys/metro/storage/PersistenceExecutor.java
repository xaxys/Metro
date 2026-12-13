package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.state.RegistryDelta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Single-threaded FIFO write queue with group-commit and platform-update coalescing wrapping a
 * {@link MetroStorage} backend (spec 3).
 *
 * <p>Mutations update {@code MetroRegistry} on the Bukkit main thread and enqueue their
 * {@link StorageOp} batch here so fsync never stalls the server tick loop while strict ordering
 * is preserved. When multiple batches queue up concurrently (for example during rapid destination
 * cycling), the worker drains them together, coalesces superseded {@code PUT_PLATFORM} updates
 * for the same platform when no intervening delete/structural op interferes, and commits the
 * merged list in a single {@link MetroStorage#apply(List)} call (one SQLite transaction or one
 * Bitcask fsync). If a merged group fails, the worker falls back to applying each batch
 * individually in FIFO order so valid batches still commit cleanly.
 */
public final class PersistenceExecutor implements AutoCloseable {

    public static final long DEFAULT_SHUTDOWN_TIMEOUT_MS = 30000L;

    private static final QueueItem POISON_PILL = new QueueItem() {
    };

    private final MetroStorage storage;
    private final StorageLogger logger;
    private final BlockingQueue<QueueItem> queue = new LinkedBlockingQueue<QueueItem>();
    private final Thread workerThread;
    private final Object lifecycleLock = new Object();
    private final AtomicInteger pendingBatches = new AtomicInteger();
    private final AtomicLong completedBatches = new AtomicLong();
    private final AtomicLong failedBatches = new AtomicLong();
    private final AtomicLong commitCount = new AtomicLong();
    private volatile String lastErrorKey;
    private volatile boolean shutdown;
    private volatile boolean closed;

    public PersistenceExecutor(MetroStorage storage, StorageLogger logger) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.logger = logger == null ? StorageLogger.NOOP : logger;
        this.workerThread = new Thread(new Runnable() {
            @Override
            public void run() {
                workerLoop();
            }
        }, "Metro-Persistence");
        this.workerThread.setDaemon(false);
        this.workerThread.start();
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
            queue.offer(new BatchItem(batch, future));
        }
        return future;
    }

    /**
     * Blocks until every batch submitted before this call has finished executing on the
     * persistence thread. If shutdown is in progress, awaits worker drain instead of returning
     * early; if already closed, throws {@link StorageException}.
     */
    public void flush() throws StorageException {
        CompletableFuture<Void> barrier = null;
        boolean awaitShutdownDrain = false;
        synchronized (lifecycleLock) {
            if (closed) {
                throw new StorageException("storage.error.executor-shutdown");
            }
            if (shutdown) {
                awaitShutdownDrain = true;
            } else {
                barrier = new CompletableFuture<Void>();
                queue.offer(new FlushItem(barrier));
            }
        }
        if (awaitShutdownDrain) {
            try {
                while (workerThread.isAlive()) {
                    workerThread.join(50L);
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
            Throwable cause = e.getCause();
            if (cause instanceof StorageException) {
                throw (StorageException) cause;
            }
            throw new StorageException("storage.error.flush-failed", cause);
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
            if (!shutdown) {
                shutdown = true;
                queue.offer(POISON_PILL);
            }
        }
        boolean drained = awaitDrain(Math.max(0L, timeoutMillis));
        if (!drained) {
            int remaining = pendingBatches.get();
            logger.warn("storage.shutdown-timeout", Long.valueOf(timeoutMillis), Integer.valueOf(remaining));
            workerThread.interrupt();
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

    /** Total number of physical {@link MetroStorage#apply(List)} commits executed (may be &lt;= completedBatches). */
    public long commitCount() {
        return commitCount.get();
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
        map.put("queue.commits", Long.toString(commitCount.get()));
        map.put("queue.failed", Long.toString(failedBatches.get()));
        map.put("queue.shutdown", Boolean.toString(shutdown));
        String errorKey = lastErrorKey;
        if (errorKey != null) {
            map.put("queue.last_error", errorKey);
        }
        return Collections.unmodifiableMap(map);
    }

    private void workerLoop() {
        List<QueueItem> drained = new ArrayList<QueueItem>();
        List<BatchItem> batchGroup = new ArrayList<BatchItem>();
        List<FlushItem> flushBarriers = new ArrayList<FlushItem>();
        try {
            while (true) {
                QueueItem first;
                try {
                    first = queue.take();
                } catch (InterruptedException e) {
                    if (shutdown) {
                        return;
                    }
                    continue;
                }
                drained.clear();
                drained.add(first);
                queue.drainTo(drained);

                batchGroup.clear();
                flushBarriers.clear();
                boolean stopAfterGroup = false;
                for (int i = 0; i < drained.size(); i++) {
                    QueueItem item = drained.get(i);
                    if (item == POISON_PILL) {
                        stopAfterGroup = true;
                    } else if (item instanceof BatchItem) {
                        batchGroup.add((BatchItem) item);
                    } else if (item instanceof FlushItem) {
                        flushBarriers.add((FlushItem) item);
                    }
                }

                if (!batchGroup.isEmpty()) {
                    runBatchGroup(batchGroup);
                }
                for (int i = 0; i < flushBarriers.size(); i++) {
                    flushBarriers.get(i).barrier.complete(null);
                }
                if (stopAfterGroup) {
                    return;
                }
            }
        } finally {
            // Complete any remaining queued items if the worker exited early on forced shutdown timeout.
            List<QueueItem> leftover = new ArrayList<QueueItem>();
            queue.drainTo(leftover);
            StorageException shutdownEx = new StorageException("storage.error.executor-shutdown");
            for (int i = 0; i < leftover.size(); i++) {
                QueueItem item = leftover.get(i);
                if (item instanceof BatchItem) {
                    ((BatchItem) item).future.completeExceptionally(shutdownEx);
                    pendingBatches.decrementAndGet();
                } else if (item instanceof FlushItem) {
                    ((FlushItem) item).barrier.completeExceptionally(shutdownEx);
                }
            }
        }
    }

    private void runBatchGroup(List<BatchItem> group) {
        if (group.size() == 1) {
            runSingleBatch(group.get(0));
            return;
        }
        List<StorageOp> merged = coalesceOps(group);
        try {
            storage.apply(merged);
            commitCount.incrementAndGet();
            completedBatches.addAndGet(group.size());
            pendingBatches.addAndGet(-group.size());
            for (int i = 0; i < group.size(); i++) {
                group.get(i).future.complete(null);
            }
        } catch (Throwable ignoredGroupFailure) {
            if (shutdown && Thread.currentThread().isInterrupted()) {
                StorageException shutdownEx = new StorageException("storage.error.executor-shutdown", ignoredGroupFailure);
                lastErrorKey = shutdownEx.errorKey();
                failedBatches.addAndGet(group.size());
                pendingBatches.addAndGet(-group.size());
                for (int i = 0; i < group.size(); i++) {
                    group.get(i).future.completeExceptionally(shutdownEx);
                }
                return;
            }
            // Storage apply is atomic (SQLite rollback / Bitcask tail rollback); replay each
            // batch individually in FIFO order to isolate the failing batch from healthy peers.
            for (int i = 0; i < group.size(); i++) {
                runSingleBatch(group.get(i));
            }
        }
    }

    private void runSingleBatch(BatchItem item) {
        try {
            storage.apply(item.ops);
            commitCount.incrementAndGet();
            completedBatches.incrementAndGet();
            item.future.complete(null);
        } catch (Throwable t) {
            failedBatches.incrementAndGet();
            String errorKey = t instanceof StorageException
                    ? ((StorageException) t).errorKey()
                    : t.getClass().getSimpleName();
            lastErrorKey = errorKey;
            logger.severe(t, "storage.write-failed", errorKey);
            item.future.completeExceptionally(t);
        } finally {
            pendingBatches.decrementAndGet();
        }
    }

    /**
     * Merges a drained group of batches into a single ordered op list, coalescing superseded
     * {@code PUT_PLATFORM} updates for the same platform UUID (same station and sign position)
     * whenever no intervening delete op creates an ordering barrier.
     */
    static List<StorageOp> coalesceOps(List<BatchItem> group) {
        int totalOps = 0;
        for (int i = 0; i < group.size(); i++) {
            totalOps += group.get(i).ops.size();
        }
        List<StorageOp> staged = new ArrayList<StorageOp>(totalOps);
        Map<UUID, Integer> lastPutPlatformIdx = new HashMap<UUID, Integer>();
        boolean coalescedAny = false;

        for (int g = 0; g < group.size(); g++) {
            List<StorageOp> ops = group.get(g).ops;
            for (int i = 0; i < ops.size(); i++) {
                StorageOp op = ops.get(i);
                StorageOp.Kind kind = op.kind();
                if (kind == StorageOp.Kind.PUT_PLATFORM) {
                    UUID platformId = op.platform().id();
                    Integer prevIdx = lastPutPlatformIdx.get(platformId);
                    if (prevIdx != null) {
                        StorageOp prev = staged.get(prevIdx.intValue());
                        if (prev != null
                                && prev.platform().stationId().equals(op.platform().stationId())
                                && prev.platform().signPos().equals(op.platform().signPos())) {
                            staged.set(prevIdx.intValue(), null);
                            coalescedAny = true;
                        }
                    }
                    lastPutPlatformIdx.put(platformId, Integer.valueOf(staged.size()));
                    staged.add(op);
                } else if (kind == StorageOp.Kind.DELETE_PLATFORM) {
                    lastPutPlatformIdx.remove(op.entityId());
                    staged.add(op);
                } else if (kind == StorageOp.Kind.DELETE_STATION || kind == StorageOp.Kind.DELETE_LINE) {
                    lastPutPlatformIdx.clear();
                    staged.add(op);
                } else {
                    staged.add(op);
                }
            }
        }

        if (!coalescedAny) {
            return staged;
        }
        List<StorageOp> compacted = new ArrayList<StorageOp>(staged.size());
        for (int i = 0; i < staged.size(); i++) {
            StorageOp op = staged.get(i);
            if (op != null) {
                compacted.add(op);
            }
        }
        return compacted;
    }

    private boolean awaitDrain(long timeoutMillis) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        boolean interrupted = false;
        try {
            while (workerThread.isAlive()) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    return !workerThread.isAlive();
                }
                long waitMillis = remainingNanos / 1_000_000L;
                int waitNanos = (int) (remainingNanos % 1_000_000L);
                try {
                    workerThread.join(waitMillis, waitNanos);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            return true;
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

    private interface QueueItem {
    }

    static final class BatchItem implements QueueItem {
        final List<StorageOp> ops;
        final CompletableFuture<Void> future;

        BatchItem(List<StorageOp> ops, CompletableFuture<Void> future) {
            this.ops = ops;
            this.future = future;
        }
    }

    private static final class FlushItem implements QueueItem {
        final CompletableFuture<Void> barrier;

        FlushItem(CompletableFuture<Void> barrier) {
            this.barrier = barrier;
        }
    }
}
