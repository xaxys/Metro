package com.github.xaxys.metro.migration;

import com.github.xaxys.metro.config.CartConfig;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.config.LocaleConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.MigrationConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.config.SignConfig;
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
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;
import com.github.xaxys.metro.storage.bitcask.BitcaskMetroStorage;
import com.github.xaxys.metro.storage.sqlite.SqliteMetroStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyDbMigratorTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-13T04:05:06Z"), ZoneOffset.UTC);
    private static final UUID W1 = UUID.fromString("6a1c1d1e-0000-4000-8000-000000000001");

    @Test
    void migratesRealV0V117V120AndV144IntoSqliteWithVerifiedBackupRenameAndNoRerun(@TempDir Path root)
            throws Exception {
        String[] fixtures = {
                "legacy/v0_db.bin",
                "legacy/v1_1_7_db.bin",
                "legacy/v1_2_0_db.bin",
                "legacy/v1_4_4_db.bin"
        };
        int[] expectedLines = { 2, 2, 2, 3 };
        int[] expectedStations = { 5, 6, 4, 8 };

        for (int i = 0; i < fixtures.length; i++) {
            Path dataDir = root.resolve("case-" + i);
            Files.createDirectories(dataDir);
            byte[] fixtureBytes = loadResource(fixtures[i]);
            Path dbBin = dataDir.resolve("db.bin");
            Files.write(dbBin, fixtureBytes);

            List<String> logs = new ArrayList<>();
            MessageService messages = createMessages("en_us", logs);

            Path sqliteFile = dataDir.resolve("metro.db");
            try (SqliteMetroStorage storage = SqliteMetroStorage.open(
                    sqliteFile, StorageConfig.defaults(), StorageLogger.NOOP)) {
                MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                        dataDir, storage, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);

                assertEquals(MigrationReport.Status.MIGRATED, report.status(), fixtures[i]);
                assertTrue(report.migrated());
                assertEquals(expectedLines[i], report.migratedLines(), fixtures[i]);
                assertEquals(expectedStations[i], report.migratedStations(), fixtures[i]);
                assertEquals(expectedStations[i], report.migratedPlatforms(), fixtures[i]);
                assertEquals(0, report.skippedEntries(), fixtures[i]);
                assertNotNull(report.backupPath());
                assertEquals("db.bin.bak-20261213-040506", report.backupPath().getFileName().toString());
                assertArrayEquals(fixtureBytes, Files.readAllBytes(report.backupPath()));
                assertEquals(
                        LegacyBackupUtil.toHex(LegacyBackupUtil.computeSha256(report.backupPath())),
                        report.backupSha256()
                );
                assertNotNull(report.renamedLegacyPath());
                assertEquals("db.bin.migrated-20261213-040506", report.renamedLegacyPath().getFileName().toString());
                assertFalse(Files.exists(dbBin));
                assertArrayEquals(fixtureBytes, Files.readAllBytes(report.renamedLegacyPath()));

                // Second call: db.bin is gone -> NO_LEGACY_FILE
                MigrationReport rerun = LegacyDbMigrator.migrateIfNeeded(
                        dataDir, storage, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);
                assertEquals(MigrationReport.Status.NO_LEGACY_FILE, rerun.status());
            }

            // Reopen SQLite from disk and verify full durability and domain invariants
            try (SqliteMetroStorage reopened = SqliteMetroStorage.open(
                    sqliteFile, StorageConfig.defaults(), StorageLogger.NOOP)) {
                StorageSnapshot snap = reopened.loadAll();
                assertEquals(expectedLines[i], snap.lines().size());
                assertEquals(expectedStations[i], snap.stations().size());
                assertEquals(expectedStations[i], snap.platforms().size());
                assertTrue(snap.meta().containsKey(LegacyDbMigrator.META_LEGACY_SHA256));

                MetroRegistry registry = MetroRegistry.fromSnapshot(
                        snap.lines(), snap.stations(), snap.platforms(), snap.routers());
                assertEquals(expectedLines[i], registry.lineCount());
                assertEquals(expectedStations[i], registry.stationCount());
                assertEquals(expectedStations[i], registry.platformCount());

                // Verify IncDire is NOT inverted on Red line in v0 / v1.1.7 / v1.4.4
                MetroLine red = registry.lineByName("Red");
                if (red != null) {
                    List<MetroStation> redStations = registry.stations(red.id());
                    assertEquals(Direction.NORTH, registry.platforms(redStations.get(0).id()).get(0).launchDirection());
                    assertEquals(Direction.EAST, registry.platforms(redStations.get(1).id()).get(0).launchDirection());
                    assertEquals(Direction.SOUTH, registry.platforms(redStations.get(2).id()).get(0).launchDirection());
                    assertEquals(PlatformBound.BOTH, registry.platforms(redStations.get(0).id()).get(0).bound());
                    assertEquals(1, registry.platforms(redStations.get(0).id()).get(0).tagNumber());
                    assertNull(registry.platforms(redStations.get(0).id()).get(0).signFacing());
                }

                // Restoring db.bin while storage is non-empty must NOT overwrite or rename db.bin
                Files.write(dbBin, fixtureBytes);
                MigrationReport blocked = LegacyDbMigrator.migrateIfNeeded(
                        dataDir, reopened, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);
                assertEquals(MigrationReport.Status.SKIPPED_STORAGE_NOT_EMPTY, blocked.status());
                assertTrue(Files.exists(dbBin));
                assertEquals(snap, reopened.loadAll());
            }

            assertNoMissingOrBadTemplateWarnings(logs);
        }
    }

    @Test
    void migratesDirtyV144AndMutatedSuidV0IntoBitcaskWithChineseLogging(@TempDir Path root) throws Exception {
        // 1. Dirty v1.4.4 fixture into Bitcask with zh_cn logging
        Path dir1 = root.resolve("dirty-bitcask");
        Files.createDirectories(dir1);
        Files.write(dir1.resolve("db.bin"), loadResource("legacy/v1_4_4_dirty_db.bin"));

        List<String> zhLogs = new ArrayList<>();
        MessageService zhMessages = createMessages("zh_cn", zhLogs);
        Path wal1 = dir1.resolve("metro.wal");
        try (BitcaskMetroStorage storage = BitcaskMetroStorage.open(
                wal1, StorageConfig.defaults(), StorageLogger.NOOP)) {
            MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                    dir1, storage, MetroConfig.defaults(), zhMessages, FIXED_CLOCK, UUID::randomUUID);
            assertEquals(MigrationReport.Status.MIGRATED, report.status());
            assertEquals(2, report.migratedLines());
            assertEquals(4, report.migratedStations());
            assertEquals(8, report.skippedEntries());
            assertFalse(Files.exists(dir1.resolve("db.bin")));
        }
        try (BitcaskMetroStorage reopened = BitcaskMetroStorage.open(
                wal1, StorageConfig.defaults(), StorageLogger.NOOP)) {
            StorageSnapshot snap = reopened.loadAll();
            MetroRegistry registry = MetroRegistry.fromSnapshot(
                    snap.lines(), snap.stations(), snap.platforms(), snap.routers());
            MetroLine dup = registry.lineByName("Dup");
            assertNotNull(dup);
            List<MetroStation> dupStations = registry.stations(dup.id());
            assertEquals("S1", dupStations.get(0).name());
            assertEquals("S5", dupStations.get(1).name());
            assertEquals(dupStations.get(1).id(), registry.platforms(dupStations.get(0).id()).get(0).selectedDestStationId());
            assertEquals(2.0D, registry.lineByName("Fast").speed(), 1e-9);
        }
        assertNoMissingOrBadTemplateWarnings(zhLogs);
        assertTrue(zhLogs.stream().anyMatch(s -> s.contains("SHA-256")));

        // 2. Arbitrary-SUID V0 into Bitcask
        Path dir2 = root.resolve("v0-suid-bitcask");
        Files.createDirectories(dir2);
        byte[] v0Mutated = loadResource("legacy/v0_db.bin");
        assertTrue(replaceLong(v0Mutated, -6319034836500942224L, 9876543210123456L));
        assertTrue(replaceLong(v0Mutated, -5903088337869471028L, 8765432101234567L));
        assertTrue(replaceLong(v0Mutated, -6390181463722350211L, 7654321012345678L));
        assertTrue(replaceLong(v0Mutated, 455651403437390838L, 6543210123456789L));
        Files.write(dir2.resolve("db.bin"), v0Mutated);

        List<String> enLogs = new ArrayList<>();
        MessageService enMessages = createMessages("en_us", enLogs);
        try (BitcaskMetroStorage storage = BitcaskMetroStorage.open(
                dir2.resolve("metro.wal"), StorageConfig.defaults(), StorageLogger.NOOP)) {
            MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                    dir2, storage, MetroConfig.defaults(), enMessages, FIXED_CLOCK, UUID::randomUUID);
            assertEquals(MigrationReport.Status.MIGRATED, report.status());
            assertEquals(2, report.migratedLines());
            assertEquals(5, report.migratedStations());
        }
        assertNoMissingOrBadTemplateWarnings(enLogs);
    }

    @Test
    void doesNotRenameLegacyFileWhenAtomicStorageApplyFails(@TempDir Path dataDir) throws Exception {
        byte[] raw = loadResource("legacy/v1_4_4_db.bin");
        Path dbBin = dataDir.resolve("db.bin");
        Files.write(dbBin, raw);

        AtomicInteger applyCalls = new AtomicInteger();
        MetroStorage failingStorage = new MetroStorage() {
            @Override
            public String backendName() {
                return "stub";
            }

            @Override
            public StorageSnapshot loadAll() {
                return StorageSnapshot.empty();
            }

            @Override
            public void apply(List<StorageOp> ops) throws StorageException {
                applyCalls.incrementAndGet();
                throw new StorageException("storage.error.sqlite-apply");
            }

            @Override
            public void close() {
            }
        };

        List<String> logs = new ArrayList<>();
        MessageService messages = createMessages("en_us", logs);
        MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                dataDir, failingStorage, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);

        assertEquals(MigrationReport.Status.FAILED, report.status());
        assertEquals("storage.error.sqlite-apply", report.errorKey());
        assertEquals(1, applyCalls.get());
        assertNotNull(report.backupPath());
        assertTrue(Files.exists(report.backupPath()));
        assertTrue(Files.exists(dbBin), "db.bin must NOT be renamed if storage.apply fails");
        assertNull(report.renamedLegacyPath());
        assertNoMissingOrBadTemplateWarnings(logs);
    }

    @Test
    void neverOverwritesNewerSchemaStorageAndDoesNotTouchDbBin(@TempDir Path dataDir) throws Exception {
        Path dbBin = dataDir.resolve("db.bin");
        Files.write(dbBin, loadResource("legacy/v1_4_4_db.bin"));

        AtomicInteger applyCalls = new AtomicInteger();
        MetroStorage newerSchemaStorage = new MetroStorage() {
            @Override
            public String backendName() {
                return "stub";
            }

            @Override
            public StorageSnapshot loadAll() throws StorageException {
                throw new StorageException("storage.error.schema-newer", Integer.valueOf(99), Integer.valueOf(1));
            }

            @Override
            public void apply(List<StorageOp> ops) {
                applyCalls.incrementAndGet();
            }

            @Override
            public void close() {
            }
        };

        List<String> logs = new ArrayList<>();
        MessageService messages = createMessages("en_us", logs);
        MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                dataDir, newerSchemaStorage, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);

        assertEquals(MigrationReport.Status.FAILED, report.status());
        assertEquals("storage.error.schema-newer", report.errorKey());
        assertEquals(0, applyCalls.get());
        assertNull(report.backupPath());
        assertNull(report.renamedLegacyPath());
        assertTrue(Files.exists(dbBin));
        assertNoMissingOrBadTemplateWarnings(logs);
    }

    @Test
    void rejectsMaliciousDbBinWithoutTouchingStorageOrRenaming(@TempDir Path dataDir) throws Exception {
        PriorityQueue<String> gadget = new PriorityQueue<>();
        gadget.add("x");
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(gadget);
        }
        Path dbBin = dataDir.resolve("db.bin");
        Files.write(dbBin, baos.toByteArray());

        List<String> logs = new ArrayList<>();
        MessageService messages = createMessages("en_us", logs);
        try (SqliteMetroStorage storage = SqliteMetroStorage.open(
                dataDir.resolve("metro.db"), StorageConfig.defaults(), StorageLogger.NOOP)) {
            MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                    dataDir, storage, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);

            assertEquals(MigrationReport.Status.FAILED, report.status());
            assertEquals("migration.error.disallowed-class", report.errorKey());
            assertTrue(Files.exists(dbBin), "Malicious/failed db.bin must not be renamed");
            assertTrue(storage.loadAll().isEmpty(), "Storage must stay empty when deserialization fails");
        }
        assertNoMissingOrBadTemplateWarnings(logs);
    }

    @Test
    void skipsWhenDisabledInConfig(@TempDir Path dataDir) throws Exception {
        Path dbBin = dataDir.resolve("db.bin");
        Files.write(dbBin, loadResource("legacy/v1_4_4_db.bin"));

        MetroConfig disabledConfig = new MetroConfig(
                false,
                LocaleConfig.defaults(),
                StorageConfig.defaults(),
                CartConfig.defaults(),
                SignConfig.defaults(),
                Collections.<String>emptySet(),
                new MigrationConfig(false, false),
                IntegrationConfig.defaults(),
                FareConfig.defaults(),
                PsdConfig.defaults()
        );
        List<String> logs = new ArrayList<>();
        MessageService messages = createMessages("en_us", logs);
        try (SqliteMetroStorage storage = SqliteMetroStorage.open(
                dataDir.resolve("metro.db"), StorageConfig.defaults(), StorageLogger.NOOP)) {
            MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                    dataDir, storage, disabledConfig, messages, FIXED_CLOCK, UUID::randomUUID);
            assertEquals(MigrationReport.Status.DISABLED, report.status());
            assertTrue(Files.exists(dbBin));
            assertTrue(storage.loadAll().isEmpty());
        }
        assertNoMissingOrBadTemplateWarnings(logs);
    }

    @Test
    void skipsWhenExistingDataPresentAndPreservesExistingData(@TempDir Path dataDir) throws Exception {
        Path dbBin = dataDir.resolve("db.bin");
        Files.write(dbBin, loadResource("legacy/v1_4_4_db.bin"));

        List<String> logs = new ArrayList<>();
        MessageService messages = createMessages("en_us", logs);
        try (SqliteMetroStorage storage = SqliteMetroStorage.open(
                dataDir.resolve("metro.db"), StorageConfig.defaults(), StorageLogger.NOOP)) {
            MetroLine existingLine = new MetroLine(UUID.randomUUID(), "ModernLine", LineMode.ONEWAY, 1.5D, null);
            MetroStation existingStation = new MetroStation(UUID.randomUUID(), existingLine.id(), 0, "Central");
            MetroPlatform existingPlatform = new MetroPlatform(
                    UUID.randomUUID(),
                    existingStation.id(),
                    1,
                    new BlockPos(W1, 0, 64, 0),
                    Direction.NORTH,
                    Direction.EAST,
                    PlatformBound.FORWARD,
                    null
            );
            List<StorageOp> seed = new ArrayList<>();
            seed.add(StorageOp.putLine(existingLine));
            seed.add(StorageOp.putStation(existingStation));
            seed.add(StorageOp.putPlatform(existingPlatform));
            storage.apply(seed);

            MigrationReport report = LegacyDbMigrator.migrateIfNeeded(
                    dataDir, storage, MetroConfig.defaults(), messages, FIXED_CLOCK, UUID::randomUUID);
            assertEquals(MigrationReport.Status.SKIPPED_STORAGE_NOT_EMPTY, report.status());
            assertTrue(Files.exists(dbBin));
            StorageSnapshot after = storage.loadAll();
            assertEquals(1, after.lines().size());
            assertEquals("ModernLine", after.lines().get(0).name());
        }
        assertNoMissingOrBadTemplateWarnings(logs);
    }

    private static MessageService createMessages(String defaultLocale, List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"),
                path -> LegacyDbMigratorTest.class.getClassLoader().getResourceAsStream(path)
        );
        List<LocalizedMessage> issues = new ArrayList<>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        assertEquals(Collections.emptyList(), issues);

        Logger logger = Logger.getLogger("metro-migration-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logSink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageService(LocaleCatalog.of(defaults), defaultLocale, new LocaleResolver(), logger);
    }

    private static void assertNoMissingOrBadTemplateWarnings(List<String> logs) {
        for (String line : logs) {
            assertFalse(line.contains("Missing message key"), "Missing i18n key logged: " + line);
            assertFalse(line.contains("Invalid format template"), "Bad i18n template logged: " + line);
            assertFalse(line.contains("\u7f3a\u5c11\u952e"), "Missing i18n key logged: " + line);
            assertFalse(line.contains("\u6a21\u677f\u683c\u5f0f\u9519\u8bef"), "Bad i18n template logged: " + line);
        }
    }

    private static byte[] loadResource(String path) throws IOException {
        try (InputStream in = LegacyDbMigratorTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "Missing test resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static boolean replaceLong(byte[] data, long oldVal, long newVal) {
        byte[] oldBytes = ByteBuffer.allocate(8).putLong(oldVal).array();
        byte[] newBytes = ByteBuffer.allocate(8).putLong(newVal).array();
        for (int i = 0; i <= data.length - 8; i++) {
            boolean match = true;
            for (int j = 0; j < 8; j++) {
                if (data[i + j] != oldBytes[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                System.arraycopy(newBytes, 0, data, i, 8);
                return true;
            }
        }
        return false;
    }
}
