package com.github.xaxys.metro.storage.sqlite;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.storage.StorageException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Opens a SQLite connection, configures WAL/durability PRAGMAs, validates the schema version
 * without ever downgrading a newer database, auto-upgrades schema v1 to v2 in a transaction,
 * and creates tables using SQLite 3.18 compatible SQL.
 */
public final class SqliteBootstrap {

    public static final int CURRENT_SCHEMA_VERSION = 2;
    public static final String SCHEMA_VERSION_KEY = "schema_version";
    public static final int BUSY_TIMEOUT_MILLIS = 5000;

    private static final String SQL_CREATE_SCHEMA_META =
            "CREATE TABLE IF NOT EXISTS schema_meta ("
                    + "key TEXT PRIMARY KEY, "
                    + "value TEXT NOT NULL"
                    + ")";

    private static final String SQL_CREATE_LINES =
            "CREATE TABLE IF NOT EXISTS metro_lines ("
                    + "id TEXT PRIMARY KEY, "
                    + "name TEXT NOT NULL, "
                    + "mode TEXT NOT NULL, "
                    + "speed REAL NOT NULL, "
                    + "creator_uuid TEXT, "
                    + "managers TEXT NOT NULL DEFAULT '', "
                    + "fare_override TEXT, "
                    + "public_line INTEGER NOT NULL DEFAULT 0"
                    + ")";

    private static final String SQL_CREATE_STATIONS =
            "CREATE TABLE IF NOT EXISTS metro_stations ("
                    + "id TEXT PRIMARY KEY, "
                    + "line_id TEXT NOT NULL, "
                    + "station_index INTEGER NOT NULL, "
                    + "name TEXT NOT NULL, "
                    + "FOREIGN KEY (line_id) REFERENCES metro_lines(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED"
                    + ")";

    private static final String SQL_CREATE_PLATFORMS =
            "CREATE TABLE IF NOT EXISTS metro_platforms ("
                    + "id TEXT PRIMARY KEY, "
                    + "station_id TEXT NOT NULL, "
                    + "tag_number INTEGER NOT NULL, "
                    + "world_id TEXT NOT NULL, "
                    + "x INTEGER NOT NULL, "
                    + "y INTEGER NOT NULL, "
                    + "z INTEGER NOT NULL, "
                    + "sign_facing TEXT, "
                    + "launch_direction TEXT NOT NULL, "
                    + "bound TEXT NOT NULL, "
                    + "selected_dest_station_id TEXT, "
                    + "FOREIGN KEY (station_id) REFERENCES metro_stations(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED"
                    + ")";

    private static final String SQL_CREATE_ROUTERS =
            "CREATE TABLE IF NOT EXISTS metro_routers ("
                    + "id TEXT PRIMARY KEY, "
                    + "line_id TEXT NOT NULL, "
                    + "tag_number INTEGER NOT NULL, "
                    + "world_id TEXT NOT NULL, "
                    + "x INTEGER NOT NULL, "
                    + "y INTEGER NOT NULL, "
                    + "z INTEGER NOT NULL, "
                    + "facing TEXT NOT NULL, "
                    + "rule_1 TEXT NOT NULL, "
                    + "rule_2 TEXT NOT NULL, "
                    + "FOREIGN KEY (line_id) REFERENCES metro_lines(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED"
                    + ")";

    private static final String SQL_CREATE_OPEN_DOORS =
            "CREATE TABLE IF NOT EXISTS metro_open_doors ("
                    + "world_id TEXT NOT NULL, "
                    + "x INTEGER NOT NULL, "
                    + "y INTEGER NOT NULL, "
                    + "z INTEGER NOT NULL, "
                    + "block_data TEXT NOT NULL, "
                    + "opened_at INTEGER NOT NULL, "
                    + "PRIMARY KEY (world_id, x, y, z)"
                    + ")";

    private static final String[] INDEX_STATEMENTS = new String[] {
            "CREATE INDEX IF NOT EXISTS idx_metro_lines_name ON metro_lines (name)",
            "CREATE INDEX IF NOT EXISTS idx_metro_stations_line_idx ON metro_stations (line_id, station_index)",
            "CREATE INDEX IF NOT EXISTS idx_metro_platforms_station ON metro_platforms (station_id, tag_number)",
            "CREATE INDEX IF NOT EXISTS idx_metro_platforms_pos ON metro_platforms (world_id, x, y, z)",
            "CREATE INDEX IF NOT EXISTS idx_metro_routers_line ON metro_routers (line_id, tag_number)",
            "CREATE INDEX IF NOT EXISTS idx_metro_routers_pos ON metro_routers (world_id, x, y, z)"
    };

    private SqliteBootstrap() {
    }

    public static OpenedDatabase open(
            Path dbFile,
            StorageConfig.SqliteSyncMode syncMode,
            int busyTimeoutMs,
            SqliteDriverProbe probe) throws StorageException {
        if (!probe.isAvailable()) {
            throw new StorageException("storage.error.sqlite-driver-missing");
        }
        int effectiveTimeout = Math.max(0, busyTimeoutMs);
        StorageConfig.SqliteSyncMode effectiveSync = syncMode == null
                ? StorageConfig.DEFAULT_SQLITE_SYNC
                : syncMode;
        Path absolute = dbFile.toAbsolutePath();
        Path parent = absolute.getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException e) {
                throw new StorageException("storage.error.sqlite-open", e, absolute.toString());
            }
        }
        Connection connection = null;
        try {
            String url = "jdbc:sqlite:".concat(absolute.toString());
            try {
                connection = DriverManager.getConnection(url);
            } catch (SQLException e) {
                if (isDriverOrNativeLoadFailure(e)) {
                    throw new StorageException("storage.error.sqlite-driver-init", e, absolute.toString());
                }
                throw e;
            }
            String sqliteVersion = configurePragmas(connection, effectiveSync, effectiveTimeout);
            int schemaVersion = initOrValidateSchema(connection);
            connection.setAutoCommit(false);
            return new OpenedDatabase(connection, sqliteVersion, schemaVersion);
        } catch (StorageException e) {
            closeQuietly(connection);
            throw e;
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new StorageException("storage.error.sqlite-open", e, absolute.toString());
        }
    }

    /**
     * Detects failures caused by a missing SQLite JDBC driver or a failed native JNI library load
     * (e.g. {@code noexec /tmp} or unsupported OS/arch where {@code SQLiteJDBCLoader} throws a
     * plain {@link Exception} wrapped inside a {@link SQLException} with {@code SQLState == null}).
     */
    public static boolean isDriverOrNativeLoadFailure(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 16) {
            if (current instanceof LinkageError || current instanceof ClassNotFoundException) {
                return true;
            }
            if (current instanceof SQLException) {
                String sqlState = ((SQLException) current).getSQLState();
                if ("08001".equals(sqlState)) {
                    return true;
                }
            }
            String msg = current.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("native library")
                        || lower.contains("no suitable driver")
                        || lower.contains("failed to load native")
                        || lower.contains("sqlitejdbcloader")) {
                    return true;
                }
            }
            for (StackTraceElement frame : current.getStackTrace()) {
                String cls = frame.getClassName();
                if ("org.sqlite.SQLiteJDBCLoader".equals(cls)) {
                    return true;
                }
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }

    private static String configurePragmas(
            Connection connection,
            StorageConfig.SqliteSyncMode syncMode,
            int busyTimeoutMs) throws SQLException {
        String version = "unknown";
        String syncPragma = syncMode == StorageConfig.SqliteSyncMode.FULL ? "FULL" : "NORMAL";
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("PRAGMA busy_timeout=" + busyTimeoutMs);
            stmt.execute("PRAGMA journal_mode=WAL");
            stmt.execute("PRAGMA synchronous=" + syncPragma);
            stmt.execute("PRAGMA foreign_keys=ON");
            try (ResultSet rs = stmt.executeQuery("SELECT sqlite_version()")) {
                if (rs.next()) {
                    version = rs.getString(1);
                }
            }
        }
        return version;
    }

    private static int initOrValidateSchema(Connection connection)
            throws SQLException, StorageException {
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            try (Statement stmt = connection.createStatement()) {
                stmt.execute(SQL_CREATE_SCHEMA_META);
            }
            Integer existingVersion = readSchemaVersion(connection);
            if (existingVersion != null && existingVersion.intValue() > CURRENT_SCHEMA_VERSION) {
                connection.rollback();
                throw new StorageException(
                        "storage.error.schema-newer",
                        existingVersion,
                        Integer.valueOf(CURRENT_SCHEMA_VERSION));
            }
            if (existingVersion != null && existingVersion.intValue() < 1) {
                connection.rollback();
                throw new StorageException("storage.error.schema-corrupt", existingVersion);
            }
            try (Statement stmt = connection.createStatement()) {
                stmt.execute(SQL_CREATE_LINES);
                stmt.execute(SQL_CREATE_STATIONS);
                stmt.execute(SQL_CREATE_PLATFORMS);
                stmt.execute(SQL_CREATE_ROUTERS);
                stmt.execute(SQL_CREATE_OPEN_DOORS);
                for (String sql : INDEX_STATEMENTS) {
                    stmt.execute(sql);
                }
            }
            if (existingVersion == null) {
                writeSchemaVersion(connection, CURRENT_SCHEMA_VERSION);
            } else if (existingVersion.intValue() < CURRENT_SCHEMA_VERSION) {
                migrateSchema(connection, existingVersion.intValue());
                writeSchemaVersion(connection, CURRENT_SCHEMA_VERSION);
            }
            connection.commit();
            return CURRENT_SCHEMA_VERSION;
        } catch (SQLException e) {
            rollbackQuietly(connection);
            throw e;
        } finally {
            connection.setAutoCommit(previousAutoCommit);
        }
    }

    private static void migrateSchema(Connection connection, int fromVersion) throws SQLException {
        if (fromVersion < 2) {
            migrateV1ToV2(connection);
        }
    }

    private static void migrateV1ToV2(Connection connection) throws SQLException {
        Set<String> existingColumns = readTableColumns(connection, "metro_lines");
        boolean addedPublicColumn = false;
        try (Statement stmt = connection.createStatement()) {
            if (!existingColumns.contains("managers")) {
                stmt.execute("ALTER TABLE metro_lines ADD COLUMN managers TEXT NOT NULL DEFAULT ''");
            }
            if (!existingColumns.contains("fare_override")) {
                stmt.execute("ALTER TABLE metro_lines ADD COLUMN fare_override TEXT");
            }
            if (!existingColumns.contains("public_line")) {
                stmt.execute("ALTER TABLE metro_lines ADD COLUMN public_line INTEGER NOT NULL DEFAULT 0");
                addedPublicColumn = true;
            }
            if (addedPublicColumn) {
                stmt.execute("UPDATE metro_lines SET public_line = 1 WHERE creator_uuid IS NULL");
            }
        }
    }

    private static Set<String> readTableColumns(Connection connection, String tableName) throws SQLException {
        Set<String> columns = new HashSet<String>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA table_info(" + tableName + ")")) {
            while (rs.next()) {
                String col = rs.getString("name");
                if (col != null) {
                    columns.add(col.toLowerCase(Locale.ROOT));
                }
            }
        }
        return columns;
    }

    private static Integer readSchemaVersion(Connection connection)
            throws SQLException, StorageException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT value FROM schema_meta WHERE key = ?")) {
            ps.setString(1, SCHEMA_VERSION_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                String raw = rs.getString(1);
                if (raw == null) {
                    throw new StorageException("storage.error.schema-corrupt", "null");
                }
                try {
                    return Integer.valueOf(Integer.parseInt(raw.trim()));
                } catch (NumberFormatException e) {
                    throw new StorageException("storage.error.schema-corrupt", e, raw);
                }
            }
        }
    }

    private static void writeSchemaVersion(Connection connection, int version) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO schema_meta (key, value) VALUES (?, ?)")) {
            ps.setString(1, SCHEMA_VERSION_KEY);
            ps.setString(2, Integer.toString(version));
            ps.executeUpdate();
        }
    }

    private static void rollbackQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.rollback();
        } catch (SQLException e) {
            // ignored
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException e) {
            // ignored
        }
    }

    public static final class OpenedDatabase {

        private final Connection connection;
        private final String sqliteVersion;
        private final int schemaVersion;

        OpenedDatabase(Connection connection, String sqliteVersion, int schemaVersion) {
            this.connection = connection;
            this.sqliteVersion = sqliteVersion;
            this.schemaVersion = schemaVersion;
        }

        public Connection connection() {
            return connection;
        }

        public String sqliteVersion() {
            return sqliteVersion;
        }

        public int schemaVersion() {
            return schemaVersion;
        }
    }
}
