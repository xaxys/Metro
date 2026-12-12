package com.github.xaxys.metro.storage.bitcask;

import java.nio.file.Path;

/**
 * Summary of startup WAL replay and any tail truncation performed by {@link BitcaskStore}.
 */
public final class RecoveryReport {

    public enum Reason {
        NONE,
        TORN_TAIL,
        UNCOMMITTED_TX,
        CORRUPT
    }

    private final int replayedFrames;
    private final int committedTransactions;
    private final long truncatedBytes;
    private final Reason reason;
    private final Path corruptBackupFile;

    public RecoveryReport(
            int replayedFrames,
            int committedTransactions,
            long truncatedBytes,
            Reason reason,
            Path corruptBackupFile) {
        this.replayedFrames = replayedFrames;
        this.committedTransactions = committedTransactions;
        this.truncatedBytes = truncatedBytes;
        this.reason = reason;
        this.corruptBackupFile = corruptBackupFile;
    }

    public int replayedFrames() {
        return replayedFrames;
    }

    public int committedTransactions() {
        return committedTransactions;
    }

    public long truncatedBytes() {
        return truncatedBytes;
    }

    public Reason reason() {
        return reason;
    }

    public Path corruptBackupFile() {
        return corruptBackupFile;
    }

    public boolean wasTruncated() {
        return truncatedBytes > 0L;
    }
}
