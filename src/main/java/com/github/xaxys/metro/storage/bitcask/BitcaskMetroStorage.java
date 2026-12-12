package com.github.xaxys.metro.storage.bitcask;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;
import com.github.xaxys.metro.storage.codec.RecordCodec;
import com.github.xaxys.metro.storage.codec.RecordCodecRegistry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.UUID;

/**
 * Pure-Java Bitcask WAL implementation of {@link MetroStorage} (spec 3).
 *
 * <p>Key namespaces: {@code L:<uuid>}, {@code S:<uuid>}, {@code P:<uuid>}, {@code R:<uuid>},
 * {@code D:<worldUuid>:<x>:<y>:<z>}, and {@code M:<name>}. Values are encoded through
 * {@link RecordCodecRegistry} with a leading {@code codecId(1) | schemaVersion(1)} header.
 */
public final class BitcaskMetroStorage implements MetroStorage {

    public static final String BACKEND_NAME = "bitcask";
    public static final String PREFIX_LINE = "L:";
    public static final String PREFIX_STATION = "S:";
    public static final String PREFIX_PLATFORM = "P:";
    public static final String PREFIX_ROUTER = "R:";
    public static final String PREFIX_OPEN_DOOR = "D:";
    public static final String PREFIX_META = "M:";

    private final BitcaskStore store;
    private final RecordCodecRegistry codecs;
    private final StorageLogger logger;

    private BitcaskMetroStorage(BitcaskStore store, RecordCodecRegistry codecs, StorageLogger logger) {
        this.store = store;
        this.codecs = codecs;
        this.logger = logger == null ? StorageLogger.NOOP : logger;
    }

    public static BitcaskMetroStorage open(
            Path walFile,
            BitcaskOptions options,
            RecordCodecRegistry codecs,
            StorageLogger logger) throws StorageException {
        Objects.requireNonNull(walFile, "walFile");
        Objects.requireNonNull(codecs, "codecs");
        BitcaskOptions base = options == null ? BitcaskOptions.defaults() : options;
        // Disable internal auto-compact so BitcaskMetroStorage compacts after write and logs it.
        BitcaskOptions managed = new BitcaskOptions(base.compactMinBytes(), base.compactDeadRatio(), false);
        StorageLogger effectiveLogger = logger == null ? StorageLogger.NOOP : logger;
        BitcaskStore store;
        try {
            store = BitcaskStore.open(walFile, managed);
        } catch (IOException e) {
            throw new StorageException("storage.error.wal-open", e, walFile.toAbsolutePath().toString());
        }
        RecoveryReport report = store.recoveryReport();
        if (report.wasTruncated()) {
            effectiveLogger.warn(
                    "storage.wal-recovered",
                    report.reason().name(),
                    Long.valueOf(report.truncatedBytes()));
            if (report.corruptBackupFile() != null) {
                effectiveLogger.warn(
                        "storage.wal-corrupt-backup",
                        report.corruptBackupFile().toAbsolutePath().toString());
            }
        }
        return new BitcaskMetroStorage(store, codecs, effectiveLogger);
    }

    public static BitcaskMetroStorage open(Path walFile, StorageConfig config, StorageLogger logger)
            throws StorageException {
        BitcaskOptions options = new BitcaskOptions(
                config.bitcaskCompactMinBytes(),
                config.bitcaskCompactDeadRatio(),
                false);
        RecordCodecRegistry codecs = RecordCodecRegistry.forConfig(config.bitcaskCodec());
        return open(walFile, options, codecs, logger);
    }

    @Override
    public String backendName() {
        return BACKEND_NAME;
    }

    public RecoveryReport recoveryReport() {
        return store.recoveryReport();
    }

    public BitcaskStore store() {
        return store;
    }

    @Override
    public synchronized StorageSnapshot loadAll() throws StorageException {
        if (store.isClosed()) {
            throw new StorageException("storage.error.closed");
        }
        SortedMap<String, byte[]> entries = store.snapshot();
        List<MetroLine> lines = new ArrayList<MetroLine>();
        List<MetroStation> stations = new ArrayList<MetroStation>();
        List<MetroPlatform> platforms = new ArrayList<MetroPlatform>();
        List<MetroRouter> routers = new ArrayList<MetroRouter>();
        List<OpenDoorRecord> openDoors = new ArrayList<OpenDoorRecord>();
        Map<String, String> meta = new LinkedHashMap<String, String>();

        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            String key = entry.getKey();
            byte[] raw = entry.getValue();
            if (key.startsWith(PREFIX_LINE)) {
                lines.add(codecs.decoderFor(raw).decodeLine(raw));
            } else if (key.startsWith(PREFIX_STATION)) {
                stations.add(codecs.decoderFor(raw).decodeStation(raw));
            } else if (key.startsWith(PREFIX_PLATFORM)) {
                platforms.add(codecs.decoderFor(raw).decodePlatform(raw));
            } else if (key.startsWith(PREFIX_ROUTER)) {
                routers.add(codecs.decoderFor(raw).decodeRouter(raw));
            } else if (key.startsWith(PREFIX_OPEN_DOOR)) {
                openDoors.add(codecs.decoderFor(raw).decodeOpenDoor(raw));
            } else if (key.startsWith(PREFIX_META)) {
                String metaKey = key.substring(PREFIX_META.length());
                if (!StorageOp.RESERVED_SCHEMA_VERSION_KEY.equals(metaKey)) {
                    meta.put(metaKey, codecs.decoderFor(raw).decodeMeta(raw));
                }
            }
        }
        return new StorageSnapshot(lines, stations, platforms, routers, openDoors, meta);
    }

    @Override
    public synchronized void apply(List<StorageOp> ops) throws StorageException {
        if (store.isClosed()) {
            throw new StorageException("storage.error.closed");
        }
        Objects.requireNonNull(ops, "ops");
        if (ops.isEmpty()) {
            return;
        }
        RecordCodec encoder = codecs.writeCodec();
        List<Mutation> mutations = new ArrayList<Mutation>(ops.size());
        for (StorageOp op : ops) {
            Objects.requireNonNull(op, "op");
            mutations.add(toMutation(op, encoder));
        }
        try {
            store.write(mutations);
        } catch (IOException e) {
            throw new StorageException("storage.error.wal-write", e);
        }
        if (store.needsCompaction()) {
            try {
                long beforeBytes = store.fileSize();
                store.compact();
                logger.info(
                        "storage.compacted",
                        Integer.valueOf(store.keyCount()),
                        Long.valueOf(beforeBytes),
                        Long.valueOf(store.fileSize()));
            } catch (IOException e) {
                if (store.isClosed()) {
                    throw new StorageException("storage.error.wal-write", e);
                }
                logger.warn(e, "storage.compact-failed", e.getClass().getSimpleName());
            }
        }
    }

    @Override
    public synchronized Map<String, String> diagnostics() {
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put("backend", BACKEND_NAME);
        map.put("file", store.file().toAbsolutePath().toString());
        map.put("codec", codecs.writeCodec().name());
        if (!store.isClosed()) {
            map.put("wal.keys", Integer.toString(store.keyCount()));
            map.put("wal.size_bytes", Long.toString(store.fileSize()));
            map.put("wal.live_bytes", Long.toString(store.liveBytes()));
        }
        return Collections.unmodifiableMap(map);
    }

    @Override
    public synchronized void close() throws StorageException {
        try {
            store.close();
        } catch (IOException e) {
            throw new StorageException("storage.error.wal-close", e);
        }
    }

    public static String lineKey(UUID id) {
        return PREFIX_LINE.concat(id.toString());
    }

    public static String stationKey(UUID id) {
        return PREFIX_STATION.concat(id.toString());
    }

    public static String platformKey(UUID id) {
        return PREFIX_PLATFORM.concat(id.toString());
    }

    public static String routerKey(UUID id) {
        return PREFIX_ROUTER.concat(id.toString());
    }

    public static String openDoorKey(BlockPos pos) {
        return String.format(
                Locale.ROOT,
                "%s%s:%d:%d:%d",
                PREFIX_OPEN_DOOR,
                pos.worldId().toString(),
                Integer.valueOf(pos.x()),
                Integer.valueOf(pos.y()),
                Integer.valueOf(pos.z()));
    }

    public static String metaKey(String name) {
        return PREFIX_META.concat(name);
    }

    private static Mutation toMutation(StorageOp op, RecordCodec encoder) throws StorageException {
        switch (op.kind()) {
            case PUT_LINE:
                return Mutation.put(lineKey(op.line().id()), encoder.encodeLine(op.line()));
            case DELETE_LINE:
                return Mutation.delete(lineKey(op.entityId()));
            case PUT_STATION:
                return Mutation.put(stationKey(op.station().id()), encoder.encodeStation(op.station()));
            case DELETE_STATION:
                return Mutation.delete(stationKey(op.entityId()));
            case PUT_PLATFORM:
                return Mutation.put(platformKey(op.platform().id()), encoder.encodePlatform(op.platform()));
            case DELETE_PLATFORM:
                return Mutation.delete(platformKey(op.entityId()));
            case PUT_ROUTER:
                return Mutation.put(routerKey(op.router().id()), encoder.encodeRouter(op.router()));
            case DELETE_ROUTER:
                return Mutation.delete(routerKey(op.entityId()));
            case PUT_OPEN_DOOR:
                return Mutation.put(openDoorKey(op.openDoor().pos()), encoder.encodeOpenDoor(op.openDoor()));
            case DELETE_OPEN_DOOR:
                return Mutation.delete(openDoorKey(op.doorPos()));
            case PUT_META:
                return Mutation.put(metaKey(op.metaKey()), encoder.encodeMeta(op.metaValue()));
            case DELETE_META:
                return Mutation.delete(metaKey(op.metaKey()));
            default:
                throw new StorageException("storage.error.unknown-op");
        }
    }
}
