package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.state.RegistryDelta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Atomic row/entity-level storage mutation applied in batches via {@link MetroStorage#apply(List)}.
 */
public final class StorageOp {

    public static final String RESERVED_SCHEMA_VERSION_KEY = "schema_version";

    public enum Kind {
        PUT_LINE,
        DELETE_LINE,
        PUT_STATION,
        DELETE_STATION,
        PUT_PLATFORM,
        DELETE_PLATFORM,
        PUT_ROUTER,
        DELETE_ROUTER,
        PUT_OPEN_DOOR,
        DELETE_OPEN_DOOR,
        PUT_META,
        DELETE_META
    }

    private final Kind kind;
    private final UUID entityId;
    private final MetroLine line;
    private final MetroStation station;
    private final MetroPlatform platform;
    private final MetroRouter router;
    private final BlockPos doorPos;
    private final OpenDoorRecord openDoor;
    private final String metaKey;
    private final String metaValue;

    private StorageOp(
            Kind kind,
            UUID entityId,
            MetroLine line,
            MetroStation station,
            MetroPlatform platform,
            MetroRouter router,
            BlockPos doorPos,
            OpenDoorRecord openDoor,
            String metaKey,
            String metaValue) {
        this.kind = kind;
        this.entityId = entityId;
        this.line = line;
        this.station = station;
        this.platform = platform;
        this.router = router;
        this.doorPos = doorPos;
        this.openDoor = openDoor;
        this.metaKey = metaKey;
        this.metaValue = metaValue;
    }

    public static StorageOp putLine(MetroLine line) {
        Objects.requireNonNull(line, "line");
        return new StorageOp(Kind.PUT_LINE, line.id(), line, null, null, null, null, null, null, null);
    }

    public static StorageOp deleteLine(UUID lineId) {
        Objects.requireNonNull(lineId, "lineId");
        return new StorageOp(Kind.DELETE_LINE, lineId, null, null, null, null, null, null, null, null);
    }

    public static StorageOp putStation(MetroStation station) {
        Objects.requireNonNull(station, "station");
        return new StorageOp(Kind.PUT_STATION, station.id(), null, station, null, null, null, null, null, null);
    }

    public static StorageOp deleteStation(UUID stationId) {
        Objects.requireNonNull(stationId, "stationId");
        return new StorageOp(Kind.DELETE_STATION, stationId, null, null, null, null, null, null, null, null);
    }

    public static StorageOp putPlatform(MetroPlatform platform) {
        Objects.requireNonNull(platform, "platform");
        return new StorageOp(Kind.PUT_PLATFORM, platform.id(), null, null, platform, null, null, null, null, null);
    }

    public static StorageOp deletePlatform(UUID platformId) {
        Objects.requireNonNull(platformId, "platformId");
        return new StorageOp(Kind.DELETE_PLATFORM, platformId, null, null, null, null, null, null, null, null);
    }

    public static StorageOp putRouter(MetroRouter router) {
        Objects.requireNonNull(router, "router");
        return new StorageOp(Kind.PUT_ROUTER, router.id(), null, null, null, router, null, null, null, null);
    }

    public static StorageOp deleteRouter(UUID routerId) {
        Objects.requireNonNull(routerId, "routerId");
        return new StorageOp(Kind.DELETE_ROUTER, routerId, null, null, null, null, null, null, null, null);
    }

    public static StorageOp putOpenDoor(OpenDoorRecord openDoor) {
        Objects.requireNonNull(openDoor, "openDoor");
        return new StorageOp(Kind.PUT_OPEN_DOOR, null, null, null, null, null, openDoor.pos(), openDoor, null, null);
    }

    public static StorageOp deleteOpenDoor(BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        return new StorageOp(Kind.DELETE_OPEN_DOOR, null, null, null, null, null, pos, null, null, null);
    }

    public static StorageOp putMeta(String key, String value) {
        validateMetaKey(key);
        Objects.requireNonNull(value, "value");
        return new StorageOp(Kind.PUT_META, null, null, null, null, null, null, null, key, value);
    }

    public static StorageOp deleteMeta(String key) {
        validateMetaKey(key);
        return new StorageOp(Kind.DELETE_META, null, null, null, null, null, null, null, key, null);
    }

    /**
     * Converts a {@link RegistryDelta} into an ordered list of atomic storage operations:
     * parent-first puts (lines, stations, platforms, routers) followed by child-first deletes
     * (routers, platforms, stations, lines).
     */
    public static List<StorageOp> fromDelta(RegistryDelta delta) {
        Objects.requireNonNull(delta, "delta");
        if (delta.isEmpty()) {
            return Collections.emptyList();
        }
        List<StorageOp> ops = new ArrayList<StorageOp>();
        for (MetroLine line : delta.putLines()) {
            ops.add(putLine(line));
        }
        for (MetroStation station : delta.putStations()) {
            ops.add(putStation(station));
        }
        for (MetroPlatform platform : delta.putPlatforms()) {
            ops.add(putPlatform(platform));
        }
        for (MetroRouter router : delta.putRouters()) {
            ops.add(putRouter(router));
        }
        for (MetroRouter router : delta.removedRouters()) {
            ops.add(deleteRouter(router.id()));
        }
        for (MetroPlatform platform : delta.removedPlatforms()) {
            ops.add(deletePlatform(platform.id()));
        }
        for (MetroStation station : delta.removedStations()) {
            ops.add(deleteStation(station.id()));
        }
        for (MetroLine line : delta.removedLines()) {
            ops.add(deleteLine(line.id()));
        }
        return Collections.unmodifiableList(ops);
    }

    /**
     * Converts an entire {@link StorageSnapshot} into parent-first put operations (used for
     * one-time cross-backend import).
     */
    public static List<StorageOp> fromSnapshot(StorageSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.isEmpty()) {
            return Collections.emptyList();
        }
        List<StorageOp> ops = new ArrayList<StorageOp>();
        for (MetroLine line : snapshot.lines()) {
            ops.add(putLine(line));
        }
        for (MetroStation station : snapshot.stations()) {
            ops.add(putStation(station));
        }
        for (MetroPlatform platform : snapshot.platforms()) {
            ops.add(putPlatform(platform));
        }
        for (MetroRouter router : snapshot.routers()) {
            ops.add(putRouter(router));
        }
        for (OpenDoorRecord door : snapshot.openDoors()) {
            ops.add(putOpenDoor(door));
        }
        for (Map.Entry<String, String> entry : snapshot.meta().entrySet()) {
            if (!RESERVED_SCHEMA_VERSION_KEY.equals(entry.getKey())) {
                ops.add(putMeta(entry.getKey(), entry.getValue()));
            }
        }
        return Collections.unmodifiableList(ops);
    }

    private static void validateMetaKey(String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("storage.error.empty-meta-key");
        }
        if (RESERVED_SCHEMA_VERSION_KEY.equals(key)) {
            throw new IllegalArgumentException("storage.error.reserved-meta-key");
        }
    }

    public Kind kind() {
        return kind;
    }

    public UUID entityId() {
        return entityId;
    }

    public MetroLine line() {
        return line;
    }

    public MetroStation station() {
        return station;
    }

    public MetroPlatform platform() {
        return platform;
    }

    public MetroRouter router() {
        return router;
    }

    public BlockPos doorPos() {
        return doorPos;
    }

    public OpenDoorRecord openDoor() {
        return openDoor;
    }

    public String metaKey() {
        return metaKey;
    }

    public String metaValue() {
        return metaValue;
    }
}
