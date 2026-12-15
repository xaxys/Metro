package com.github.xaxys.metro.storage.sqlite;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.github.xaxys.metro.storage.StorageLogger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqliteBootstrapTest {

    @TempDir
    Path tempDir;

    @Test
    void opensWalDatabaseConfiguresPragmasAndInitializesSchema() throws Exception {
        Path dbFile = tempDir.resolve("metro.db");
        SqliteBootstrap.OpenedDatabase opened = SqliteBootstrap.open(
                dbFile, StorageConfig.SqliteSyncMode.FULL, SqliteBootstrap.BUSY_TIMEOUT_MILLIS,
                SqliteDriverProbe.DEFAULT);
        try (Connection conn = opened.connection()) {
            assertEquals(SqliteBootstrap.CURRENT_SCHEMA_VERSION, opened.schemaVersion());
            assertNotNull(opened.sqliteVersion());
            assertFalse(opened.sqliteVersion().isEmpty());
            assertFalse(conn.getAutoCommit());

            try (Statement stmt = conn.createStatement()) {
                try (ResultSet rs = stmt.executeQuery("PRAGMA journal_mode")) {
                    assertTrue(rs.next());
                    assertEquals("wal", rs.getString(1).toLowerCase());
                }
                try (ResultSet rs = stmt.executeQuery("PRAGMA synchronous")) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt(1));
                }
                try (ResultSet rs = stmt.executeQuery("PRAGMA foreign_keys")) {
                    assertTrue(rs.next());
                    assertEquals(1, rs.getInt(1));
                }
                try (ResultSet rs = stmt.executeQuery("PRAGMA busy_timeout")) {
                    assertTrue(rs.next());
                    assertEquals(SqliteBootstrap.BUSY_TIMEOUT_MILLIS, rs.getInt(1));
                }
            }
        }
    }

    @Test
    void refusesToDowngradeNewerSchemaVersion() throws Exception {
        Path dbFile = tempDir.resolve("newer.db");
        SqliteBootstrap.OpenedDatabase first = SqliteBootstrap.open(
                dbFile, StorageConfig.SqliteSyncMode.NORMAL, SqliteBootstrap.BUSY_TIMEOUT_MILLIS,
                SqliteDriverProbe.DEFAULT);
        try (Connection conn = first.connection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE schema_meta SET value = ? WHERE key = ?")) {
                ps.setString(1, "99");
                ps.setString(2, SqliteBootstrap.SCHEMA_VERSION_KEY);
                ps.executeUpdate();
            }
            conn.commit();
        }

        StorageException ex = assertThrows(StorageException.class, () ->
                SqliteBootstrap.open(
                        dbFile, StorageConfig.SqliteSyncMode.NORMAL,
                        SqliteBootstrap.BUSY_TIMEOUT_MILLIS, SqliteDriverProbe.DEFAULT));
        assertEquals("storage.error.schema-newer", ex.errorKey());
    }

    @Test
    void rejectsCorruptSchemaVersionAndSupportsNormalSyncReopen() throws Exception {
        Path dbFile = tempDir.resolve("normal.db");
        SqliteBootstrap.OpenedDatabase first = SqliteBootstrap.open(
                dbFile, StorageConfig.SqliteSyncMode.NORMAL, SqliteBootstrap.BUSY_TIMEOUT_MILLIS,
                SqliteDriverProbe.DEFAULT);
        try (Connection conn = first.connection()) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("PRAGMA synchronous")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }

        SqliteBootstrap.OpenedDatabase reopened = SqliteBootstrap.open(
                dbFile, StorageConfig.SqliteSyncMode.NORMAL, SqliteBootstrap.BUSY_TIMEOUT_MILLIS,
                SqliteDriverProbe.DEFAULT);
        try (Connection conn = reopened.connection()) {
            assertEquals(SqliteBootstrap.CURRENT_SCHEMA_VERSION, reopened.schemaVersion());
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE schema_meta SET value = ? WHERE key = ?")) {
                ps.setString(1, "not-a-number");
                ps.setString(2, SqliteBootstrap.SCHEMA_VERSION_KEY);
                ps.executeUpdate();
            }
            conn.commit();
        }

        StorageException ex = assertThrows(StorageException.class, () ->
                SqliteBootstrap.open(
                        dbFile, StorageConfig.SqliteSyncMode.NORMAL,
                        SqliteBootstrap.BUSY_TIMEOUT_MILLIS, SqliteDriverProbe.DEFAULT));
        assertEquals("storage.error.schema-corrupt", ex.errorKey());
    }

    @Test
    void failsCleanlyWhenDriverProbeReportsUnavailable() {
        Path dbFile = tempDir.resolve("no-driver.db");
        StorageException ex = assertThrows(StorageException.class, () ->
                SqliteBootstrap.open(
                        dbFile, StorageConfig.SqliteSyncMode.NORMAL,
                        SqliteBootstrap.BUSY_TIMEOUT_MILLIS, () -> false));
        assertEquals("storage.error.sqlite-driver-missing", ex.errorKey());
    }

    @Test
    void tamperedNullSchemaVersionAndNullEntityColumnThrowStorageExceptionInsteadOfNpe() throws Exception {
        // 1. Tampered schema_meta table allowing NULL schema_version
        Path nullSchemaDb = tempDir.resolve("null-schema.db");
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + nullSchemaDb.toAbsolutePath());
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE schema_meta (key TEXT PRIMARY KEY, value TEXT)");
            stmt.execute("INSERT INTO schema_meta (key, value) VALUES ('schema_version', NULL)");
        }
        StorageException schemaEx = assertThrows(StorageException.class, () ->
                SqliteBootstrap.open(
                        nullSchemaDb, StorageConfig.SqliteSyncMode.NORMAL,
                        SqliteBootstrap.BUSY_TIMEOUT_MILLIS, SqliteDriverProbe.DEFAULT));
        assertEquals("storage.error.schema-corrupt", schemaEx.errorKey());

        // 2. Tampered metro_lines table with NULL name column -> throws StorageException, not NPE
        Path nullColDb = tempDir.resolve("null-col.db");
        try (SqliteMetroStorage init = SqliteMetroStorage.open(
                nullColDb, StorageConfig.defaults(), StorageLogger.NOOP)) {
            assertNotNull(init);
        }
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + nullColDb.toAbsolutePath());
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys=OFF");
            stmt.execute("DROP TABLE metro_lines");
            stmt.execute("CREATE TABLE metro_lines (id TEXT PRIMARY KEY, name TEXT, mode TEXT, speed REAL, "
                    + "creator_uuid TEXT, managers TEXT NOT NULL DEFAULT '', fare_override TEXT, "
                    + "public_line INTEGER NOT NULL DEFAULT 0)");
            stmt.execute("INSERT INTO metro_lines (id, name, mode, speed, creator_uuid) VALUES ('"
                    + UUID.randomUUID() + "', NULL, 'NORMAL', 0.4, NULL)");
        }
        try (SqliteMetroStorage storage = SqliteMetroStorage.open(
                nullColDb, StorageConfig.defaults(), StorageLogger.NOOP)) {
            StorageException rowEx = assertThrows(StorageException.class, storage::loadAll);
            assertEquals("storage.error.sqlite-corrupt-row", rowEx.errorKey());
        }

        // 3. Dead pre-3.8 org.sqlite.NativeDB frame must not trigger driver-load fallback
        SQLException fakeNativeDbErr = new SQLException("ordinary sqlite error");
        fakeNativeDbErr.setStackTrace(new StackTraceElement[] {
                new StackTraceElement("org.sqlite.NativeDB", "open", "NativeDB.java", 1)
        });
        assertFalse(SqliteBootstrap.isDriverOrNativeLoadFailure(fakeNativeDbErr));
    }

    @Test
    void autoUpgradesSchemaV1ToV2InTransactionAndPersistsFranchiseFields() throws Exception {
        Path dbFile = tempDir.resolve("legacy-v1.db");
        UUID playerLineId = UUID.randomUUID();
        UUID legacyLineId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();

        // Build an authentic schema v1 SQLite database (5-column metro_lines table, schema_version = 1).
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toAbsolutePath());
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE schema_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
            stmt.execute("INSERT INTO schema_meta (key, value) VALUES ('schema_version', '1')");
            stmt.execute("CREATE TABLE metro_lines ("
                    + "id TEXT PRIMARY KEY, name TEXT NOT NULL, mode TEXT NOT NULL, "
                    + "speed REAL NOT NULL, creator_uuid TEXT)");
            stmt.execute("INSERT INTO metro_lines (id, name, mode, speed, creator_uuid) VALUES ('"
                    + playerLineId + "', 'PlayerLine', 'NORMAL', 0.5, '" + ownerId + "')");
            stmt.execute("INSERT INTO metro_lines (id, name, mode, speed, creator_uuid) VALUES ('"
                    + legacyLineId + "', 'LegacyPublic', 'LOOP', 0.8, NULL)");
        }

        // Opening via SqliteMetroStorage must auto-upgrade v1 -> v2 atomically and preserve both lines.
        try (SqliteMetroStorage storage = SqliteMetroStorage.open(
                dbFile, StorageConfig.defaults(), StorageLogger.NOOP)) {
            assertEquals(2, storage.schemaVersion());
            StorageSnapshot snap = storage.loadAll();
            assertEquals(2, snap.lines().size());

            MetroLine loadedPlayer = snap.lines().stream()
                    .filter(l -> l.id().equals(playerLineId)).findFirst().orElseThrow(AssertionError::new);
            MetroLine loadedLegacy = snap.lines().stream()
                    .filter(l -> l.id().equals(legacyLineId)).findFirst().orElseThrow(AssertionError::new);

            assertEquals(ownerId, loadedPlayer.creatorUuid());
            assertFalse(loadedPlayer.isServerLine(), "Player-created v1 line must remain player-owned");
            assertTrue(loadedPlayer.managers().isEmpty());
            assertEquals(null, loadedPlayer.fareOverride());

            assertEquals(null, loadedLegacy.creatorUuid());
            assertTrue(loadedLegacy.isServerLine(), "Console/legacy v1 line (null creator) must be server/public");
            assertTrue(loadedLegacy.managers().isEmpty());
            assertEquals(null, loadedLegacy.fareOverride());

            // Update franchise fields and transfer to server (null creator), persisting under schema v2.
            Set<UUID> managers = new LinkedHashSet<UUID>(Collections.singletonList(managerId));
            MetroLine updated = loadedPlayer
                    .withManagers(managers)
                    .withFareOverride(new BigDecimal("4.75"))
                    .withCreator(null);
            storage.apply(Collections.singletonList(StorageOp.putLine(updated)));
        }

        // Reopen and confirm upgraded schema_version = 2 and persisted fields.
        try (SqliteMetroStorage reopened = SqliteMetroStorage.open(
                dbFile, StorageConfig.defaults(), StorageLogger.NOOP)) {
            assertEquals(2, reopened.schemaVersion());
            MetroLine reloaded = reopened.loadAll().lines().stream()
                    .filter(l -> l.id().equals(playerLineId)).findFirst().orElseThrow(AssertionError::new);
            assertEquals(Collections.singleton(managerId), reloaded.managers());
            assertEquals(new BigDecimal("4.75"), reloaded.fareOverride());
            assertTrue(reloaded.isServerLine());
        }
    }
}
