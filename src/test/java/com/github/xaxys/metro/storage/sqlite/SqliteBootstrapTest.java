package com.github.xaxys.metro.storage.sqlite;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.storage.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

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
}
