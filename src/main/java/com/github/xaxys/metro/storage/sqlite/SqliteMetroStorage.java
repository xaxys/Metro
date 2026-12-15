package com.github.xaxys.metro.storage.sqlite;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * SQLite WAL implementation of {@link MetroStorage} using lowest-common-denominator SQL
 * compatible with SQLite 3.18+ (no UPSERT, RETURNING, STRICT, or DROP COLUMN).
 *
 * <p>Entity tables with foreign-key children use {@code UPDATE} followed by {@code INSERT} when
 * zero rows matched, avoiding {@code INSERT OR REPLACE} which would delete and cascade-wipe
 * child rows.
 */
public final class SqliteMetroStorage implements MetroStorage {

    public static final String BACKEND_NAME = "sqlite";

    private static final String SQL_UPDATE_LINE =
            "UPDATE metro_lines SET name = ?, mode = ?, speed = ?, creator_uuid = ?, "
                    + "managers = ?, fare_override = ?, public_line = ? WHERE id = ?";
    private static final String SQL_INSERT_LINE =
            "INSERT INTO metro_lines (id, name, mode, speed, creator_uuid, managers, fare_override, public_line) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String SQL_DELETE_LINE =
            "DELETE FROM metro_lines WHERE id = ?";

    private static final String SQL_UPDATE_STATION =
            "UPDATE metro_stations SET line_id = ?, station_index = ?, name = ? WHERE id = ?";
    private static final String SQL_INSERT_STATION =
            "INSERT INTO metro_stations (id, line_id, station_index, name) VALUES (?, ?, ?, ?)";
    private static final String SQL_DELETE_STATION =
            "DELETE FROM metro_stations WHERE id = ?";

    private static final String SQL_UPDATE_PLATFORM =
            "UPDATE metro_platforms SET station_id = ?, tag_number = ?, world_id = ?, "
                    + "x = ?, y = ?, z = ?, sign_facing = ?, launch_direction = ?, bound = ?, "
                    + "selected_dest_station_id = ? WHERE id = ?";
    private static final String SQL_INSERT_PLATFORM =
            "INSERT INTO metro_platforms (id, station_id, tag_number, world_id, x, y, z, "
                    + "sign_facing, launch_direction, bound, selected_dest_station_id) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String SQL_DELETE_PLATFORM =
            "DELETE FROM metro_platforms WHERE id = ?";

    private static final String SQL_UPDATE_ROUTER =
            "UPDATE metro_routers SET line_id = ?, tag_number = ?, world_id = ?, "
                    + "x = ?, y = ?, z = ?, facing = ?, rule_1 = ?, rule_2 = ? WHERE id = ?";
    private static final String SQL_INSERT_ROUTER =
            "INSERT INTO metro_routers (id, line_id, tag_number, world_id, x, y, z, "
                    + "facing, rule_1, rule_2) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String SQL_DELETE_ROUTER =
            "DELETE FROM metro_routers WHERE id = ?";

    private static final String SQL_REPLACE_OPEN_DOOR =
            "INSERT OR REPLACE INTO metro_open_doors (world_id, x, y, z, block_data, opened_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?)";
    private static final String SQL_DELETE_OPEN_DOOR =
            "DELETE FROM metro_open_doors WHERE world_id = ? AND x = ? AND y = ? AND z = ?";

    private static final String SQL_REPLACE_META =
            "INSERT OR REPLACE INTO schema_meta (key, value) VALUES (?, ?)";
    private static final String SQL_DELETE_META =
            "DELETE FROM schema_meta WHERE key = ?";

    private final Path dbFile;
    private final StorageConfig.SqliteSyncMode syncMode;
    private final Connection connection;
    private final String sqliteVersion;
    private final int schemaVersion;
    private boolean closed;

    private SqliteMetroStorage(
            Path dbFile,
            StorageConfig.SqliteSyncMode syncMode,
            SqliteBootstrap.OpenedDatabase opened) {
        this.dbFile = dbFile;
        this.syncMode = syncMode;
        this.connection = opened.connection();
        this.sqliteVersion = opened.sqliteVersion();
        this.schemaVersion = opened.schemaVersion();
    }

    public static SqliteMetroStorage open(
            Path dbFile,
            StorageConfig.SqliteSyncMode syncMode,
            int busyTimeoutMs,
            SqliteDriverProbe probe,
            StorageLogger logger) throws StorageException {
        StorageConfig.SqliteSyncMode effectiveSync = syncMode == null
                ? StorageConfig.DEFAULT_SQLITE_SYNC
                : syncMode;
        SqliteBootstrap.OpenedDatabase opened = SqliteBootstrap.open(
                dbFile, effectiveSync, busyTimeoutMs, probe);
        StorageLogger effectiveLogger = logger == null ? StorageLogger.NOOP : logger;
        effectiveLogger.info(
                "storage.sqlite-opened",
                opened.sqliteVersion(),
                Integer.valueOf(opened.schemaVersion()),
                effectiveSync.name());
        return new SqliteMetroStorage(dbFile, effectiveSync, opened);
    }

    public static SqliteMetroStorage open(Path dbFile, StorageConfig config, StorageLogger logger)
            throws StorageException {
        return open(
                dbFile,
                config.sqliteSynchronous(),
                config.sqliteBusyTimeoutMs(),
                SqliteDriverProbe.DEFAULT,
                logger);
    }

    @Override
    public String backendName() {
        return BACKEND_NAME;
    }

    public String sqliteVersion() {
        return sqliteVersion;
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    @Override
    public synchronized StorageSnapshot loadAll() throws StorageException {
        ensureOpen();
        try {
            List<MetroLine> lines = loadLines();
            List<MetroStation> stations = loadStations();
            List<MetroPlatform> platforms = loadPlatforms();
            List<MetroRouter> routers = loadRouters();
            List<OpenDoorRecord> openDoors = loadOpenDoors();
            Map<String, String> meta = loadMeta();
            return new StorageSnapshot(lines, stations, platforms, routers, openDoors, meta);
        } catch (StorageException e) {
            throw e;
        } catch (SQLException e) {
            throw new StorageException("storage.error.sqlite-load", e);
        } finally {
            rollbackQuietly();
        }
    }

    @Override
    public synchronized void apply(List<StorageOp> ops) throws StorageException {
        ensureOpen();
        Objects.requireNonNull(ops, "ops");
        if (ops.isEmpty()) {
            return;
        }
        try {
            for (StorageOp op : ops) {
                Objects.requireNonNull(op, "op");
                applyOp(op);
            }
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            rollbackQuietly();
            throw new StorageException("storage.error.sqlite-apply", e);
        }
    }

    @Override
    public Map<String, String> diagnostics() {
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put("backend", BACKEND_NAME);
        map.put("file", dbFile.toAbsolutePath().toString());
        map.put("sqlite.version", sqliteVersion);
        map.put("schema.version", Integer.toString(schemaVersion));
        map.put("sqlite.synchronous", syncMode.name());
        return Collections.unmodifiableMap(map);
    }

    @Override
    public synchronized void close() throws StorageException {
        if (closed) {
            return;
        }
        closed = true;
        rollbackQuietly();
        try {
            try {
                connection.setAutoCommit(true);
                try (Statement stmt = connection.createStatement()) {
                    stmt.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                }
            } catch (SQLException e) {
                // Best-effort checkpoint; closing the connection still leaves WAL durable.
            }
            connection.close();
        } catch (SQLException e) {
            throw new StorageException("storage.error.sqlite-close", e);
        }
    }

    // ------------------------------------------------------------------ queries

    private List<MetroLine> loadLines() throws SQLException, StorageException {
        List<MetroLine> result = new ArrayList<MetroLine>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, name, mode, speed, creator_uuid, managers, fare_override, public_line "
                             + "FROM metro_lines")) {
            while (rs.next()) {
                try {
                    UUID id = parseUuid(rs.getString(1));
                    String name = requireNonNullColumn(rs.getString(2));
                    LineMode mode = parseLineMode(rs.getString(3));
                    double speed = requireDoubleColumn(rs, 4);
                    UUID creatorUuid = parseNullableUuid(rs.getString(5));
                    Set<UUID> managers = parseManagersColumn(rs.getString(6));
                    BigDecimal fareOverride = parseNullableBigDecimal(rs.getString(7));
                    boolean legacyPublic = requireIntColumn(rs, 8) != 0;
                    if (legacyPublic) {
                        creatorUuid = null;
                    }
                    result.add(new MetroLine(
                            id, name, mode, speed, creatorUuid, managers, fareOverride));
                } catch (MetroException | IllegalArgumentException | NullPointerException e) {
                    throw new StorageException("storage.error.sqlite-corrupt-row", e, "metro_lines");
                }
            }
        }
        return result;
    }

    private List<MetroStation> loadStations() throws SQLException, StorageException {
        List<MetroStation> result = new ArrayList<MetroStation>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, line_id, station_index, name FROM metro_stations")) {
            while (rs.next()) {
                try {
                    UUID id = parseUuid(rs.getString(1));
                    UUID lineId = parseUuid(rs.getString(2));
                    int index = requireIntColumn(rs, 3);
                    String name = requireNonNullColumn(rs.getString(4));
                    result.add(new MetroStation(id, lineId, index, name));
                } catch (MetroException | IllegalArgumentException | NullPointerException e) {
                    throw new StorageException("storage.error.sqlite-corrupt-row", e, "metro_stations");
                }
            }
        }
        return result;
    }

    private List<MetroPlatform> loadPlatforms() throws SQLException, StorageException {
        List<MetroPlatform> result = new ArrayList<MetroPlatform>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, station_id, tag_number, world_id, x, y, z, "
                             + "sign_facing, launch_direction, bound, selected_dest_station_id "
                             + "FROM metro_platforms")) {
            while (rs.next()) {
                try {
                    UUID id = parseUuid(rs.getString(1));
                    UUID stationId = parseUuid(rs.getString(2));
                    int tagNumber = requireIntColumn(rs, 3);
                    BlockPos pos = new BlockPos(
                            parseUuid(rs.getString(4)),
                            requireIntColumn(rs, 5),
                            requireIntColumn(rs, 6),
                            requireIntColumn(rs, 7));
                    Direction signFacing = parseNullableDirection(rs.getString(8));
                    Direction launchDirection = parseRequiredDirection(rs.getString(9));
                    PlatformBound bound = parsePlatformBound(rs.getString(10));
                    UUID selectedDest = parseNullableUuid(rs.getString(11));
                    result.add(new MetroPlatform(
                            id, stationId, tagNumber, pos, signFacing, launchDirection, bound, selectedDest));
                } catch (MetroException | IllegalArgumentException | NullPointerException e) {
                    throw new StorageException("storage.error.sqlite-corrupt-row", e, "metro_platforms");
                }
            }
        }
        return result;
    }

    private List<MetroRouter> loadRouters() throws SQLException, StorageException {
        List<MetroRouter> result = new ArrayList<MetroRouter>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, line_id, tag_number, world_id, x, y, z, facing, rule_1, rule_2 "
                             + "FROM metro_routers")) {
            while (rs.next()) {
                try {
                    UUID id = parseUuid(rs.getString(1));
                    UUID lineId = parseUuid(rs.getString(2));
                    int tagNumber = requireIntColumn(rs, 3);
                    BlockPos pos = new BlockPos(
                            parseUuid(rs.getString(4)),
                            requireIntColumn(rs, 5),
                            requireIntColumn(rs, 6),
                            requireIntColumn(rs, 7));
                    Direction facing = parseRequiredDirection(rs.getString(8));
                    RouterRule rule1 = RouterRule.parse(requireNonNullColumn(rs.getString(9)));
                    RouterRule rule2 = RouterRule.parse(requireNonNullColumn(rs.getString(10)));
                    result.add(new MetroRouter(id, lineId, tagNumber, pos, facing, rule1, rule2));
                } catch (MetroException | IllegalArgumentException | NullPointerException e) {
                    throw new StorageException("storage.error.sqlite-corrupt-row", e, "metro_routers");
                }
            }
        }
        return result;
    }

    private List<OpenDoorRecord> loadOpenDoors() throws SQLException, StorageException {
        List<OpenDoorRecord> result = new ArrayList<OpenDoorRecord>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT world_id, x, y, z, block_data, opened_at FROM metro_open_doors")) {
            while (rs.next()) {
                try {
                    BlockPos pos = new BlockPos(
                            parseUuid(rs.getString(1)),
                            requireIntColumn(rs, 2),
                            requireIntColumn(rs, 3),
                            requireIntColumn(rs, 4));
                    String blockData = requireNonNullColumn(rs.getString(5));
                    long openedAt = requireLongColumn(rs, 6);
                    result.add(new OpenDoorRecord(pos, blockData, openedAt));
                } catch (IllegalArgumentException | NullPointerException e) {
                    throw new StorageException("storage.error.sqlite-corrupt-row", e, "metro_open_doors");
                }
            }
        }
        return result;
    }

    private Map<String, String> loadMeta() throws SQLException, StorageException {
        Map<String, String> result = new LinkedHashMap<String, String>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT key, value FROM schema_meta WHERE key <> ?")) {
            ps.setString(1, SqliteBootstrap.SCHEMA_VERSION_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString(1);
                    String value = rs.getString(2);
                    if (key == null || value == null) {
                        throw new StorageException("storage.error.sqlite-corrupt-row", "schema_meta");
                    }
                    result.put(key, value);
                }
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ mutations

    private void applyOp(StorageOp op) throws SQLException {
        switch (op.kind()) {
            case PUT_LINE:
                upsertLine(op.line());
                break;
            case DELETE_LINE:
                deleteById(SQL_DELETE_LINE, op.entityId());
                break;
            case PUT_STATION:
                upsertStation(op.station());
                break;
            case DELETE_STATION:
                deleteById(SQL_DELETE_STATION, op.entityId());
                break;
            case PUT_PLATFORM:
                upsertPlatform(op.platform());
                break;
            case DELETE_PLATFORM:
                deleteById(SQL_DELETE_PLATFORM, op.entityId());
                break;
            case PUT_ROUTER:
                upsertRouter(op.router());
                break;
            case DELETE_ROUTER:
                deleteById(SQL_DELETE_ROUTER, op.entityId());
                break;
            case PUT_OPEN_DOOR:
                replaceOpenDoor(op.openDoor());
                break;
            case DELETE_OPEN_DOOR:
                deleteOpenDoor(op.doorPos());
                break;
            case PUT_META:
                replaceMeta(op.metaKey(), op.metaValue());
                break;
            case DELETE_META:
                deleteMeta(op.metaKey());
                break;
            default:
                throw new IllegalArgumentException("storage.error.unknown-op");
        }
    }

    private void upsertLine(MetroLine line) throws SQLException {
        String managersCsv = formatManagersColumn(line.managers());
        String fareText = line.fareOverride() == null ? null : line.fareOverride().toPlainString();
        int publicFlag = line.isServerLine() ? 1 : 0;
        int updated;
        try (PreparedStatement ps = connection.prepareStatement(SQL_UPDATE_LINE)) {
            ps.setString(1, line.name());
            ps.setString(2, line.mode().name());
            ps.setDouble(3, line.speed());
            setNullableUuid(ps, 4, line.creatorUuid());
            ps.setString(5, managersCsv);
            setNullableString(ps, 6, fareText);
            ps.setInt(7, publicFlag);
            ps.setString(8, line.id().toString());
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement ps = connection.prepareStatement(SQL_INSERT_LINE)) {
                ps.setString(1, line.id().toString());
                ps.setString(2, line.name());
                ps.setString(3, line.mode().name());
                ps.setDouble(4, line.speed());
                setNullableUuid(ps, 5, line.creatorUuid());
                ps.setString(6, managersCsv);
                setNullableString(ps, 7, fareText);
                ps.setInt(8, publicFlag);
                ps.executeUpdate();
            }
        }
    }

    private void upsertStation(MetroStation station) throws SQLException {
        int updated;
        try (PreparedStatement ps = connection.prepareStatement(SQL_UPDATE_STATION)) {
            ps.setString(1, station.lineId().toString());
            ps.setInt(2, station.index());
            ps.setString(3, station.name());
            ps.setString(4, station.id().toString());
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement ps = connection.prepareStatement(SQL_INSERT_STATION)) {
                ps.setString(1, station.id().toString());
                ps.setString(2, station.lineId().toString());
                ps.setInt(3, station.index());
                ps.setString(4, station.name());
                ps.executeUpdate();
            }
        }
    }

    private void upsertPlatform(MetroPlatform platform) throws SQLException {
        BlockPos pos = platform.signPos();
        int updated;
        try (PreparedStatement ps = connection.prepareStatement(SQL_UPDATE_PLATFORM)) {
            ps.setString(1, platform.stationId().toString());
            ps.setInt(2, platform.tagNumber());
            ps.setString(3, pos.worldId().toString());
            ps.setInt(4, pos.x());
            ps.setInt(5, pos.y());
            ps.setInt(6, pos.z());
            setNullableString(ps, 7, platform.signFacing() == null ? null : platform.signFacing().shortName());
            ps.setString(8, platform.launchDirection().shortName());
            ps.setString(9, platform.bound().name());
            setNullableUuid(ps, 10, platform.selectedDestStationId());
            ps.setString(11, platform.id().toString());
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement ps = connection.prepareStatement(SQL_INSERT_PLATFORM)) {
                ps.setString(1, platform.id().toString());
                ps.setString(2, platform.stationId().toString());
                ps.setInt(3, platform.tagNumber());
                ps.setString(4, pos.worldId().toString());
                ps.setInt(5, pos.x());
                ps.setInt(6, pos.y());
                ps.setInt(7, pos.z());
                setNullableString(ps, 8, platform.signFacing() == null ? null : platform.signFacing().shortName());
                ps.setString(9, platform.launchDirection().shortName());
                ps.setString(10, platform.bound().name());
                setNullableUuid(ps, 11, platform.selectedDestStationId());
                ps.executeUpdate();
            }
        }
    }

    private void upsertRouter(MetroRouter router) throws SQLException {
        BlockPos pos = router.signPos();
        int updated;
        try (PreparedStatement ps = connection.prepareStatement(SQL_UPDATE_ROUTER)) {
            ps.setString(1, router.lineId().toString());
            ps.setInt(2, router.tagNumber());
            ps.setString(3, pos.worldId().toString());
            ps.setInt(4, pos.x());
            ps.setInt(5, pos.y());
            ps.setInt(6, pos.z());
            ps.setString(7, router.facing().shortName());
            ps.setString(8, router.rule(0).toSyntaxString());
            ps.setString(9, router.rule(1).toSyntaxString());
            ps.setString(10, router.id().toString());
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement ps = connection.prepareStatement(SQL_INSERT_ROUTER)) {
                ps.setString(1, router.id().toString());
                ps.setString(2, router.lineId().toString());
                ps.setInt(3, router.tagNumber());
                ps.setString(4, pos.worldId().toString());
                ps.setInt(5, pos.x());
                ps.setInt(6, pos.y());
                ps.setInt(7, pos.z());
                ps.setString(8, router.facing().shortName());
                ps.setString(9, router.rule(0).toSyntaxString());
                ps.setString(10, router.rule(1).toSyntaxString());
                ps.executeUpdate();
            }
        }
    }

    private void replaceOpenDoor(OpenDoorRecord door) throws SQLException {
        BlockPos pos = door.pos();
        try (PreparedStatement ps = connection.prepareStatement(SQL_REPLACE_OPEN_DOOR)) {
            ps.setString(1, pos.worldId().toString());
            ps.setInt(2, pos.x());
            ps.setInt(3, pos.y());
            ps.setInt(4, pos.z());
            ps.setString(5, door.blockData());
            ps.setLong(6, door.openedAt());
            ps.executeUpdate();
        }
    }

    private void deleteOpenDoor(BlockPos pos) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SQL_DELETE_OPEN_DOOR)) {
            ps.setString(1, pos.worldId().toString());
            ps.setInt(2, pos.x());
            ps.setInt(3, pos.y());
            ps.setInt(4, pos.z());
            ps.executeUpdate();
        }
    }

    private void replaceMeta(String key, String value) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SQL_REPLACE_META)) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        }
    }

    private void deleteMeta(String key) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SQL_DELETE_META)) {
            ps.setString(1, key);
            ps.executeUpdate();
        }
    }

    private void deleteById(String sql, UUID id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, id.toString());
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ parsing helpers

    private static void setNullableUuid(PreparedStatement ps, int index, UUID value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value.toString());
        }
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }

    private static String requireNonNullColumn(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("storage.error.null-column");
        }
        return raw;
    }

    private static int requireIntColumn(ResultSet rs, int index) throws SQLException {
        int val = rs.getInt(index);
        if (rs.wasNull()) {
            throw new IllegalArgumentException("storage.error.null-column");
        }
        return val;
    }

    private static long requireLongColumn(ResultSet rs, int index) throws SQLException {
        long val = rs.getLong(index);
        if (rs.wasNull()) {
            throw new IllegalArgumentException("storage.error.null-column");
        }
        return val;
    }

    private static double requireDoubleColumn(ResultSet rs, int index) throws SQLException {
        double val = rs.getDouble(index);
        if (rs.wasNull()) {
            throw new IllegalArgumentException("storage.error.null-column");
        }
        return val;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("storage.error.invalid-uuid");
        }
        return UUID.fromString(raw);
    }

    private static UUID parseNullableUuid(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        return UUID.fromString(raw);
    }

    private static String formatManagersColumn(Set<UUID> managers) {
        if (managers == null || managers.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(managers.size() * 37);
        for (UUID uuid : managers) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(uuid.toString());
        }
        return sb.toString();
    }

    private static Set<UUID> parseManagersColumn(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.emptySet();
        }
        String[] parts = raw.split(",");
        Set<UUID> managers = new LinkedHashSet<UUID>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                managers.add(UUID.fromString(trimmed));
            }
        }
        return managers;
    }

    private static BigDecimal parseNullableBigDecimal(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return MetroLine.parseFareOverride(trimmed);
    }

    private static LineMode parseLineMode(String raw) {
        LineMode mode = LineMode.parse(raw);
        if (mode == null) {
            throw new IllegalArgumentException("storage.error.invalid-mode");
        }
        return mode;
    }

    private static PlatformBound parsePlatformBound(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("storage.error.invalid-bound");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        for (PlatformBound bound : PlatformBound.values()) {
            if (bound.name().equals(upper)) {
                return bound;
            }
        }
        PlatformBound bySymbol = PlatformBound.fromSymbol(raw.trim());
        if (bySymbol != null) {
            return bySymbol;
        }
        throw new IllegalArgumentException("storage.error.invalid-bound");
    }

    private static Direction parseNullableDirection(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Direction direction = Direction.parse(raw);
        if (direction == null) {
            throw new IllegalArgumentException("storage.error.invalid-direction");
        }
        return direction;
    }

    private static Direction parseRequiredDirection(String raw) {
        Direction direction = parseNullableDirection(raw);
        if (direction == null) {
            throw new IllegalArgumentException("storage.error.invalid-direction");
        }
        return direction;
    }

    private void ensureOpen() throws StorageException {
        if (closed) {
            throw new StorageException("storage.error.closed");
        }
    }

    private void rollbackQuietly() {
        try {
            if (!connection.isClosed() && !connection.getAutoCommit()) {
                connection.rollback();
            }
        } catch (SQLException e) {
            // ignored
        }
    }
}
