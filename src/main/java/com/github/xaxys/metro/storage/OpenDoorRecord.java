package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.model.BlockPos;

import java.util.Objects;

/**
 * Persisted state of a temporarily opened glass screen door block (spec 3, 8) so a server crash
 * while a door is open can still restore the original block on next startup.
 */
public final class OpenDoorRecord {

    private final BlockPos pos;
    private final String blockData;
    private final long openedAt;

    public OpenDoorRecord(BlockPos pos, String blockData, long openedAt) {
        this.pos = Objects.requireNonNull(pos, "pos");
        this.blockData = Objects.requireNonNull(blockData, "blockData");
        if (blockData.isEmpty()) {
            throw new IllegalArgumentException("storage.error.empty-block-data");
        }
        this.openedAt = openedAt;
    }

    public BlockPos pos() {
        return pos;
    }

    public String blockData() {
        return blockData;
    }

    public long openedAt() {
        return openedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof OpenDoorRecord)) {
            return false;
        }
        OpenDoorRecord other = (OpenDoorRecord) o;
        return openedAt == other.openedAt
                && pos.equals(other.pos)
                && blockData.equals(other.blockData);
    }

    @Override
    public int hashCode() {
        return Objects.hash(pos, blockData, openedAt);
    }

    @Override
    public String toString() {
        return String.format("OpenDoorRecord{pos=%s, blockData=%s, openedAt=%d}", pos, blockData, openedAt);
    }
}
