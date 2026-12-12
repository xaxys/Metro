package com.github.xaxys.metro.psd;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.model.BlockPos;

/**
 * Immutable persisted binding of a {@code [Metro:gate]} sign to a registered {@code MetroPlatform}.
 *
 * <p>Stored cleanly in {@code MetroStorage} metadata under key
 * {@code gate:<worldId>:<x>:<y>:<z>} with value {@code <gateId>|<platformId>} so both SQLite and
 * Bitcask backends persist and migrate it atomically without schema changes.</p>
 */
public final class GateRecord {

    public static final String META_PREFIX = "gate:";

    private final UUID id;
    private final UUID platformId;
    private final BlockPos signPos;

    public GateRecord(UUID id, UUID platformId, BlockPos signPos) {
        this.id = Objects.requireNonNull(id, "id");
        this.platformId = Objects.requireNonNull(platformId, "platformId");
        this.signPos = Objects.requireNonNull(signPos, "signPos");
    }

    public UUID id() {
        return id;
    }

    public UUID platformId() {
        return platformId;
    }

    public BlockPos signPos() {
        return signPos;
    }

    public String toMetaKey() {
        return metaKeyFor(signPos);
    }

    public String toMetaValue() {
        return String.format(Locale.ROOT, "%1$s|%2$s", id.toString(), platformId.toString());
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
     * {@code null} if the entry is not a valid gate record.
     */
    public static GateRecord fromMeta(String key, String value) {
        if (key == null || value == null || !key.startsWith(META_PREFIX)) {
            return null;
        }
        BlockPos pos = parsePosSuffix(key.substring(META_PREFIX.length()));
        if (pos == null) {
            return null;
        }
        int sep = value.indexOf('|');
        if (sep <= 0 || sep >= value.length() - 1) {
            return null;
        }
        try {
            UUID gateId = UUID.fromString(value.substring(0, sep));
            UUID platId = UUID.fromString(value.substring(sep + 1));
            return new GateRecord(gateId, platId, pos);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static BlockPos parsePosSuffix(String suffix) {
        if (suffix == null || suffix.isEmpty()) {
            return null;
        }
        String[] parts = suffix.split(":");
        if (parts.length != 4) {
            return null;
        }
        try {
            UUID worldId = UUID.fromString(parts[0]);
            int x = Integer.parseInt(parts[1]);
            int y = Integer.parseInt(parts[2]);
            int z = Integer.parseInt(parts[3]);
            return new BlockPos(worldId, x, y, z);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GateRecord)) {
            return false;
        }
        GateRecord other = (GateRecord) o;
        return id.equals(other.id)
                && platformId.equals(other.platformId)
                && signPos.equals(other.signPos);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, platformId, signPos);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "GateRecord{id=%1$s, platformId=%2$s, signPos=%3$s}", id, platformId, signPos);
    }
}
