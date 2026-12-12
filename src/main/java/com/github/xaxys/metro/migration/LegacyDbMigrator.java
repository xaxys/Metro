package com.github.xaxys.metro.migration;

import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;

import java.io.IOException;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Atomic migrator for legacy Metro V0/V1 {@code plugins/Metro/db.bin} files (versions v1.1.1 .. v1.4.4).
 *
 * <p>Single entry point for {@code MetroPlugin#onEnable}: {@link #migrateIfNeeded(Path, MetroStorage,
 * MetroConfig, MessageService)}.</p>
 */
public final class LegacyDbMigrator {

    public static final String LEGACY_DB_FILENAME = "db.bin";
    public static final String META_LEGACY_SHA256 = "migration.legacy_v1_sha256";

    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private LegacyDbMigrator() {
    }

    /**
     * Migrates {@code <dataDirectory>/db.bin} into {@code storage} as a single atomic batch if and only if
     * {@code db.bin} exists, {@code migration.enabled} is true, and {@code storage} is completely empty.
     *
     * <p>Creates a SHA-256-verified backup ({@code db.bin.bak-<timestamp>}) before reading, never
     * overwrites existing or newer-schema data, and renames {@code db.bin} to
     * {@code db.bin.migrated-<timestamp>} only after {@link MetroStorage#apply(List)} commits.</p>
     */
    public static MigrationReport migrateIfNeeded(
            Path dataDirectory,
            MetroStorage storage,
            MetroConfig config,
            MessageService messages
    ) {
        return migrateIfNeeded(
                dataDirectory,
                storage,
                config,
                messages,
                Clock.systemDefaultZone(),
                UUID::randomUUID
        );
    }

    static MigrationReport migrateIfNeeded(
            Path dataDirectory,
            MetroStorage storage,
            MetroConfig config,
            MessageService messages,
            Clock clock,
            Supplier<UUID> uuidGenerator
    ) {
        Objects.requireNonNull(dataDirectory, "dataDirectory");
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(messages, "messages");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(uuidGenerator, "uuidGenerator");

        MetroConfig effectiveConfig = config == null ? MetroConfig.defaults() : config;
        Path legacyFile = dataDirectory.resolve(LEGACY_DB_FILENAME);

        if (!Files.exists(legacyFile)) {
            return MigrationReport.noLegacyFile();
        }
        if (!effectiveConfig.migration().enabled()) {
            messages.log(Level.INFO, "migration.disabled");
            return MigrationReport.disabled();
        }
        if (!Files.isRegularFile(legacyFile)) {
            String key = "migration.error.file-not-regular";
            messages.log(Level.SEVERE, "migration.failed", renderError(messages, key, null));
            return MigrationReport.failed(null, null, key);
        }

        StorageSnapshot existing;
        try {
            existing = storage.loadAll();
        } catch (StorageException ex) {
            String key = ex.errorKey() != null ? ex.errorKey() : "migration.error.storage-load-failed";
            messages.log(Level.SEVERE, ex, "migration.failed", renderError(messages, key, ex));
            return MigrationReport.failed(null, null, key);
        }
        if (!existing.isEmpty()) {
            messages.log(Level.INFO, "migration.skipped-non-empty");
            return MigrationReport.skippedStorageNotEmpty();
        }

        try {
            if (Files.size(legacyFile) > LegacyDbReader.MAX_LEGACY_FILE_BYTES) {
                String key = "migration.error.file-too-large";
                messages.log(Level.SEVERE, "migration.failed", renderError(messages, key, null));
                return MigrationReport.failed(null, null, key);
            }
        } catch (IOException ex) {
            String key = "migration.error.backup-failed";
            messages.log(Level.SEVERE, ex, "migration.failed", renderError(messages, key, null));
            return MigrationReport.failed(null, null, key);
        }

        String timestamp = TIMESTAMP_FORMAT.withZone(clock.getZone()).format(clock.instant());
        messages.log(Level.INFO, "migration.started", legacyFile.getFileName().toString());

        LegacyBackupUtil.VerifiedBackup backup;
        try {
            backup = LegacyBackupUtil.createVerifiedBackup(legacyFile, timestamp);
        } catch (IOException | RuntimeException ex) {
            String key = classifyBackupError(ex);
            messages.log(Level.SEVERE, ex, "migration.failed", renderError(messages, key, null));
            return MigrationReport.failed(null, null, key);
        }
        messages.log(
                Level.INFO,
                "migration.backup-created",
                backup.getBackupPath().getFileName().toString(),
                backup.getSha256Hex()
        );

        LegacyDatabase legacyDb;
        try {
            legacyDb = LegacyDbReader.read(backup.getBackupPath());
        } catch (IOException ex) {
            String key = classifyReadError(ex);
            messages.log(Level.SEVERE, ex, "migration.failed", renderError(messages, key, null));
            return MigrationReport.failed(backup.getBackupPath(), backup.getSha256Hex(), key);
        }

        LegacyConverter converter = new LegacyConverter(
                effectiveConfig.cart().minSpeed(),
                effectiveConfig.cart().maxSpeed(),
                uuidGenerator
        );
        LegacyConverter.ConvertedData converted = converter.convert(legacyDb);

        for (LegacyConverter.SpeedAdjustment adj : converted.speedAdjustments()) {
            messages.log(
                    Level.INFO,
                    "migration.speed-adjusted",
                    adj.lineName(),
                    adj.originalValue(),
                    Double.valueOf(adj.adjustedValue())
            );
        }
        for (MigrationReport.EntryNote note : converted.notes()) {
            if (note.isSkipped()) {
                messages.log(
                        Level.WARNING,
                        "migration.entry-skipped",
                        note.entryLabel(),
                        messages.formatDefault(note.reasonKey())
                );
            }
        }
        if (converted.orphanedPositionEntries() > 0) {
            messages.log(
                    Level.WARNING,
                    "migration.orphan-positions",
                    Integer.valueOf(converted.orphanedPositionEntries())
            );
        }

        List<StorageOp> batch = buildAtomicBatch(converted, backup.getSha256Hex());
        try {
            storage.apply(batch);
        } catch (StorageException ex) {
            String key = ex.errorKey() != null ? ex.errorKey() : "migration.error.storage-apply-failed";
            messages.log(Level.SEVERE, ex, "migration.failed", renderError(messages, key, ex));
            return MigrationReport.failed(backup.getBackupPath(), backup.getSha256Hex(), key);
        }

        Path renamedPath = null;
        try {
            renamedPath = LegacyBackupUtil.renameToMigrated(legacyFile, timestamp);
            messages.log(
                    Level.INFO,
                    "migration.renamed",
                    legacyFile.getFileName().toString(),
                    renamedPath.getFileName().toString()
            );
        } catch (IOException | RuntimeException ex) {
            messages.log(
                    Level.WARNING,
                    ex,
                    "migration.rename-failed",
                    legacyFile.getFileName().toString(),
                    ex.getClass().getSimpleName()
            );
        }

        messages.log(
                Level.INFO,
                "migration.completed",
                Integer.valueOf(converted.lines().size()),
                Integer.valueOf(converted.stations().size()),
                Integer.valueOf(converted.skippedEntries())
        );
        messages.log(Level.INFO, "migration.routers-note");

        return new MigrationReport(
                MigrationReport.Status.MIGRATED,
                converted.lines().size(),
                converted.stations().size(),
                converted.platforms().size(),
                converted.skippedEntries(),
                converted.orphanedPositionEntries(),
                backup.getBackupPath(),
                backup.getSha256Hex(),
                renamedPath,
                null,
                converted.notes()
        );
    }

    private static List<StorageOp> buildAtomicBatch(
            LegacyConverter.ConvertedData converted,
            String backupSha256
    ) {
        int total = converted.lines().size()
                + converted.stations().size()
                + converted.platforms().size()
                + 1;
        List<StorageOp> ops = new ArrayList<>(total);
        for (MetroLine line : converted.lines()) {
            ops.add(StorageOp.putLine(line));
        }
        for (MetroStation station : converted.stations()) {
            ops.add(StorageOp.putStation(station));
        }
        for (MetroPlatform platform : converted.platforms()) {
            ops.add(StorageOp.putPlatform(platform));
        }
        ops.add(StorageOp.putMeta(META_LEGACY_SHA256, backupSha256));
        return ops;
    }

    private static String classifyBackupError(Throwable ex) {
        String msg = ex.getMessage();
        if (msg != null && msg.startsWith("migration.error.")) {
            return msg;
        }
        return "migration.error.backup-failed";
    }

    private static String classifyReadError(IOException ex) {
        String msg = ex.getMessage();
        if (ex instanceof InvalidClassException) {
            if (msg != null && msg.contains("migration.error.disallowed-proxy")) {
                return "migration.error.disallowed-proxy";
            }
            if (msg != null && msg.contains("migration.error.corrupt-stream")) {
                return "migration.error.corrupt-stream";
            }
            return "migration.error.disallowed-class";
        }
        if (ex instanceof InvalidObjectException) {
            if (msg != null && msg.contains("migration.error.unexpected-root")) {
                return "migration.error.unexpected-root";
            }
            return "migration.error.corrupt-stream";
        }
        if (msg != null && msg.startsWith("migration.error.")) {
            return msg;
        }
        return "migration.error.corrupt-stream";
    }

    private static String renderError(MessageService messages, String errorKey, StorageException storageEx) {
        if (storageEx != null && storageEx.errorKey() != null && messages.has(storageEx.errorKey())) {
            return messages.formatDefault(storageEx.errorKey(), storageEx.args());
        }
        if (messages.has(errorKey)) {
            return messages.formatDefault(errorKey);
        }
        return errorKey;
    }
}
