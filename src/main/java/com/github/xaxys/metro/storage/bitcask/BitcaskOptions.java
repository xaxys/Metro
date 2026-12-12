package com.github.xaxys.metro.storage.bitcask;

/**
 * Configuration options for {@link BitcaskStore}.
 */
public final class BitcaskOptions {

    public static final long DEFAULT_COMPACT_MIN_BYTES = 256L * 1024L;
    public static final double DEFAULT_COMPACT_DEAD_RATIO = 0.50d;

    private final long compactMinBytes;
    private final double compactDeadRatio;
    private final boolean autoCompact;

    public BitcaskOptions(long compactMinBytes, double compactDeadRatio, boolean autoCompact) {
        if (compactMinBytes < 0L) {
            throw new IllegalArgumentException("storage.error.invalid-option");
        }
        if (Double.isNaN(compactDeadRatio) || compactDeadRatio <= 0.0d || compactDeadRatio >= 1.0d) {
            throw new IllegalArgumentException("storage.error.invalid-option");
        }
        this.compactMinBytes = compactMinBytes;
        this.compactDeadRatio = compactDeadRatio;
        this.autoCompact = autoCompact;
    }

    public static BitcaskOptions defaults() {
        return new BitcaskOptions(DEFAULT_COMPACT_MIN_BYTES, DEFAULT_COMPACT_DEAD_RATIO, true);
    }

    public long compactMinBytes() {
        return compactMinBytes;
    }

    public double compactDeadRatio() {
        return compactDeadRatio;
    }

    public boolean autoCompact() {
        return autoCompact;
    }
}
