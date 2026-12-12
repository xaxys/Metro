package com.github.xaxys.metro.config;

import java.util.Objects;

/**
 * Immutable storage settings from {@code config.yml}.
 */
public final class StorageConfig {

    public enum Backend {
        SQLITE,
        BITCASK
    }

    public enum SqliteSyncMode {
        NORMAL,
        FULL
    }

    public enum BitcaskCodec {
        BUILTIN,
        BUBBLER
    }

    public static final Backend DEFAULT_BACKEND = Backend.SQLITE;
    public static final String DEFAULT_SQLITE_FILE = "metro.db";
    public static final SqliteSyncMode DEFAULT_SQLITE_SYNC = SqliteSyncMode.NORMAL;
    public static final int DEFAULT_SQLITE_BUSY_TIMEOUT_MS = 5000;
    public static final String DEFAULT_BITCASK_FILE = "metro.wal";
    public static final BitcaskCodec DEFAULT_BITCASK_CODEC = BitcaskCodec.BUILTIN;
    public static final long DEFAULT_BITCASK_COMPACT_MIN_BYTES = 262144L;
    public static final double DEFAULT_BITCASK_COMPACT_DEAD_RATIO = 0.5;

    private final Backend backend;
    private final String sqliteFile;
    private final SqliteSyncMode sqliteSynchronous;
    private final int sqliteBusyTimeoutMs;
    private final String bitcaskFile;
    private final BitcaskCodec bitcaskCodec;
    private final long bitcaskCompactMinBytes;
    private final double bitcaskCompactDeadRatio;

    public StorageConfig(
            Backend backend,
            String sqliteFile,
            SqliteSyncMode sqliteSynchronous,
            int sqliteBusyTimeoutMs,
            String bitcaskFile,
            BitcaskCodec bitcaskCodec,
            long bitcaskCompactMinBytes,
            double bitcaskCompactDeadRatio) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.sqliteFile = Objects.requireNonNull(sqliteFile, "sqliteFile");
        this.sqliteSynchronous = Objects.requireNonNull(sqliteSynchronous, "sqliteSynchronous");
        this.sqliteBusyTimeoutMs = sqliteBusyTimeoutMs;
        this.bitcaskFile = Objects.requireNonNull(bitcaskFile, "bitcaskFile");
        this.bitcaskCodec = Objects.requireNonNull(bitcaskCodec, "bitcaskCodec");
        this.bitcaskCompactMinBytes = bitcaskCompactMinBytes;
        this.bitcaskCompactDeadRatio = bitcaskCompactDeadRatio;
    }

    public static StorageConfig defaults() {
        return new StorageConfig(
                DEFAULT_BACKEND,
                DEFAULT_SQLITE_FILE,
                DEFAULT_SQLITE_SYNC,
                DEFAULT_SQLITE_BUSY_TIMEOUT_MS,
                DEFAULT_BITCASK_FILE,
                DEFAULT_BITCASK_CODEC,
                DEFAULT_BITCASK_COMPACT_MIN_BYTES,
                DEFAULT_BITCASK_COMPACT_DEAD_RATIO);
    }

    public Backend backend() {
        return backend;
    }

    public String sqliteFile() {
        return sqliteFile;
    }

    public SqliteSyncMode sqliteSynchronous() {
        return sqliteSynchronous;
    }

    public int sqliteBusyTimeoutMs() {
        return sqliteBusyTimeoutMs;
    }

    public String bitcaskFile() {
        return bitcaskFile;
    }

    public BitcaskCodec bitcaskCodec() {
        return bitcaskCodec;
    }

    public long bitcaskCompactMinBytes() {
        return bitcaskCompactMinBytes;
    }

    public double bitcaskCompactDeadRatio() {
        return bitcaskCompactDeadRatio;
    }
}
