package com.github.xaxys.metro.storage.sqlite;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.storage.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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
            stmt.execute("CREATE TABLE metro_lines (id TEXT PRIMARY KEY, name TEXT, mode TEXT, speed REAL, creator_uuid TEXT)");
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
}
