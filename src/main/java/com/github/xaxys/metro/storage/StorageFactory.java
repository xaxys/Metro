package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.storage.bitcask.BitcaskMetroStorage;
import com.github.xaxys.metro.storage.sqlite.SqliteBootstrap;
import com.github.xaxys.metro.storage.sqlite.SqliteDriverProbe;
import com.github.xaxys.metro.storage.sqlite.SqliteMetroStorage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Selects and opens the active {@link MetroStorage} backend according to {@link StorageConfig},
 * falls back from SQLite to Bitcask WAL when the server-bundled JDBC driver or native library is
 * unavailable, and performs a one-time automatic import when the selected backend is empty and
 * the other backend has data (spec 3).
 */
public final class StorageFactory {

    public static final String AUTO_IMPORT_MARKER_KEY = "storage.auto_imported_from";

    private StorageFactory() {
    }

    public static OpenedStorage open(
            Path dataDirectory,
            StorageConfig config,
            StorageLogger logger) throws StorageException {
        return open(dataDirectory, config, SqliteDriverProbe.DEFAULT, logger);
    }

    public static OpenedStorage open(
            Path dataDirectory,
            StorageConfig config,
            SqliteDriverProbe driverProbe,
            StorageLogger logger) throws StorageException {
        return open(
                dataDirectory,
                config,
                driverProbe,
                new SqliteBackendOpener() {
                    @Override
                    public MetroStorage open(
                            Path sqliteFile,
                            StorageConfig cfg,
                            SqliteDriverProbe probe,
                            StorageLogger log) throws StorageException {
                        return SqliteMetroStorage.open(
                                sqliteFile,
                                cfg.sqliteSynchronous(),
                                cfg.sqliteBusyTimeoutMs(),
                                probe,
                                log);
                    }
                },
                logger);
    }

    static OpenedStorage open(
            Path dataDirectory,
            StorageConfig config,
            SqliteDriverProbe driverProbe,
            SqliteBackendOpener sqliteOpener,
            StorageLogger logger) throws StorageException {
        Objects.requireNonNull(dataDirectory, "dataDirectory");
        StorageConfig effectiveConfig = config == null ? StorageConfig.defaults() : config;
        SqliteDriverProbe effectiveProbe = driverProbe == null ? SqliteDriverProbe.DEFAULT : driverProbe;
        StorageLogger effectiveLogger = logger == null ? StorageLogger.NOOP : logger;

        Path sqliteFile = dataDirectory.resolve(effectiveConfig.sqliteFile());
        Path bitcaskFile = dataDirectory.resolve(effectiveConfig.bitcaskFile());

        MetroStorage storage;
        StorageConfig.Backend activeBackend;
        boolean fellBackToBitcask = false;

        if (effectiveConfig.backend() == StorageConfig.Backend.SQLITE) {
            storage = tryOpenSqliteOrNull(sqliteFile, effectiveConfig, effectiveProbe, sqliteOpener, effectiveLogger);
            if (storage != null) {
                activeBackend = StorageConfig.Backend.SQLITE;
            } else {
                storage = BitcaskMetroStorage.open(bitcaskFile, effectiveConfig, effectiveLogger);
                activeBackend = StorageConfig.Backend.BITCASK;
                fellBackToBitcask = true;
            }
        } else {
            storage = BitcaskMetroStorage.open(bitcaskFile, effectiveConfig, effectiveLogger);
            activeBackend = StorageConfig.Backend.BITCASK;
        }

        try {
            StorageSnapshot snapshot = storage.loadAll();
            String importedFrom = null;
            if (snapshot.isEmpty()) {
                importedFrom = tryAutoImport(
                        storage,
                        activeBackend,
                        sqliteFile,
                        bitcaskFile,
                        effectiveConfig,
                        effectiveProbe,
                        sqliteOpener,
                        effectiveLogger);
                if (importedFrom != null) {
                    snapshot = storage.loadAll();
                }
            }
            effectiveLogger.info(
                    "storage.loaded",
                    storage.backendName(),
                    Integer.valueOf(snapshot.lines().size()),
                    Integer.valueOf(snapshot.stations().size()),
                    Integer.valueOf(snapshot.platforms().size()),
                    Integer.valueOf(snapshot.routers().size()));
            return new OpenedStorage(storage, snapshot, activeBackend, fellBackToBitcask, importedFrom);
        } catch (StorageException | RuntimeException e) {
            closeQuietly(storage);
            throw e;
        }
    }

    private static MetroStorage tryOpenSqliteOrNull(
            Path sqliteFile,
            StorageConfig config,
            SqliteDriverProbe probe,
            SqliteBackendOpener sqliteOpener,
            StorageLogger logger) throws StorageException {
        if (!probe.isAvailable()) {
            logger.warn("storage.sqlite-fallback", "storage.error.sqlite-driver-missing");
            return null;
        }
        try {
            return sqliteOpener.open(sqliteFile, config, probe, logger);
        } catch (LinkageError e) {
            logger.warn(e, "storage.sqlite-fallback", e.getClass().getSimpleName());
            return null;
        } catch (StorageException e) {
            if (isSqliteDriverOrNativeFailure(e)) {
                logger.warn(e, "storage.sqlite-fallback", e.errorKey());
                return null;
            }
            throw e;
        }
    }

    private static boolean isSqliteDriverOrNativeFailure(StorageException e) {
        String key = e.errorKey();
        if ("storage.error.sqlite-driver-missing".equals(key)
                || "storage.error.sqlite-driver-init".equals(key)) {
            return true;
        }
        if ("storage.error.schema-newer".equals(key)
                || "storage.error.schema-corrupt".equals(key)) {
            return false;
        }
        return SqliteBootstrap.isDriverOrNativeLoadFailure(e.getCause());
    }

    private static String tryAutoImport(
            MetroStorage target,
            StorageConfig.Backend activeBackend,
            Path sqliteFile,
            Path bitcaskFile,
            StorageConfig config,
            SqliteDriverProbe probe,
            SqliteBackendOpener sqliteOpener,
            StorageLogger logger) throws StorageException {
        if (activeBackend == StorageConfig.Backend.SQLITE) {
            if (!Files.exists(bitcaskFile)) {
                return null;
            }
            return importFromOther(
                    target,
                    BitcaskMetroStorage.BACKEND_NAME,
                    new StorageOpener() {
                        @Override
                        public MetroStorage open() throws StorageException {
                            return BitcaskMetroStorage.open(bitcaskFile, config, StorageLogger.NOOP);
                        }
                    },
                    logger);
        }
        if (!Files.exists(sqliteFile) || !probe.isAvailable()) {
            return null;
        }
        return importFromOther(
                target,
                SqliteMetroStorage.BACKEND_NAME,
                new StorageOpener() {
                    @Override
                    public MetroStorage open() throws StorageException {
                        return sqliteOpener.open(sqliteFile, config, probe, StorageLogger.NOOP);
                    }
                },
                logger);
    }

    private static String importFromOther(
            MetroStorage target,
            String sourceName,
            StorageOpener sourceOpener,
            StorageLogger logger) throws StorageException {
        StorageSnapshot sourceSnapshot;
        MetroStorage source = null;
        try {
            source = sourceOpener.open();
            sourceSnapshot = source.loadAll();
        } catch (StorageException e) {
            logger.warn(e, "storage.auto-import-failed", sourceName, e.errorKey());
            return null;
        } catch (LinkageError | RuntimeException e) {
            logger.warn(e, "storage.auto-import-failed", sourceName, e.getClass().getSimpleName());
            return null;
        } finally {
            closeQuietly(source);
        }
        if (!sourceSnapshot.hasDomainData()) {
            return null;
        }
        List<StorageOp> ops = new ArrayList<StorageOp>(StorageOp.fromSnapshot(sourceSnapshot));
        ops.add(StorageOp.putMeta(AUTO_IMPORT_MARKER_KEY, sourceName));
        target.apply(ops);
        logger.info(
                "storage.auto-imported",
                sourceName,
                target.backendName(),
                Integer.valueOf(sourceSnapshot.lines().size()),
                Integer.valueOf(sourceSnapshot.stations().size()));
        return sourceName;
    }

    private static void closeQuietly(MetroStorage storage) {
        if (storage == null) {
            return;
        }
        try {
            storage.close();
        } catch (StorageException e) {
            // ignored
        }
    }

    private interface StorageOpener {
        MetroStorage open() throws StorageException;
    }

    interface SqliteBackendOpener {
        MetroStorage open(
                Path sqliteFile,
                StorageConfig config,
                SqliteDriverProbe probe,
                StorageLogger logger) throws StorageException;
    }

    /** Result of opening storage through {@link StorageFactory}. */
    public static final class OpenedStorage {

        private final MetroStorage storage;
        private final StorageSnapshot initialSnapshot;
        private final StorageConfig.Backend activeBackend;
        private final boolean fellBackToBitcask;
        private final String importedFrom;

        OpenedStorage(
                MetroStorage storage,
                StorageSnapshot initialSnapshot,
                StorageConfig.Backend activeBackend,
                boolean fellBackToBitcask,
                String importedFrom) {
            this.storage = storage;
            this.initialSnapshot = initialSnapshot;
            this.activeBackend = activeBackend;
            this.fellBackToBitcask = fellBackToBitcask;
            this.importedFrom = importedFrom;
        }

        public MetroStorage storage() {
            return storage;
        }

        public StorageSnapshot initialSnapshot() {
            return initialSnapshot;
        }

        public StorageConfig.Backend activeBackend() {
            return activeBackend;
        }

        public boolean fellBackToBitcask() {
            return fellBackToBitcask;
        }

        public String importedFrom() {
            return importedFrom;
        }

        public boolean wasAutoImported() {
            return importedFrom != null;
        }
    }
}
