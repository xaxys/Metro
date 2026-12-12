package com.github.xaxys.metro.state;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.github.xaxys.metro.model.BlockPos;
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

    static final class Counters {
        static final Counters EMPTY = new Counters(
                0,
                0,
                0,
                0,
                Collections.<String, Integer>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap());

        final int linesCount;
        final int stationsCount;
        final int platformsCount;
        final int routersCount;
        final Map<String, Integer> stationCountByLineKey;
        final Map<UUID, Set<Long>> packedPositionsByWorld;

        Counters(
                int linesCount,
                int stationsCount,
                int platformsCount,
                int routersCount,
                Map<String, Integer> stationCountByLineKey,
                Map<UUID, Set<Long>> packedPositionsByWorld) {
            this.linesCount = linesCount;
            this.stationsCount = stationsCount;
            this.platformsCount = platformsCount;
            this.routersCount = routersCount;
            this.stationCountByLineKey = stationCountByLineKey;
            this.packedPositionsByWorld = packedPositionsByWorld;
        }
    }

    private final ConcurrentHashMap<UUID, TripSnapshot> tripsByPlayer = new ConcurrentHashMap<UUID, TripSnapshot>();
    private final AtomicInteger activeCartCount = new AtomicInteger(0);
    private volatile Counters counters = Counters.EMPTY;

    RegistrySnapshot() {
    }

    void publish(Counters newCounters) {
        this.counters = Objects.requireNonNull(newCounters, "newCounters");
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
     * Returns the number of stations on the named line (case-insensitive), or {@code -1} if no
     * such line exists.
     */
    public int stationCountForLine(String lineName) {
        if (lineName == null || lineName.isEmpty()) {
            return -1;
        }
        Integer count = counters.stationCountByLineKey.get(NameRules.lineKey(lineName));
        return count == null ? -1 : count.intValue();
    }

    /**
     * Thread-safe O(1) lookup of whether {@code (worldId, x, y, z)} is a tracked Metro position
     * (platform sign, platform rail, or router sign).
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
        Set<Long> positions = counters.packedPositionsByWorld.get(worldId);
        return positions != null && positions.contains(Long.valueOf(packedPos));
    }
}
