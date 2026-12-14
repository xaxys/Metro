package com.github.xaxys.metro.psd;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.model.BlockPos;

/**
 * Immutable persisted registration of a manual / emergency {@code [Metro:door]} screen door
 * toggle sign (allows players on either side of a screen door, including the track side, to open
 * or close the adjacent sliding glass door manually).
 *
 * <p>Stored cleanly in {@code MetroStorage} metadata under key
 * {@code door:<worldId>:<x>:<y>:<z>} with value {@code <doorId>} so both SQLite and Bitcask
 * backends persist and migrate it atomically without schema changes.</p>
 */
public final class DoorRecord {

    public static final String META_PREFIX = "door:";

    private final UUID id;
    private final BlockPos signPos;

    public DoorRecord(UUID id, BlockPos signPos) {
        this.id = Objects.requireNonNull(id, "id");
        this.signPos = Objects.requireNonNull(signPos, "signPos");
    }

    public UUID id() {
        return id;
    }

    public BlockPos signPos() {
        return signPos;
    }

    public String toMetaKey() {
        return metaKeyFor(signPos);
    }

    public String toMetaValue() {
        return id.toString();
    }

    public static String metaKeyFor(BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        return String.format(
                Locale.ROOT,
                "%1$s%2$s:%3$d:%4$d:%5$d",
                META_PREFIX,
                pos.worldId().toString(),
                Integer.valueOf(pos.x()),
                Integer.valueOf(pos.y()),
                Integer.valueOf(pos.z()));
    }

    /**
     * Parses a metadata entry produced by {@link #toMetaKey()} / {@link #toMetaValue()}, or returns
     * {@code null} if the entry is not a valid door record.
     */
    public static DoorRecord fromMeta(String key, String value) {
        if (key == null || value == null || !key.startsWith(META_PREFIX)) {
            return null;
        }
        BlockPos pos = GateRecord.parsePosSuffix(key.substring(META_PREFIX.length()));
        if (pos == null) {
            return null;
        }
        try {
            UUID doorId = UUID.fromString(value.trim());
            return new DoorRecord(doorId, pos);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DoorRecord)) {
            return false;
        }
        DoorRecord other = (DoorRecord) o;
        return id.equals(other.id) && signPos.equals(other.signPos);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, signPos);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "DoorRecord{id=%1$s, signPos=%2$s}", id, signPos);
    }
}
