package com.github.xaxys.metro.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable block position in a world, identified by the world UUID.
 * <p>
 * Pure value class: {@link #equals(Object)} and {@link #hashCode()} never touch Bukkit,
 * the hash is precomputed so it can be used as a hot-path map key.
 */
public final class BlockPos {

    private static final int XZ_BITS = 26;
    private static final int Y_BITS = 12;
    private static final long XZ_MASK = (1L << XZ_BITS) - 1L;
    private static final long Y_MASK = (1L << Y_BITS) - 1L;
    private static final int Z_SHIFT = Y_BITS;
    private static final int X_SHIFT = Y_BITS + XZ_BITS;

    private final UUID worldId;
    private final int x;
    private final int y;
    private final int z;
    private final int hash;

    public BlockPos(UUID worldId, int x, int y, int z) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
        this.x = x;
        this.y = y;
        this.z = z;
        int h = worldId.hashCode();
        h = 31 * h + x;
        h = 31 * h + y;
        h = 31 * h + z;
        this.hash = h;
    }

    public UUID worldId() {
        return worldId;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    public int chunkX() {
        return x >> 4;
    }

    public int chunkZ() {
        return z >> 4;
    }

    /**
     * Chunk key of this position (same layout as {@link #chunkKey(int, int)}).
     */
    public long chunkKey() {
        return chunkKey(chunkX(), chunkZ());
    }

    /**
     * Packs chunk coordinates into one long: high 32 bits chunk X, low 32 bits chunk Z.
     */
    public static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /**
     * Packs the coordinates (not the world) into one long: 26 bits X, 26 bits Z, 12 bits Y.
     * Unique for |x|,|z| &lt; 2^25 and -2048 &lt;= y &lt; 2048.
     */
    public long packed() {
        return pack(x, y, z);
    }

    public static long pack(int x, int y, int z) {
        return ((x & XZ_MASK) << X_SHIFT) | ((z & XZ_MASK) << Z_SHIFT) | (y & Y_MASK);
    }

    public static BlockPos unpack(UUID worldId, long packed) {
        int x = (int) (packed >> X_SHIFT);
        int z = (int) (packed << (64 - X_SHIFT) >> (64 - XZ_BITS));
        int y = (int) (packed << (64 - Y_BITS) >> (64 - Y_BITS));
        return new BlockPos(worldId, x, y, z);
    }

    public BlockPos offset(int dx, int dy, int dz) {
        if (dx == 0 && dy == 0 && dz == 0) {
            return this;
        }
        return new BlockPos(worldId, x + dx, y + dy, z + dz);
    }

    public BlockPos up(int n) {
        return offset(0, n, 0);
    }

    public BlockPos down(int n) {
        return offset(0, -n, 0);
    }

    public BlockPos down() {
        return down(1);
    }

    public BlockPos relative(Direction direction) {
        return offset(direction.dx(), direction.dy(), direction.dz());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof BlockPos)) {
            return false;
        }
        BlockPos other = (BlockPos) o;
        return hash == other.hash
                && x == other.x
                && y == other.y
                && z == other.z
                && worldId.equals(other.worldId);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return String.format("BlockPos{world=%s, x=%d, y=%d, z=%d}", worldId, x, y, z);
    }
}
