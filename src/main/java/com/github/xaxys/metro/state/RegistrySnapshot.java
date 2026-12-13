package com.github.xaxys.metro.state;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.NameRules;

/**
 * Thread-safe read-only view published by {@link MetroRegistry} for async readers
 * (PlaceholderAPI placeholders and WorldEdit/FAWE extent lookups, spec 3 &amp; 7).
 * <p>
 * Registry counters and tracked packed positions are published atomically via a single volatile
 * immutable snapshot; active trips and cart counters live in concurrent structures updated by
 * {@code CartService}.
 */
public final class RegistrySnapshot {

    /**
     * Immutable thread-safe summary of a single line published in {@link RegistrySnapshot}.
     */
    public static final class LineSnapshot {
        private final String name;
        private final LineMode mode;
        private final double speed;
        private final int stationCount;

        public LineSnapshot(String name, LineMode mode, double speed, int stationCount) {
            this.name = Objects.requireNonNull(name, "name");
            this.mode = Objects.requireNonNull(mode, "mode");
            this.speed = speed;
            this.stationCount = stationCount;
        }

        public String name() {
            return name;
        }

        public LineMode mode() {
            return mode;
        }

        public double speed() {
            return speed;
        }

        public int stationCount() {
            return stationCount;
        }
    }

    static final class Counters {
        static final Counters EMPTY = new Counters(
                0,
                0,
                0,
                0,
                Collections.<String, LineSnapshot>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap());

        final int linesCount;
        final int stationsCount;
        final int platformsCount;
        final int routersCount;
        final Map<String, LineSnapshot> linesByKey;
        final Map<UUID, Set<Long>> packedPositionsByWorld;
        final Map<UUID, Set<Long>> packedSignPositionsByWorld;
        final Map<UUID, Set<Long>> packedSupportPositionsByWorld;

        Counters(
                int linesCount,
                int stationsCount,
                int platformsCount,
                int routersCount,
                Map<String, LineSnapshot> linesByKey,
                Map<UUID, Set<Long>> packedPositionsByWorld,
                Map<UUID, Set<Long>> packedSignPositionsByWorld,
                Map<UUID, Set<Long>> packedSupportPositionsByWorld) {
            this.linesCount = linesCount;
            this.stationsCount = stationsCount;
            this.platformsCount = platformsCount;
            this.routersCount = routersCount;
            this.linesByKey = linesByKey;
            this.packedPositionsByWorld = packedPositionsByWorld;
            this.packedSignPositionsByWorld = packedSignPositionsByWorld;
            this.packedSupportPositionsByWorld = packedSupportPositionsByWorld;
        }
    }

    private static final class ExternalPositions {
        static final ExternalPositions EMPTY = new ExternalPositions(
                Collections.<UUID, Set<Long>>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap());

        final Map<UUID, Set<Long>> packedSignPositionsByWorld;
        final Map<UUID, Set<Long>> packedSupportPositionsByWorld;

        ExternalPositions(
                Map<UUID, Set<Long>> packedSignPositionsByWorld,
                Map<UUID, Set<Long>> packedSupportPositionsByWorld) {
            this.packedSignPositionsByWorld = packedSignPositionsByWorld;
            this.packedSupportPositionsByWorld = packedSupportPositionsByWorld;
        }
    }

    private final ConcurrentHashMap<UUID, TripSnapshot> tripsByPlayer = new ConcurrentHashMap<UUID, TripSnapshot>();
    private final AtomicInteger activeCartCount = new AtomicInteger(0);
    private volatile Counters counters = Counters.EMPTY;
    private volatile ExternalPositions externalPositions = ExternalPositions.EMPTY;

    RegistrySnapshot() {
    }

    void publish(Counters newCounters) {
        this.counters = Objects.requireNonNull(newCounters, "newCounters");
    }

    /**
     * Atomically publishes externally managed sign and support positions (such as Phase-2 PSD
     * {@code [Metro:gate]} and {@code [Metro:signal]} signs and their wall/ceiling support blocks)
     * so async WorldEdit/FAWE extents track and protect them in O(1).
     */
    public void publishExternalPositions(
            Map<UUID, Set<Long>> signPositionsByWorld,
            Map<UUID, Set<Long>> supportPositionsByWorld) {
        this.externalPositions = new ExternalPositions(
                freezePackedCopy(signPositionsByWorld),
                freezePackedCopy(supportPositionsByWorld));
    }

    public TripSnapshot trip(UUID playerId) {
        return playerId == null ? null : tripsByPlayer.get(playerId);
    }

    public boolean isInMetro(UUID playerId) {
        return playerId != null && tripsByPlayer.containsKey(playerId);
    }

    public void putTrip(UUID playerId, TripSnapshot trip) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(trip, "trip");
        tripsByPlayer.put(playerId, trip);
    }

    public TripSnapshot removeTrip(UUID playerId) {
        return playerId == null ? null : tripsByPlayer.remove(playerId);
    }

    public void clearTrips() {
        tripsByPlayer.clear();
    }

    public int activeTripCount() {
        return tripsByPlayer.size();
    }

    public int activeCartCount() {
        return activeCartCount.get();
    }

    public void setActiveCartCount(int count) {
        activeCartCount.set(Math.max(0, count));
    }

    public int incrementActiveCarts() {
        return activeCartCount.incrementAndGet();
    }

    public int decrementActiveCarts() {
        int current;
        int next;
        do {
            current = activeCartCount.get();
            next = current > 0 ? current - 1 : 0;
        } while (!activeCartCount.compareAndSet(current, next));
        return next;
    }

    public int linesCount() {
        return counters.linesCount;
    }

    public int stationsCount() {
        return counters.stationsCount;
    }

    public int platformsCount() {
        return counters.platformsCount;
    }

    public int routersCount() {
        return counters.routersCount;
    }

    /**
     * Returns an immutable summary of the named line (case-insensitive), or {@code null} if no
     * such line exists.
     */
    public LineSnapshot line(String lineName) {
        if (lineName == null || lineName.isEmpty()) {
            return null;
        }
        return counters.linesByKey.get(NameRules.lineKey(lineName));
    }

    /**
     * Returns the number of stations on the named line (case-insensitive), or {@code -1} if no
     * such line exists.
     */
    public int stationCountForLine(String lineName) {
        LineSnapshot line = line(lineName);
        return line == null ? -1 : line.stationCount();
    }

    /**
     * Returns the configured speed of the named line (case-insensitive), or {@code null} if no
     * such line exists.
     */
    public Double lineSpeed(String lineName) {
        LineSnapshot line = line(lineName);
        return line == null ? null : Double.valueOf(line.speed());
    }

    /**
     * Returns the operating mode of the named line (case-insensitive), or {@code null} if no
     * such line exists.
     */
    public LineMode lineMode(String lineName) {
        LineSnapshot line = line(lineName);
        return line == null ? null : line.mode();
    }

    /**
     * Thread-safe O(1) lookup of whether {@code (worldId, x, y, z)} is a tracked Metro position
     * (platform sign, platform rail, router sign, PSD sign, or sign support block).
     */
    public boolean isTrackedPosition(UUID worldId, int x, int y, int z) {
        return isTrackedPackedPosition(worldId, BlockPos.pack(x, y, z));
    }

    /**
     * Thread-safe O(1) lookup using {@link BlockPos#pack(int, int, int)}.
     */
    public boolean isTrackedPackedPosition(UUID worldId, long packedPos) {
        if (worldId == null) {
            return false;
        }
        Long boxed = Long.valueOf(packedPos);
        Counters c = counters;
        if (containsPacked(c.packedPositionsByWorld, worldId, boxed)
                || containsPacked(c.packedSupportPositionsByWorld, worldId, boxed)) {
            return true;
        }
        ExternalPositions ext = externalPositions;
        return containsPacked(ext.packedSignPositionsByWorld, worldId, boxed)
                || containsPacked(ext.packedSupportPositionsByWorld, worldId, boxed);
    }

    /**
     * Thread-safe O(1) lookup of whether {@code (worldId, x, y, z)} is a tracked Metro or PSD sign
     * position (excluding rail blocks and support blocks).
     */
    public boolean isTrackedSignPosition(UUID worldId, int x, int y, int z) {
        return isTrackedPackedSignPosition(worldId, BlockPos.pack(x, y, z));
    }

    /**
     * Thread-safe O(1) sign-position lookup using {@link BlockPos#pack(int, int, int)}.
     */
    public boolean isTrackedPackedSignPosition(UUID worldId, long packedPos) {
        if (worldId == null) {
            return false;
        }
        Long boxed = Long.valueOf(packedPos);
        return containsPacked(counters.packedSignPositionsByWorld, worldId, boxed)
                || containsPacked(externalPositions.packedSignPositionsByWorld, worldId, boxed);
    }

    /**
     * Thread-safe O(1) lookup of whether {@code (worldId, x, y, z)} is a tracked wall/ceiling sign
     * support block for a Metro or PSD sign.
     */
    public boolean isTrackedSupportPosition(UUID worldId, int x, int y, int z) {
        return isTrackedPackedSupportPosition(worldId, BlockPos.pack(x, y, z));
    }

    /**
     * Thread-safe O(1) support-block lookup using {@link BlockPos#pack(int, int, int)}.
     */
    public boolean isTrackedPackedSupportPosition(UUID worldId, long packedPos) {
        if (worldId == null) {
            return false;
        }
        Long boxed = Long.valueOf(packedPos);
        return containsPacked(counters.packedSupportPositionsByWorld, worldId, boxed)
                || containsPacked(externalPositions.packedSupportPositionsByWorld, worldId, boxed);
    }

    /**
     * Thread-safe O(1) lookup of whether {@code (worldId, x, y, z)} should be blocked in WorldEdit
     * protect mode (Metro signs, PSD signs, and wall/ceiling sign support blocks).
     */
    public boolean isTrackedProtectedPosition(UUID worldId, int x, int y, int z) {
        return isTrackedPackedProtectedPosition(worldId, BlockPos.pack(x, y, z));
    }

    /**
     * Thread-safe O(1) WorldEdit-protected lookup using {@link BlockPos#pack(int, int, int)}.
     */
    public boolean isTrackedPackedProtectedPosition(UUID worldId, long packedPos) {
        if (worldId == null) {
            return false;
        }
        Long boxed = Long.valueOf(packedPos);
        Counters c = counters;
        if (containsPacked(c.packedSignPositionsByWorld, worldId, boxed)
                || containsPacked(c.packedSupportPositionsByWorld, worldId, boxed)) {
            return true;
        }
        ExternalPositions ext = externalPositions;
        return containsPacked(ext.packedSignPositionsByWorld, worldId, boxed)
                || containsPacked(ext.packedSupportPositionsByWorld, worldId, boxed);
    }

    private static boolean containsPacked(Map<UUID, Set<Long>> byWorld, UUID worldId, Long packed) {
        if (byWorld == null || byWorld.isEmpty()) {
            return false;
        }
        Set<Long> positions = byWorld.get(worldId);
        return positions != null && positions.contains(packed);
    }

    private static Map<UUID, Set<Long>> freezePackedCopy(Map<UUID, Set<Long>> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<UUID, Set<Long>> frozen = new HashMap<UUID, Set<Long>>(source.size());
        for (Map.Entry<UUID, Set<Long>> entry : source.entrySet()) {
            UUID worldId = entry.getKey();
            Set<Long> vals = entry.getValue();
            if (worldId != null && vals != null && !vals.isEmpty()) {
                frozen.put(worldId, Collections.unmodifiableSet(new HashSet<Long>(vals)));
            }
        }
        return frozen.isEmpty() ? Collections.<UUID, Set<Long>>emptyMap() : Collections.unmodifiableMap(frozen);
    }
}
