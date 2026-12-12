package com.github.xaxys.metro.migration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable summary of a legacy {@code plugins/Metro/db.bin} migration attempt.
 */
public final class MigrationReport {

    public enum Status {
        /** Legacy {@code db.bin} does not exist; nothing to do. */
        NO_LEGACY_FILE,
        /** Automatic legacy migration is disabled in {@code config.yml}. */
        DISABLED,
        /** Storage already contains data; legacy file was left untouched. */
        SKIPPED_STORAGE_NOT_EMPTY,
        /** Legacy data was backed up, converted, committed atomically, and renamed. */
        MIGRATED,
        /** Migration aborted due to an error; storage was not modified and {@code db.bin} was not renamed. */
        FAILED
    }

    /**
     * One skipped or adjusted legacy entry recorded during conversion.
     */
    public static final class EntryNote {

        private final String entryLabel;
        private final String reasonKey;
        private final boolean skipped;

        public EntryNote(String entryLabel, String reasonKey, boolean skipped) {
            this.entryLabel = Objects.requireNonNull(entryLabel, "entryLabel");
            this.reasonKey = Objects.requireNonNull(reasonKey, "reasonKey");
            this.skipped = skipped;
        }

        public String entryLabel() {
            return entryLabel;
        }

        public String reasonKey() {
            return reasonKey;
        }

        public boolean isSkipped() {
            return skipped;
        }
    }

    private final Status status;
    private final int migratedLines;
    private final int migratedStations;
    private final int migratedPlatforms;
    private final int skippedEntries;
    private final int orphanedPositionEntries;
    private final Path backupPath;
    private final String backupSha256;
    private final Path renamedLegacyPath;
    private final String errorKey;
    private final List<EntryNote> notes;

    MigrationReport(
            Status status,
            int migratedLines,
            int migratedStations,
            int migratedPlatforms,
            int skippedEntries,
            int orphanedPositionEntries,
            Path backupPath,
            String backupSha256,
            Path renamedLegacyPath,
            String errorKey,
            List<EntryNote> notes
    ) {
        this.status = Objects.requireNonNull(status, "status");
        this.migratedLines = migratedLines;
        this.migratedStations = migratedStations;
        this.migratedPlatforms = migratedPlatforms;
        this.skippedEntries = skippedEntries;
        this.orphanedPositionEntries = orphanedPositionEntries;
        this.backupPath = backupPath;
        this.backupSha256 = backupSha256;
        this.renamedLegacyPath = renamedLegacyPath;
        this.errorKey = errorKey;
        this.notes = notes == null
                ? Collections.<EntryNote>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(notes));
    }

    static MigrationReport noLegacyFile() {
        return new MigrationReport(Status.NO_LEGACY_FILE, 0, 0, 0, 0, 0, null, null, null, null, null);
    }

    static MigrationReport disabled() {
        return new MigrationReport(Status.DISABLED, 0, 0, 0, 0, 0, null, null, null, null, null);
    }

    static MigrationReport skippedStorageNotEmpty() {
        return new MigrationReport(Status.SKIPPED_STORAGE_NOT_EMPTY, 0, 0, 0, 0, 0, null, null, null, null, null);
    }

    static MigrationReport failed(Path backupPath, String backupSha256, String errorKey) {
        return new MigrationReport(
                Status.FAILED,
                0,
                0,
                0,
                0,
                0,
                backupPath,
                backupSha256,
                null,
                errorKey,
                null
        );
    }

    public Status status() {
        return status;
    }

    public boolean migrated() {
        return status == Status.MIGRATED;
    }

    public int migratedLines() {
        return migratedLines;
    }

    public int migratedStations() {
        return migratedStations;
    }

    public int migratedPlatforms() {
        return migratedPlatforms;
    }

    public int skippedEntries() {
        return skippedEntries;
    }

    public int orphanedPositionEntries() {
        return orphanedPositionEntries;
    }

    public Path backupPath() {
        return backupPath;
    }

    public String backupSha256() {
        return backupSha256;
    }

    public Path renamedLegacyPath() {
        return renamedLegacyPath;
    }

    public String errorKey() {
        return errorKey;
    }

    public List<EntryNote> notes() {
        return notes;
    }
}
