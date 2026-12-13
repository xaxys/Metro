package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.MessageTemplate;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.storage.bitcask.BitcaskMetroStorage;
import com.github.xaxys.metro.storage.sqlite.SqliteBootstrap;
import com.github.xaxys.metro.storage.sqlite.SqliteDriverProbe;
import com.github.xaxys.metro.storage.sqlite.SqliteMetroStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageFactoryAndExecutorTest {

    @TempDir
    Path tempDir;

    @Test
    void fallsBackToBitcaskWhenSqliteDriverProbeFailsAndLogsViaMessageService() throws StorageException {
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessageService(logs);
        StorageLogger logger = StorageLogger.of(messages);

        StorageFactory.OpenedStorage opened = StorageFactory.open(
                tempDir,
                StorageConfig.defaults(),
                () -> false,
                logger);
        try (MetroStorage storage = opened.storage()) {
            assertEquals(StorageConfig.Backend.BITCASK, opened.activeBackend());
            assertTrue(opened.fellBackToBitcask());
            assertEquals(BitcaskMetroStorage.BACKEND_NAME, storage.backendName());
            assertTrue(containsMessage(logs, "falling back to Bitcask WAL"));
            assertTrue(containsMessage(logs, "Loaded storage (bitcask)"));
        }
    }

    @Test
    void doesNotFallBackWhenSqliteHasNewerSchemaVersion() throws Exception {
        Path dbFile = tempDir.resolve(StorageConfig.DEFAULT_SQLITE_FILE);
        SqliteBootstrap.OpenedDatabase db = SqliteBootstrap.open(
                dbFile, StorageConfig.SqliteSyncMode.NORMAL, 5000, SqliteDriverProbe.DEFAULT);
        try (Connection conn = db.connection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE schema_meta SET value = ? WHERE key = ?")) {
                ps.setString(1, "99");
                ps.setString(2, SqliteBootstrap.SCHEMA_VERSION_KEY);
                ps.executeUpdate();
            }
            conn.commit();
        }

        StorageException ex = assertThrows(StorageException.class, () -> StorageFactory.open(
                tempDir, StorageConfig.defaults(), SqliteDriverProbe.DEFAULT, StorageLogger.NOOP));
        assertEquals("storage.error.schema-newer", ex.errorKey());
    }

    @Test
    void fallsBackToBitcaskWhenSqliteNativeLibraryLoadFailsWithPlainSqlException() throws StorageException {
        SQLException nativeLoadErr = new SQLException(
                "Error opening connection",
                (String) null,
                new Exception("Error loading native library: /tmp/sqlite-3.46.so (Permission denied)"));
        assertTrue(SqliteBootstrap.isDriverOrNativeLoadFailure(nativeLoadErr));
        assertFalse(SqliteBootstrap.isDriverOrNativeLoadFailure(
                new SQLException("database disk image is malformed")));

        List<String> logs = new ArrayList<String>();
        StorageLogger logger = StorageLogger.of(createMessageService(logs));

        StorageFactory.OpenedStorage opened = StorageFactory.open(
                tempDir,
                StorageConfig.defaults(),
                () -> true,
                (file, cfg, probe, log) -> {
                    throw new StorageException("storage.error.sqlite-open", nativeLoadErr, file.toString());
                },
                logger);
        try (MetroStorage storage = opened.storage()) {
            assertEquals(StorageConfig.Backend.BITCASK, opened.activeBackend());
            assertTrue(opened.fellBackToBitcask());
            assertEquals(BitcaskMetroStorage.BACKEND_NAME, storage.backendName());
            assertTrue(containsMessage(logs, "falling back to Bitcask WAL"));
        }

        // Genuine database corruption error must NOT fall back to Bitcask.
        SQLException corruptDbErr = new SQLException("database disk image is malformed");
        StorageException rethrown = assertThrows(StorageException.class, () -> StorageFactory.open(
                tempDir.resolve("corrupt-case"),
                StorageConfig.defaults(),
                () -> true,
                (file, cfg, probe, log) -> {
                    throw new StorageException("storage.error.sqlite-open", corruptDbErr, file.toString());
                },
                StorageLogger.NOOP));
        assertEquals("storage.error.sqlite-open", rethrown.errorKey());
    }

    @Test
    void autoImportsOnceFromBitcaskToSqliteAndDoesNotReimportAfterClear() throws StorageException {
        UUID worldId = UUID.randomUUID();
        MetroLine line = new MetroLine(UUID.randomUUID(), "Express", LineMode.LOOP, 0.9d, UUID.randomUUID());
        MetroStation station = new MetroStation(UUID.randomUUID(), line.id(), 0, "Main");
        MetroPlatform platform = new MetroPlatform(
                UUID.randomUUID(), station.id(), 1, new BlockPos(worldId, 1, 64, 2),
                Direction.EAST, Direction.NORTH, PlatformBound.FORWARD, null);
        MetroRouter router = new MetroRouter(
                UUID.randomUUID(), line.id(), 1, new BlockPos(worldId, 5, 62, 2),
                Direction.SOUTH, RouterRule.parse("0-E"), RouterRule.empty());
        OpenDoorRecord door = new OpenDoorRecord(new BlockPos(worldId, 1, 65, 3), "minecraft:glass", 42L);

        // Seed Bitcask backend first.
        StorageConfig bitcaskCfg = configFor(StorageConfig.Backend.BITCASK, StorageConfig.BitcaskCodec.BUBBLER);
        StorageFactory.OpenedStorage seeded = StorageFactory.open(tempDir, bitcaskCfg, StorageLogger.NOOP);
        try (MetroStorage bitcask = seeded.storage()) {
            bitcask.apply(Arrays.asList(
                    StorageOp.putLine(line),
                    StorageOp.putStation(station),
                    StorageOp.putPlatform(platform),
                    StorageOp.putRouter(router),
                    StorageOp.putOpenDoor(door)));
        }

        // Switch config to SQLite: must automatically import once and log it.
        List<String> logs = new ArrayList<String>();
        StorageLogger logger = StorageLogger.of(createMessageService(logs));
        StorageConfig sqliteCfg = configFor(StorageConfig.Backend.SQLITE, StorageConfig.BitcaskCodec.BUILTIN);
        StorageFactory.OpenedStorage imported = StorageFactory.open(tempDir, sqliteCfg, logger);
        try (MetroStorage sqlite = imported.storage()) {
            assertEquals(StorageConfig.Backend.SQLITE, imported.activeBackend());
            assertTrue(imported.wasAutoImported());
            assertEquals("bitcask", imported.importedFrom());
            assertEquals(Collections.singletonList(line), imported.initialSnapshot().lines());
            assertEquals(Collections.singletonList(station), imported.initialSnapshot().stations());
            assertEquals(Collections.singletonList(platform), imported.initialSnapshot().platforms());
            assertEquals(Collections.singletonList(router), imported.initialSnapshot().routers());
            assertEquals(Collections.singletonList(door), imported.initialSnapshot().openDoors());
            assertTrue(containsMessage(logs, "Imported existing data from bitcask into sqlite"));

            // Delete all entities from SQLite.
            sqlite.apply(Arrays.asList(
                    StorageOp.deleteRouter(router.id()),
                    StorageOp.deletePlatform(platform.id()),
                    StorageOp.deleteStation(station.id()),
                    StorageOp.deleteLine(line.id()),
                    StorageOp.deleteOpenDoor(door.pos())));
        }

        // Reopen SQLite: must NOT re-import from the untouched Bitcask WAL.
        StorageFactory.OpenedStorage reopened = StorageFactory.open(tempDir, sqliteCfg, StorageLogger.NOOP);
        try (MetroStorage sqlite = reopened.storage()) {
            assertFalse(reopened.wasAutoImported());
            assertNull(reopened.importedFrom());
            assertFalse(reopened.initialSnapshot().hasDomainData());
        }
    }

    @Test
    void autoImportsFromSqliteToBitcask() throws StorageException {
        MetroLine line = new MetroLine(UUID.randomUUID(), "SouthLine", LineMode.NORMAL, 0.5d, null);
        MetroStation station = new MetroStation(UUID.randomUUID(), line.id(), 0, "South");

        StorageConfig sqliteCfg = configFor(StorageConfig.Backend.SQLITE, StorageConfig.BitcaskCodec.BUILTIN);
        StorageFactory.OpenedStorage seeded = StorageFactory.open(tempDir, sqliteCfg, StorageLogger.NOOP);
        try (MetroStorage sqlite = seeded.storage()) {
            sqlite.apply(Arrays.asList(StorageOp.putLine(line), StorageOp.putStation(station)));
        }

        StorageConfig bitcaskCfg = configFor(StorageConfig.Backend.BITCASK, StorageConfig.BitcaskCodec.BUILTIN);
        StorageFactory.OpenedStorage imported = StorageFactory.open(tempDir, bitcaskCfg, StorageLogger.NOOP);
        try (MetroStorage bitcask = imported.storage()) {
            assertEquals(StorageConfig.Backend.BITCASK, imported.activeBackend());
            assertTrue(imported.wasAutoImported());
            assertEquals("sqlite", imported.importedFrom());
            assertEquals(Collections.singletonList(line), imported.initialSnapshot().lines());
            assertEquals(Collections.singletonList(station), imported.initialSnapshot().stations());
        }
    }

    @Test
    void persistenceExecutorMaintainsFifoOrderDrainsOnShutdownAndLogsFailures() throws Exception {
        List<String> logs = new ArrayList<String>();
        StorageLogger logger = StorageLogger.of(createMessageService(logs));

        MetroStorage sqlite = SqliteMetroStorage.open(
                tempDir.resolve("exec.db"),
                StorageConfig.defaults(),
                logger);
        PersistenceExecutor executor = new PersistenceExecutor(sqlite, logger);

        MetroLine base = new MetroLine(UUID.randomUUID(), "FifoLine", LineMode.NORMAL, 0.4d, null);
        List<CompletableFuture<Void>> futures = new ArrayList<CompletableFuture<Void>>();
        futures.add(executor.submit(Collections.singletonList(StorageOp.putLine(base))));
        for (int i = 1; i <= 10; i++) {
            MetroLine updated = base.withSpeed(0.4d + (i * 0.1d));
            futures.add(executor.submit(Collections.singletonList(StorageOp.putLine(updated))));
        }

        // Submit an intentionally failing batch (orphan FK violation).
        MetroStation orphan = new MetroStation(UUID.randomUUID(), UUID.randomUUID(), 0, "Bad");
        CompletableFuture<Void> failedFuture = executor.submit(
                Collections.singletonList(StorageOp.putStation(orphan)));

        // Submit one more valid batch after the failing one to prove the queue keeps running.
        MetroLine finalLine = base.withSpeed(1.9d).withMode(LineMode.LOOP);
        futures.add(executor.submit(Collections.singletonList(StorageOp.putLine(finalLine))));

        assertTrue(executor.shutdownAndClose(5000L));

        for (CompletableFuture<Void> f : futures) {
            f.get();
        }
        assertThrows(ExecutionException.class, failedFuture::get);
        assertEquals(12L, executor.completedBatches());
        assertEquals(1L, executor.failedBatches());
        assertEquals("storage.error.sqlite-apply", executor.lastErrorKey());
        assertTrue(containsMessage(logs, "Failed to persist metro storage batch"));

        // New submissions after shutdown fail cleanly.
        CompletableFuture<Void> afterShutdown = executor.submit(
                Collections.singletonList(StorageOp.putLine(base)));
        assertThrows(ExecutionException.class, afterShutdown::get);

        // Reopen DB and verify final FIFO state survived cleanly.
        try (MetroStorage reopened = SqliteMetroStorage.open(
                tempDir.resolve("exec.db"), StorageConfig.defaults(), StorageLogger.NOOP)) {
            StorageSnapshot snap = reopened.loadAll();
            assertEquals(Collections.singletonList(finalLine), snap.lines());
            assertTrue(snap.stations().isEmpty());
        }
        Map<String, String> diag = executor.diagnostics();
        assertEquals("sqlite", diag.get("backend"));
        assertEquals("12", diag.get("queue.completed"));
        assertEquals("1", diag.get("queue.failed"));
        assertNotNull(diag.get("queue.last_error"));
    }

    @Test
    void storageDiagnosticsAreLockFreeWhileWriteMonitorIsHeld() throws Exception {
        try (BitcaskMetroStorage bitcask = BitcaskMetroStorage.open(
                tempDir.resolve("diag.wal"), StorageConfig.defaults(), StorageLogger.NOOP);
             SqliteMetroStorage sqlite = SqliteMetroStorage.open(
                     tempDir.resolve("diag.db"), StorageConfig.defaults(), StorageLogger.NOOP)) {
            MetroLine line = new MetroLine(UUID.randomUUID(), "Diag", LineMode.NORMAL, 0.4d, null);
            bitcask.apply(Collections.singletonList(StorageOp.putLine(line)));
            sqlite.apply(Collections.singletonList(StorageOp.putLine(line)));

            assertDiagnosticsNonBlocking(bitcask, "bitcask");
            assertDiagnosticsNonBlocking(sqlite, "sqlite");
        }
    }

    private static void assertDiagnosticsNonBlocking(final MetroStorage storage, String expectedBackend)
            throws Exception {
        final CountDownLatch lockHeld = new CountDownLatch(1);
        final CountDownLatch releaseLock = new CountDownLatch(1);
        Thread holder = new Thread(new Runnable() {
            @Override
            public void run() {
                synchronized (storage) {
                    lockHeld.countDown();
                    try {
                        releaseLock.await(5L, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        });
        holder.start();
        try {
            assertTrue(lockHeld.await(2L, TimeUnit.SECONDS));
            final AtomicReference<Map<String, String>> result = new AtomicReference<Map<String, String>>();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    result.set(storage.diagnostics());
                }
            });
            reader.start();
            reader.join(1000L);
            assertFalse(reader.isAlive(), expectedBackend + " diagnostics() must not block on storage monitor");
            assertNotNull(result.get());
            assertEquals(expectedBackend, result.get().get("backend"));
        } finally {
            releaseLock.countDown();
            holder.join(2000L);
        }
    }

    @Test
    void persistenceExecutorFlushAwaitsDrainDuringShutdownAndThrowsAfterClose() throws Exception {
        final CountDownLatch inApply = new CountDownLatch(1);
        final CountDownLatch allowFinish = new CountDownLatch(1);
        final AtomicBoolean batchDone = new AtomicBoolean(false);
        MetroStorage slowStorage = new MetroStorage() {
            @Override
            public String backendName() {
                return "slow-test";
            }

            @Override
            public StorageSnapshot loadAll() {
                return StorageSnapshot.empty();
            }

            @Override
            public void apply(List<StorageOp> ops) {
                inApply.countDown();
                try {
                    allowFinish.await(5L, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                batchDone.set(true);
            }

            @Override
            public void close() {
            }
        };

        final PersistenceExecutor executor = new PersistenceExecutor(slowStorage, StorageLogger.NOOP);
        MetroLine line = new MetroLine(UUID.randomUUID(), "Drain", LineMode.NORMAL, 0.4d, null);
        executor.submit(Collections.singletonList(StorageOp.putLine(line)));
        assertTrue(inApply.await(2L, TimeUnit.SECONDS));

        Thread shutdownThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    executor.shutdownAndClose(5000L);
                } catch (StorageException ignored) {
                }
            }
        });
        shutdownThread.start();

        // Wait until shutdown=true while the batch is still blocked inside apply()
        long waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2L);
        while (!executor.isShutdown() && System.nanoTime() < waitDeadline) {
            Thread.sleep(5L);
        }
        assertTrue(executor.isShutdown());

        final AtomicBoolean flushReturned = new AtomicBoolean(false);
        final AtomicBoolean sawBatchDoneOnFlushReturn = new AtomicBoolean(false);
        Thread flusher = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    executor.flush();
                    sawBatchDoneOnFlushReturn.set(batchDone.get());
                    flushReturned.set(true);
                } catch (StorageException ignored) {
                }
            }
        });
        flusher.start();
        Thread.sleep(50L);
        assertFalse(flushReturned.get(), "flush() must wait for shutdown drain instead of returning early");

        allowFinish.countDown();
        flusher.join(2000L);
        shutdownThread.join(2000L);
        assertTrue(flushReturned.get());
        assertTrue(sawBatchDoneOnFlushReturn.get());

        // Calling flush() after close throws storage.error.executor-shutdown
        StorageException ex = assertThrows(StorageException.class, executor::flush);
        assertEquals("storage.error.executor-shutdown", ex.errorKey());
    }

    @Test
    void persistenceExecutorGroupCommitsCoalescesPlatformUpdatesPreservesDeleteBarriersAndIsolatesErrors()
            throws Exception {
        UUID worldId = UUID.randomUUID();
        MetroLine line = new MetroLine(UUID.randomUUID(), "GroupLine", LineMode.NORMAL, 1.0d, null);
        MetroStation st1 = new MetroStation(UUID.randomUUID(), line.id(), 0, "S1");
        MetroStation st2 = new MetroStation(UUID.randomUUID(), line.id(), 1, "S2");
        MetroStation st3 = new MetroStation(UUID.randomUUID(), line.id(), 2, "S3");
        MetroStation st4 = new MetroStation(UUID.randomUUID(), line.id(), 3, "S4");
        MetroPlatform plat1 = new MetroPlatform(
                UUID.randomUUID(), st1.id(), 1, new BlockPos(worldId, 1, 65, 1),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, st2.id());
        MetroPlatform plat2 = new MetroPlatform(
                UUID.randomUUID(), st1.id(), 2, new BlockPos(worldId, 2, 65, 1),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, st2.id());

        final CountDownLatch firstInApply = new CountDownLatch(1);
        final CountDownLatch releaseFirst = new CountDownLatch(1);
        final List<List<StorageOp>> recordedApplies = Collections.synchronizedList(new ArrayList<List<StorageOp>>());
        final AtomicInteger applyCount = new AtomicInteger(0);
        final AtomicBoolean failNextGroup = new AtomicBoolean(false);
        final UUID badPlatformId = UUID.randomUUID();

        MetroStorage recordingStorage = new MetroStorage() {
            @Override
            public String backendName() {
                return "recording-group-test";
            }

            @Override
            public StorageSnapshot loadAll() {
                return StorageSnapshot.empty();
            }

            @Override
            public void apply(List<StorageOp> ops) throws StorageException {
                int call = applyCount.incrementAndGet();
                if (call == 1) {
                    firstInApply.countDown();
                    try {
                        releaseFirst.await(5L, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (failNextGroup.get()) {
                    for (StorageOp op : ops) {
                        if (op.kind() == StorageOp.Kind.DELETE_PLATFORM && badPlatformId.equals(op.entityId())) {
                            throw new StorageException("storage.error.simulated-bad-batch");
                        }
                    }
                }
                recordedApplies.add(new ArrayList<StorageOp>(ops));
            }

            @Override
            public void close() {
            }
        };

        try (PersistenceExecutor executor = new PersistenceExecutor(recordingStorage, StorageLogger.NOOP)) {
            // Submit batch 1 and hold the worker thread inside apply() while 5 more batches queue up.
            CompletableFuture<Void> f1 = executor.submit(Collections.singletonList(StorageOp.putLine(line)));
            assertTrue(firstInApply.await(2L, TimeUnit.SECONDS));

            CompletableFuture<Void> f2 = executor.submit(Collections.singletonList(
                    StorageOp.putPlatform(plat1.withSelectedDestStationId(st2.id()))));
            CompletableFuture<Void> f3 = executor.submit(Collections.singletonList(
                    StorageOp.putPlatform(plat1.withSelectedDestStationId(st3.id()))));
            CompletableFuture<Void> f4 = executor.submit(Collections.singletonList(
                    StorageOp.putPlatform(plat2.withSelectedDestStationId(st3.id()))));
            CompletableFuture<Void> f5 = executor.submit(Collections.singletonList(
                    StorageOp.putPlatform(plat1.withSelectedDestStationId(st4.id()))));
            CompletableFuture<Void> f6 = executor.submit(Collections.singletonList(
                    StorageOp.putPlatform(plat1.withSelectedDestStationId(st2.id()))));

            releaseFirst.countDown();
            executor.flush();

            f1.get();
            f2.get();
            f3.get();
            f4.get();
            f5.get();
            f6.get();

            // Batches 2..6 must have group-committed in ONE apply() call with all 4 plat1 updates coalesced to 1!
            assertEquals(6L, executor.completedBatches());
            assertEquals(2L, executor.commitCount(), "Batches 2..6 must merge into a single physical commit");
            assertEquals(2, recordedApplies.size());
            List<StorageOp> coalescedBatch = recordedApplies.get(1);
            assertEquals(2, coalescedBatch.size(), "4 PUT_PLATFORM(plat1) ops must coalesce to 1 + 1 plat2 op");
            assertEquals(plat2.id(), coalescedBatch.get(0).platform().id());
            assertEquals(plat1.id(), coalescedBatch.get(1).platform().id());
            assertEquals(st2.id(), coalescedBatch.get(1).platform().selectedDestStationId());

            // Verify coalescing does NOT collapse PUT_PLATFORM across a DELETE_PLATFORM barrier!
            List<PersistenceExecutor.BatchItem> barrierGroup = Arrays.asList(
                    new PersistenceExecutor.BatchItem(
                            Collections.singletonList(StorageOp.putPlatform(plat1.withSelectedDestStationId(st2.id()))),
                            new CompletableFuture<Void>()),
                    new PersistenceExecutor.BatchItem(
                            Collections.singletonList(StorageOp.deletePlatform(plat1.id())),
                            new CompletableFuture<Void>()),
                    new PersistenceExecutor.BatchItem(
                            Collections.singletonList(StorageOp.putPlatform(plat1.withSelectedDestStationId(st4.id()))),
                            new CompletableFuture<Void>()));
            List<StorageOp> withBarrier = PersistenceExecutor.coalesceOps(barrierGroup);
            assertEquals(3, withBarrier.size(), "DELETE_PLATFORM must act as a coalescing barrier");
            assertEquals(StorageOp.Kind.PUT_PLATFORM, withBarrier.get(0).kind());
            assertEquals(StorageOp.Kind.DELETE_PLATFORM, withBarrier.get(1).kind());
            assertEquals(StorageOp.Kind.PUT_PLATFORM, withBarrier.get(2).kind());

            // Verify error isolation: a failing batch inside a group falls back so valid peers still commit!
            failNextGroup.set(true);
            CompletableFuture<Void> goodA = executor.submit(Collections.singletonList(StorageOp.putStation(st1)));
            CompletableFuture<Void> bad = executor.submit(Collections.singletonList(StorageOp.deletePlatform(badPlatformId)));
            CompletableFuture<Void> goodB = executor.submit(Collections.singletonList(StorageOp.putStation(st2)));
            executor.flush();

            goodA.get();
            goodB.get();
            assertThrows(ExecutionException.class, bad::get);
            assertEquals(8L, executor.completedBatches());
            assertEquals(1L, executor.failedBatches());
            assertEquals("storage.error.simulated-bad-batch", executor.lastErrorKey());
        }
    }

    private static StorageConfig configFor(
            StorageConfig.Backend backend,
            StorageConfig.BitcaskCodec codec) {
        return new StorageConfig(
                backend,
                StorageConfig.DEFAULT_SQLITE_FILE,
                StorageConfig.DEFAULT_SQLITE_SYNC,
                StorageConfig.DEFAULT_SQLITE_BUSY_TIMEOUT_MS,
                StorageConfig.DEFAULT_BITCASK_FILE,
                codec,
                StorageConfig.DEFAULT_BITCASK_COMPACT_MIN_BYTES,
                StorageConfig.DEFAULT_BITCASK_COMPACT_DEAD_RATIO);
    }

    private static MessageService createMessageService(List<String> sink) {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"),
                path -> StorageFactoryAndExecutorTest.class.getClassLoader().getResourceAsStream(path));
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        assertEquals(Collections.emptyList(), issues);

        Logger jul = Logger.getLogger("metro-storage-test-" + UUID.randomUUID());
        jul.setUseParentHandlers(false);
        jul.setLevel(Level.ALL);
        jul.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                sink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageService(LocaleCatalog.of(defaults), "en_us", new LocaleResolver(), jul);
    }

    private static boolean containsMessage(List<String> logs, String fragment) {
        for (String line : logs) {
            if (line.contains(fragment)) {
                return true;
            }
        }
        return false;
    }
}
