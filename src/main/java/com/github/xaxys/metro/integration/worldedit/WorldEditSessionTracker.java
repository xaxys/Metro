package com.github.xaxys.metro.integration.worldedit;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.state.RegistrySnapshot;

/**
 * Pure, thread-safe per-edit-session tracker shared by {@link MetroWorldEditExtent}.
 * <p>
 * Non-Metro blocks exit in O(1) via {@link RegistrySnapshot#isTrackedPackedPosition(UUID, long)}
 * with zero allocations. Touched Metro blocks are either blocked (when {@code protectMode} is true,
 * the block is a tracked Metro sign, and the actor lacks {@code metro.destroy}) or collected and
 * flushed on the Bukkit main thread via {@link MainThreadScheduler}.
 * <p>
 * Tracks both pending {@code touchedPositions} and session-wide {@code sessionTouched} so
 * single-tick WorldEdit edits coalesce into a single next-tick callback while multi-tick or async
 * FAWE edits still trigger a guaranteed post-commit reconciliation pass on {@link #onCommit()}.
 */
public final class WorldEditSessionTracker {

    private final UUID worldId;
    private final boolean protectMode;
    private final boolean actorCanDestroy;
    private final RegistrySnapshot snapshot;
    private final MainThreadScheduler scheduler;
    private final Consumer<Set<BlockPos>> reconcileCallback;
    private final Runnable notifyProtected;

    private final Set<BlockPos> touchedPositions = ConcurrentHashMap.newKeySet();
    private final Set<BlockPos> sessionTouched = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean flushScheduled = new AtomicBoolean(false);
    private final AtomicBoolean protectedNotified = new AtomicBoolean(false);

    public WorldEditSessionTracker(
            UUID worldId,
            boolean protectMode,
            boolean actorCanDestroy,
            RegistrySnapshot snapshot,
            MainThreadScheduler scheduler,
            Consumer<Set<BlockPos>> reconcileCallback,
            Runnable notifyProtected) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
        this.protectMode = protectMode;
        this.actorCanDestroy = actorCanDestroy;
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.reconcileCallback = Objects.requireNonNull(reconcileCallback, "reconcileCallback");
        this.notifyProtected = notifyProtected;
    }

    /**
     * Evaluates a single block write at {@code (x, y, z)}.
     *
     * @return {@code true} to allow the WorldEdit write to proceed, {@code false} to block it
     */
    public boolean onSetBlock(int x, int y, int z) {
        long packed = BlockPos.pack(x, y, z);
        if (!snapshot.isTrackedPackedPosition(worldId, packed)) {
            return true;
        }
        if (protectMode && !actorCanDestroy && snapshot.isTrackedPackedProtectedPosition(worldId, packed)) {
            if (notifyProtected != null && protectedNotified.compareAndSet(false, true)) {
                try {
                    notifyProtected.run();
                } catch (RuntimeException ignored) {
                    // Notification failure during plugin disable/shutdown must not abort WorldEdit.
                }
            }
            return false;
        }
        BlockPos pos = new BlockPos(worldId, x, y, z);
        sessionTouched.add(pos);
        touchedPositions.add(pos);
        scheduleFlush();
        return true;
    }

    /**
     * Called when the WorldEdit extent commits so any Metro positions touched during the session
     * receive a guaranteed post-commit main-thread reconciliation pass.
     */
    public void onCommit() {
        Set<BlockPos> committed = drainSet(sessionTouched);
        if (!committed.isEmpty()) {
            touchedPositions.addAll(committed);
        }
        if (!touchedPositions.isEmpty()) {
            scheduleFlush();
        }
    }

    private void scheduleFlush() {
        if (flushScheduled.compareAndSet(false, true)) {
            try {
                scheduler.runOnMainThread(this::flushOnMainThread);
            } catch (RuntimeException ignored) {
                flushScheduled.set(false);
            }
        }
    }

    private void flushOnMainThread() {
        flushScheduled.set(false);
        Set<BlockPos> batch = drainSet(touchedPositions);
        if (!batch.isEmpty()) {
            reconcileCallback.accept(Collections.unmodifiableSet(batch));
        }
    }

    private static Set<BlockPos> drainSet(Set<BlockPos> source) {
        if (source.isEmpty()) {
            return Collections.emptySet();
        }
        Set<BlockPos> batch = new HashSet<BlockPos>();
        Iterator<BlockPos> it = source.iterator();
        while (it.hasNext()) {
            BlockPos pos = it.next();
            it.remove();
            batch.add(pos);
        }
        return batch;
    }
}
