package com.github.xaxys.metro.state;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.ErrorCode;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;

/**
 * Authoritative in-memory model and spatial/lookup indexes of Metro (spec 3).
 * <p>
 * Main-thread only for reads/commits. Async readers (PlaceholderAPI, WorldEdit/FAWE) use
 * {@link #asyncSnapshot()}, which is updated atomically on every {@link #commit(MutationResult)}
 * and {@link #replaceAll(Collection, Collection, Collection, Collection)}.
 * <p>
 * All {@code plan*} mutation helpers are pure: they compute the full cascading effect of an
 * operation without mutating {@code this}, returning a {@link MutationResult} containing the
 * resulting {@link MetroRegistry} state, an outcome value, and a {@link RegistryDelta} for
 * atomic storage persistence and sign updates.
 */
public final class MetroRegistry {

    private static final Comparator<MetroLine> LINE_BY_NAME_COMPARATOR = new Comparator<MetroLine>() {
        @Override
        public int compare(MetroLine a, MetroLine b) {
            int cmp = a.name().compareToIgnoreCase(b.name());
            return cmp != 0 ? cmp : a.name().compareTo(b.name());
        }
    };

    private static final Comparator<MetroStation> STATION_BY_INDEX_COMPARATOR = new Comparator<MetroStation>() {
        @Override
        public int compare(MetroStation a, MetroStation b) {
            return Integer.compare(a.index(), b.index());
        }
    };

    private static final Comparator<MetroPlatform> PLATFORM_BY_TAG_COMPARATOR = new Comparator<MetroPlatform>() {
        @Override
        public int compare(MetroPlatform a, MetroPlatform b) {
            return Integer.compare(a.tagNumber(), b.tagNumber());
        }
    };

    private static final Comparator<MetroRouter> ROUTER_BY_TAG_COMPARATOR = new Comparator<MetroRouter>() {
        @Override
        public int compare(MetroRouter a, MetroRouter b) {
            return Integer.compare(a.tagNumber(), b.tagNumber());
        }
    };

    private State state;
    private final RegistrySnapshot asyncSnapshot;
    private long topologyVersion;

    public MetroRegistry() {
        this.state = State.EMPTY;
        this.asyncSnapshot = new RegistrySnapshot();
        publishAsyncSnapshot();
    }

    private MetroRegistry(State state, RegistrySnapshot asyncSnapshot, long topologyVersion) {
        this.state = state;
        this.asyncSnapshot = asyncSnapshot;
        this.topologyVersion = topologyVersion;
    }

    /**
     * Creates a new registry pre-loaded from persisted entities (validates parent links and uniqueness).
     */
    public static MetroRegistry fromSnapshot(
            Collection<MetroLine> lines,
            Collection<MetroStation> stations,
            Collection<MetroPlatform> platforms,
            Collection<MetroRouter> routers) {
        MetroRegistry registry = new MetroRegistry();
        registry.replaceAll(lines, stations, platforms, routers);
        return registry;
    }

    /**
     * Atomically replaces the entire in-memory state from persisted entities (startup / reload)
     * and publishes updated async counters/positions. Active trips in {@link #asyncSnapshot()} are preserved.
     */
    public void replaceAll(
            Collection<MetroLine> lines,
            Collection<MetroStation> stations,
            Collection<MetroPlatform> platforms,
            Collection<MetroRouter> routers) {
        StateBuilder builder = new StateBuilder();
        if (lines != null) {
            for (MetroLine line : lines) {
                Objects.requireNonNull(line, "line");
                String key = line.nameKey();
                if (builder.lineByName.containsKey(key)) {
                    throw new MetroException(ErrorCode.LINE_NAME_TAKEN, line.name());
                }
                builder.putLine(line);
            }
        }
        if (stations != null) {
            for (MetroStation station : stations) {
                Objects.requireNonNull(station, "station");
                if (!builder.linesById.containsKey(station.lineId())) {
                    throw new MetroException(ErrorCode.LINE_NOT_FOUND, station.lineId());
                }
                Map<String, MetroStation> byName = builder.stationByLineAndName.get(station.lineId());
                if (byName != null && byName.containsKey(station.name())) {
                    throw new MetroException(ErrorCode.STATION_NAME_TAKEN, station.name());
                }
                builder.putStation(station);
            }
        }
        if (platforms != null) {
            for (MetroPlatform platform : platforms) {
                Objects.requireNonNull(platform, "platform");
                if (!builder.stationsById.containsKey(platform.stationId())) {
                    throw new MetroException(ErrorCode.STATION_NOT_FOUND, platform.stationId());
                }
                if (builder.isSignPositionTaken(platform.signPos())) {
                    throw new MetroException(ErrorCode.SIGN_POSITION_TAKEN, platform.signPos());
                }
                builder.putPlatform(platform);
            }
        }
        if (routers != null) {
            for (MetroRouter router : routers) {
                Objects.requireNonNull(router, "router");
                if (!builder.linesById.containsKey(router.lineId())) {
                    throw new MetroException(ErrorCode.LINE_NOT_FOUND, router.lineId());
                }
                if (builder.isSignPositionTaken(router.signPos())) {
                    throw new MetroException(ErrorCode.SIGN_POSITION_TAKEN, router.signPos());
                }
                builder.putRouter(router);
            }
        }
        this.state = builder.build();
        this.topologyVersion++;
        publishAsyncSnapshot();
    }

    /**
     * Atomically publishes a computed {@link MutationResult} onto this live registry and updates
     * {@link #asyncSnapshot()}.
     */
    public <T> MutationResult<T> commit(MutationResult<T> result) {
        Objects.requireNonNull(result, "result");
        State previous = this.state;
        State next = result.nextState().state;
        this.state = next;
        if (!sameSnapshotTopology(previous, next)) {
            this.topologyVersion++;
            publishAsyncSnapshot();
        }
        return result;
    }

    /**
     * Monotonically increasing version counter incremented whenever registry topology
     * (lines, stations, routers, or platform positions/count) changes. Unchanged by
     * destination cycling so runtime caches can validate topology in O(1).
     */
    public long topologyVersion() {
        return topologyVersion;
    }

    private static boolean sameSnapshotTopology(State a, State b) {
        return a.linesById == b.linesById
                && a.stationsById == b.stationsById
                && a.stationsByLine == b.stationsByLine
                && a.routersById == b.routersById
                && a.platformsById.size() == b.platformsById.size()
                && a.packedPositionsByWorld == b.packedPositionsByWorld
                && a.packedSignPositionsByWorld == b.packedSignPositionsByWorld
                && a.packedSupportPositionsByWorld == b.packedSupportPositionsByWorld;
    }

    /**
     * Thread-safe read-only snapshot for async readers (PAPI, WorldEdit/FAWE).
     */
    public RegistrySnapshot asyncSnapshot() {
        return asyncSnapshot;
    }

    private void publishAsyncSnapshot() {
        State s = this.state;
        Map<String, RegistrySnapshot.LineSnapshot> linesByKey =
                new HashMap<String, RegistrySnapshot.LineSnapshot>(s.linesById.size());
        for (MetroLine line : s.linesById.values()) {
            List<MetroStation> list = s.stationsByLine.get(line.id());
            int count = list == null ? 0 : list.size();
            linesByKey.put(
                    line.nameKey(),
                    new RegistrySnapshot.LineSnapshot(line.name(), line.mode(), line.speed(), count));
        }
        asyncSnapshot.publish(new RegistrySnapshot.Counters(
                s.linesById.size(),
                s.stationsById.size(),
                s.platformsById.size(),
                s.routersById.size(),
                Collections.unmodifiableMap(linesByKey),
                s.packedPositionsByWorld,
                s.packedSignPositionsByWorld,
                s.packedSupportPositionsByWorld));
    }

    // -------------------------------------------------------------------------
    // Queries (O(1) / unmodifiable views)
    // -------------------------------------------------------------------------

    public MetroLine line(UUID lineId) {
        return lineId == null ? null : state.linesById.get(lineId);
    }

    public MetroLine lineByName(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        return state.lineByName.get(NameRules.lineKey(name));
    }

    /**
     * All lines sorted by name (case-insensitive).
     */
    public List<MetroLine> lines() {
        return state.orderedLines;
    }

    public int lineCount() {
        return state.linesById.size();
    }

    /**
     * Counts lines whose {@link MetroLine#creatorUuid()} equals {@code creatorUuid}.
     */
    public int countLinesCreatedBy(UUID creatorUuid) {
        if (creatorUuid == null) {
            return 0;
        }
        int count = 0;
        for (MetroLine line : state.linesById.values()) {
            if (line.isCreator(creatorUuid)) {
                count++;
            }
        }
        return count;
    }

    public MetroStation station(UUID stationId) {
        return stationId == null ? null : state.stationsById.get(stationId);
    }

    /**
     * Stations of a line ordered by index {@code 0..n-1}; empty list if none.
     */
    public List<MetroStation> stations(UUID lineId) {
        if (lineId == null) {
            return Collections.emptyList();
        }
        List<MetroStation> list = state.stationsByLine.get(lineId);
        return list == null ? Collections.<MetroStation>emptyList() : list;
    }

    public MetroStation stationAt(UUID lineId, int index) {
        List<MetroStation> list = stations(lineId);
        if (index < 0 || index >= list.size()) {
            return null;
        }
        return list.get(index);
    }

    /**
     * Exact-match station lookup within a line.
     */
    public MetroStation stationByName(UUID lineId, String exactName) {
        if (lineId == null || exactName == null) {
            return null;
        }
        Map<String, MetroStation> map = state.stationByLineAndName.get(lineId);
        return map == null ? null : map.get(exactName);
    }

    public Collection<MetroStation> allStations() {
        return state.stationsById.values();
    }

    public int stationCount() {
        return state.stationsById.size();
    }

    public MetroPlatform platform(UUID platformId) {
        return platformId == null ? null : state.platformsById.get(platformId);
    }

    /**
     * Platforms of a station ordered by {@code tagNumber} ascending ({@code P1, P2, ...}).
     */
    public List<MetroPlatform> platforms(UUID stationId) {
        if (stationId == null) {
            return Collections.emptyList();
        }
        List<MetroPlatform> list = state.platformsByStation.get(stationId);
        return list == null ? Collections.<MetroPlatform>emptyList() : list;
    }

    public MetroPlatform platformByTag(UUID stationId, int tagNumber) {
        if (tagNumber < 1) {
            return null;
        }
        for (MetroPlatform p : platforms(stationId)) {
            if (p.tagNumber() == tagNumber) {
                return p;
            }
        }
        return null;
    }

    public MetroPlatform platformAtSign(BlockPos signPos) {
        return signPos == null ? null : state.platformBySignPos.get(signPos);
    }

    public MetroPlatform platformAtRail(BlockPos railPos) {
        return railPos == null ? null : state.platformByRailPos.get(railPos);
    }

    /**
     * Zero-allocation primitive lookup for a platform whose rail sits at {@code (worldId, x, y, z)}.
     */
    public MetroPlatform platformAtRail(UUID worldId, int x, int y, int z) {
        if (worldId == null) {
            return null;
        }
        PackedPosMap<MetroPlatform> byWorld = state.platformByPackedRailPos.get(worldId);
        if (byWorld == null) {
            return null;
        }
        MetroPlatform candidate = byWorld.get(BlockPos.pack(x, y, z));
        if (candidate != null) {
            BlockPos rp = candidate.railPos();
            if (rp.x() == x && rp.y() == y && rp.z() == z) {
                return candidate;
            }
        }
        if (byWorld.hasCollision) {
            return state.platformByRailPos.get(new BlockPos(worldId, x, y, z));
        }
        return null;
    }

    /** Zero-allocation check whether any registered platform rail sits at {@code (worldId, x, y, z)}. */
    public boolean hasPlatformAtRail(UUID worldId, int x, int y, int z) {
        return platformAtRail(worldId, x, y, z) != null;
    }

    public Collection<MetroPlatform> allPlatforms() {
        return state.platformsById.values();
    }

    public int platformCount() {
        return state.platformsById.size();
    }

    public MetroRouter router(UUID routerId) {
        return routerId == null ? null : state.routersById.get(routerId);
    }

    /**
     * Routers of a line ordered by {@code tagNumber} ascending ({@code R1, R2, ...}).
     */
    public List<MetroRouter> routers(UUID lineId) {
        if (lineId == null) {
            return Collections.emptyList();
        }
        List<MetroRouter> list = state.routersByLine.get(lineId);
        return list == null ? Collections.<MetroRouter>emptyList() : list;
    }

    public MetroRouter routerByTag(UUID lineId, int tagNumber) {
        if (tagNumber < 1) {
            return null;
        }
        for (MetroRouter r : routers(lineId)) {
            if (r.tagNumber() == tagNumber) {
                return r;
            }
        }
        return null;
    }

    public MetroRouter routerAtSign(BlockPos signPos) {
        return signPos == null ? null : state.routerBySignPos.get(signPos);
    }

    /**
     * Finds the router controlling {@code railPos} for carts arriving from {@code incomingFacing},
     * checking both position geometry and sign facing match.
     */
    public MetroRouter routerForRail(BlockPos railPos, Direction incomingFacing) {
        if (railPos == null || incomingFacing == null) {
            return null;
        }
        return routerForRail(railPos.worldId(), railPos.x(), railPos.y(), railPos.z(), incomingFacing);
    }

    /**
     * Zero-allocation primitive lookup for a router controlling {@code (worldId, railX, railY, railZ)}
     * for carts arriving from {@code incomingFacing}.
     */
    public MetroRouter routerForRail(UUID worldId, int railX, int railY, int railZ, Direction incomingFacing) {
        if (worldId == null || incomingFacing == null) {
            return null;
        }
        Direction flatFacing = incomingFacing.flat();
        if (!flatFacing.isCardinal()) {
            return null;
        }
        PackedPosMap<MetroRouter> byWorld = state.routerByPackedSignPos.get(worldId);
        if (byWorld == null) {
            return null;
        }
        int signX = railX + flatFacing.dx();
        int signY = railY - 2;
        int signZ = railZ + flatFacing.dz();
        MetroRouter candidate = byWorld.get(BlockPos.pack(signX, signY, signZ));
        if (candidate != null) {
            BlockPos sp = candidate.signPos();
            if (sp.x() == signX && sp.y() == signY && sp.z() == signZ) {
                return candidate.facing() == flatFacing ? candidate : null;
            }
        }
        if (byWorld.hasCollision) {
            MetroRouter fallback = state.routerBySignPos.get(new BlockPos(worldId, signX, signY, signZ));
            return fallback != null && fallback.facing() == flatFacing ? fallback : null;
        }
        return null;
    }

    public Collection<MetroRouter> allRouters() {
        return state.routersById.values();
    }

    public int routerCount() {
        return state.routersById.size();
    }

    /**
     * All Metro positions (platform signs, platform rails, router signs) inside a chunk.
     */
    public Set<BlockPos> positionsInChunk(UUID worldId, int chunkX, int chunkZ) {
        return positionsInChunk(worldId, BlockPos.chunkKey(chunkX, chunkZ));
    }

    public Set<BlockPos> positionsInChunk(UUID worldId, long chunkKey) {
        if (worldId == null) {
            return Collections.emptySet();
        }
        Map<Long, Set<BlockPos>> byChunk = state.metroPositionsByChunk.get(worldId);
        if (byChunk == null) {
            return Collections.emptySet();
        }
        Set<BlockPos> positions = byChunk.get(Long.valueOf(chunkKey));
        return positions == null ? Collections.<BlockPos>emptySet() : positions;
    }

    public boolean hasPositionsInChunk(UUID worldId, int chunkX, int chunkZ) {
        return hasPositionsInChunk(worldId, BlockPos.chunkKey(chunkX, chunkZ));
    }

    public boolean hasPositionsInChunk(UUID worldId, long chunkKey) {
        return !positionsInChunk(worldId, chunkKey).isEmpty();
    }

    public boolean isMetroSignPosition(BlockPos pos) {
        return pos != null
                && (state.platformBySignPos.containsKey(pos) || state.routerBySignPos.containsKey(pos));
    }

    public boolean isMetroPosition(BlockPos pos) {
        return pos != null
                && (state.platformBySignPos.containsKey(pos)
                || state.platformByRailPos.containsKey(pos)
                || state.routerBySignPos.containsKey(pos));
    }

    // -------------------------------------------------------------------------
    // Pure mutation helpers (never mutate `this`)
    // -------------------------------------------------------------------------

    /**
     * Pure: creates a new line.
     */
    public MutationResult<MetroLine> planCreateLine(
            UUID lineId,
            String name,
            LineMode mode,
            double speed,
            double maxSpeed,
            UUID creatorUuid) {
        Objects.requireNonNull(lineId, "lineId");
        Objects.requireNonNull(mode, "mode");
        String validName = NameRules.requireLineName(name);
        MetroLine.requireSpeed(speed, maxSpeed);
        if (state.lineByName.containsKey(NameRules.lineKey(validName))) {
            throw new MetroException(ErrorCode.LINE_NAME_TAKEN, validName);
        }
        MetroLine line = new MetroLine(lineId, validName, mode, speed, creatorUuid);
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(line);
        RegistryDelta delta = RegistryDelta.builder().putLine(line).build();
        return new MutationResult<MetroLine>(detached(builder.build()), line, delta);
    }

    /**
     * Pure: changes line speed (validated against {@code [MIN_SPEED, maxSpeed]}).
     */
    public MutationResult<MetroLine> planSetLineSpeed(UUID lineId, double newSpeed, double maxSpeed) {
        MetroLine line = requireLine(lineId);
        MetroLine.requireSpeed(newSpeed, maxSpeed);
        if (Double.compare(line.speed(), newSpeed) == 0) {
            return new MutationResult<MetroLine>(this, line, RegistryDelta.empty());
        }
        MetroLine updated = line.withSpeed(newSpeed);
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(updated);
        RegistryDelta delta = RegistryDelta.builder().putLine(updated).build();
        return new MutationResult<MetroLine>(detached(builder.build()), updated, delta);
    }

    /**
     * Pure: changes line mode and resets/activates platform selected destinations whose validity
     * changed under the new mode.
     */
    public MutationResult<MetroLine> planSetLineMode(UUID lineId, LineMode newMode) {
        Objects.requireNonNull(newMode, "newMode");
        MetroLine line = requireLine(lineId);
        if (line.mode() == newMode) {
            return new MutationResult<MetroLine>(this, line, RegistryDelta.empty());
        }
        MetroLine updatedLine = line.withMode(newMode);
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(updatedLine);
        RegistryDelta.Builder delta = RegistryDelta.builder().putLine(updatedLine);

        List<MetroStation> lineStations = stations(lineId);
        reconcilePlatformDestinations(builder, delta, updatedLine, lineStations, Collections.<UUID>emptySet(), null);
        return new MutationResult<MetroLine>(detached(builder.build()), updatedLine, delta.build());
    }

    /**
     * Pure: updates a line's per-line fare override ({@code null} resets to config pricing).
     */
    public MutationResult<MetroLine> planSetLineFareOverride(UUID lineId, BigDecimal fareOverride) {
        MetroLine line = requireLine(lineId);
        MetroLine updated = line.withFareOverride(fareOverride);
        if (updated == line) {
            return new MutationResult<MetroLine>(this, line, RegistryDelta.empty());
        }
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(updated);
        RegistryDelta delta = RegistryDelta.builder().putLine(updated).build();
        return new MutationResult<MetroLine>(detached(builder.build()), updated, delta);
    }

    /**
     * Pure: adds a manager UUID to a line's collaborator set.
     */
    public MutationResult<MetroLine> planAddLineManager(UUID lineId, UUID managerUuid) {
        Objects.requireNonNull(managerUuid, "managerUuid");
        MetroLine line = requireLine(lineId);
        MetroLine updated = line.withAddedManager(managerUuid);
        if (updated == line) {
            return new MutationResult<MetroLine>(this, line, RegistryDelta.empty());
        }
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(updated);
        RegistryDelta delta = RegistryDelta.builder().putLine(updated).build();
        return new MutationResult<MetroLine>(detached(builder.build()), updated, delta);
    }

    /**
     * Pure: transfers a line's creator UUID to {@code newCreatorUuid} (or {@code null} for a
     * Server/public line) while preserving existing managers (removing only {@code newCreatorUuid}
     * from {@code managers} if they were already listed as a manager so creator and manager sets
     * stay disjoint).
     */
    public MutationResult<MetroLine> planTransferLineCreator(UUID lineId, UUID newCreatorUuid) {
        MetroLine line = requireLine(lineId);
        if (Objects.equals(line.creatorUuid(), newCreatorUuid)) {
            return new MutationResult<MetroLine>(this, line, RegistryDelta.empty());
        }
        MetroLine updated = line.withCreator(newCreatorUuid);
        if (newCreatorUuid != null && updated.isManager(newCreatorUuid)) {
            updated = updated.withRemovedManager(newCreatorUuid);
        }
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(updated);
        RegistryDelta delta = RegistryDelta.builder().putLine(updated).build();
        return new MutationResult<MetroLine>(detached(builder.build()), updated, delta);
    }

    /**
     * Pure: removes a manager UUID from a line's collaborator set.
     */
    public MutationResult<MetroLine> planRemoveLineManager(UUID lineId, UUID managerUuid) {
        Objects.requireNonNull(managerUuid, "managerUuid");
        MetroLine line = requireLine(lineId);
        MetroLine updated = line.withRemovedManager(managerUuid);
        if (updated == line) {
            return new MutationResult<MetroLine>(this, line, RegistryDelta.empty());
        }
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(updated);
        RegistryDelta delta = RegistryDelta.builder().putLine(updated).build();
        return new MutationResult<MetroLine>(detached(builder.build()), updated, delta);
    }

    /**
     * Pure: removes an entire line together with all its stations, platforms and routers.
     */
    public MutationResult<MetroLine> planRemoveLine(UUID lineId) {
        MetroLine line = requireLine(lineId);
        StateBuilder builder = new StateBuilder(state);
        RegistryDelta.Builder delta = RegistryDelta.builder().removeLine(line);

        for (MetroStation station : stations(lineId)) {
            for (MetroPlatform platform : platforms(station.id())) {
                builder.removePlatform(platform);
                delta.removePlatform(platform);
            }
            builder.removeStation(station);
            delta.removeStation(station);
        }
        for (MetroRouter router : routers(lineId)) {
            builder.removeRouter(router);
            delta.removeRouter(router);
        }
        builder.removeLine(line);
        return new MutationResult<MetroLine>(detached(builder.build()), line, delta.build());
    }

    /**
     * Pure: inserts a brand-new station (with its initial {@code P1} platform) into an existing line,
     * clamping {@code requestedIndex} to {@code [0, n]} (or appending when {@code null}), shifting
     * subsequent stations + routers, and activating any formerly arrival-only platforms that now
     * have candidates.
     */
    public MutationResult<PlatformPlaceOutcome> planInsertStation(
            UUID lineId,
            UUID stationId,
            String stationName,
            Integer requestedIndex,
            UUID platformId,
            BlockPos signPos,
            Direction signFacing,
            Direction launchDirection,
            PlatformBound bound) {
        Objects.requireNonNull(stationId, "stationId");
        Objects.requireNonNull(platformId, "platformId");
        Objects.requireNonNull(signPos, "signPos");
        Objects.requireNonNull(launchDirection, "launchDirection");
        Objects.requireNonNull(bound, "bound");

        MetroLine line = requireLine(lineId);
        String validStationName = NameRules.requireStationName(stationName);
        if (stationByName(lineId, validStationName) != null) {
            throw new MetroException(ErrorCode.STATION_NAME_TAKEN, validStationName);
        }
        validateNewPlatformPlacement(signPos, signFacing, launchDirection);

        StateBuilder builder = new StateBuilder(state);
        RegistryDelta.Builder delta = RegistryDelta.builder();
        return insertStationIntoBuilder(
                builder,
                delta,
                line,
                false,
                stationId,
                validStationName,
                requestedIndex,
                platformId,
                signPos,
                signFacing,
                launchDirection,
                bound);
    }

    /**
     * Pure: attaches an additional platform to an existing station (indices unchanged, routers untouched).
     * Reuses the lowest free {@code tagNumber >= 1}.
     */
    public MutationResult<MetroPlatform> planAttachPlatform(
            UUID stationId,
            UUID platformId,
            BlockPos signPos,
            Direction signFacing,
            Direction launchDirection,
            PlatformBound bound) {
        Objects.requireNonNull(platformId, "platformId");
        Objects.requireNonNull(signPos, "signPos");
        Objects.requireNonNull(launchDirection, "launchDirection");
        Objects.requireNonNull(bound, "bound");

        MetroStation station = requireStation(stationId);
        MetroLine line = requireLine(station.lineId());
        validateNewPlatformPlacement(signPos, signFacing, launchDirection);

        int tagNumber = lowestFreePlatformTag(platforms(stationId));
        List<MetroStation> lineStations = stations(line.id());
        MetroStation defaultDest = DestinationPlanner.defaultDestination(
                line.mode(), bound, lineStations, station.index());
        UUID defaultDestId = defaultDest == null ? null : defaultDest.id();

        MetroPlatform platform = new MetroPlatform(
                platformId,
                stationId,
                tagNumber,
                signPos,
                signFacing,
                launchDirection,
                bound,
                defaultDestId);

        StateBuilder builder = new StateBuilder(state);
        builder.putPlatform(platform);
        RegistryDelta delta = RegistryDelta.builder()
                .putPlatform(platform)
                .refreshPlatformSign(platform)
                .build();
        return new MutationResult<MetroPlatform>(detached(builder.build()), platform, delta);
    }

    /**
     * Pure: full spec 2.3 sign creation flow as one atomic mutation:
     * <ul>
     *     <li>Creates the line (mode {@link LineMode#NORMAL}, {@code defaultSpeed}, {@code creatorUuid}) if absent.</li>
     *     <li>If the station name already exists on the line, attaches a new platform (indices and routers untouched).</li>
     *     <li>Otherwise inserts a new station at {@code requestedIndex} (clamped to {@code [0, n]} or appended if null),
     *     shifting subsequent stations and routers.</li>
     * </ul>
     */
    public MutationResult<PlatformPlaceOutcome> planCreateOrAttachPlatform(
            String lineName,
            String stationName,
            Integer requestedIndex,
            BlockPos signPos,
            Direction signFacing,
            Direction launchDirection,
            PlatformBound bound,
            UUID creatorUuid,
            double defaultSpeed,
            double maxSpeed,
            Supplier<UUID> idGenerator) {
        Objects.requireNonNull(signPos, "signPos");
        Objects.requireNonNull(launchDirection, "launchDirection");
        Objects.requireNonNull(bound, "bound");
        Objects.requireNonNull(idGenerator, "idGenerator");

        String validLineName = NameRules.requireLineName(lineName);
        String validStationName = NameRules.requireStationName(stationName);
        validateNewPlatformPlacement(signPos, signFacing, launchDirection);

        MetroLine existingLine = lineByName(validLineName);
        if (existingLine != null) {
            MetroStation existingStation = stationByName(existingLine.id(), validStationName);
            if (existingStation != null) {
                MutationResult<MetroPlatform> attachResult = planAttachPlatform(
                        existingStation.id(),
                        idGenerator.get(),
                        signPos,
                        signFacing,
                        launchDirection,
                        bound);
                boolean indexDiffers = requestedIndex != null && requestedIndex.intValue() != existingStation.index();
                PlatformPlaceOutcome outcome = new PlatformPlaceOutcome(
                        existingLine,
                        existingStation,
                        attachResult.value(),
                        false,
                        true,
                        requestedIndex,
                        existingStation.index(),
                        requestedIndex == null,
                        false,
                        indexDiffers);
                return new MutationResult<PlatformPlaceOutcome>(
                        attachResult.nextState(), outcome, attachResult.delta());
            }
            StateBuilder builder = new StateBuilder(state);
            RegistryDelta.Builder delta = RegistryDelta.builder();
            return insertStationIntoBuilder(
                    builder,
                    delta,
                    existingLine,
                    false,
                    idGenerator.get(),
                    validStationName,
                    requestedIndex,
                    idGenerator.get(),
                    signPos,
                    signFacing,
                    launchDirection,
                    bound);
        }

        MetroLine.requireSpeed(defaultSpeed, maxSpeed);
        MetroLine newLine = new MetroLine(idGenerator.get(), validLineName, LineMode.NORMAL, defaultSpeed, creatorUuid);
        StateBuilder builder = new StateBuilder(state);
        builder.putLine(newLine);
        RegistryDelta.Builder delta = RegistryDelta.builder().putLine(newLine);
        return insertStationIntoBuilder(
                builder,
                delta,
                newLine,
                true,
                idGenerator.get(),
                validStationName,
                requestedIndex,
                idGenerator.get(),
                signPos,
                signFacing,
                launchDirection,
                bound);
    }

    private MutationResult<PlatformPlaceOutcome> insertStationIntoBuilder(
            StateBuilder builder,
            RegistryDelta.Builder delta,
            MetroLine line,
            boolean lineCreated,
            UUID stationId,
            String stationName,
            Integer requestedIndex,
            UUID platformId,
            BlockPos signPos,
            Direction signFacing,
            Direction launchDirection,
            PlatformBound bound) {
        List<MetroStation> existingStations = stations(line.id());
        int n = existingStations.size();
        int insertIndex;
        boolean indexOmitted;
        boolean indexClamped;
        if (requestedIndex == null) {
            insertIndex = n;
            indexOmitted = true;
            indexClamped = false;
        } else if (requestedIndex.intValue() < 0) {
            insertIndex = 0;
            indexOmitted = false;
            indexClamped = true;
        } else if (requestedIndex.intValue() > n) {
            insertIndex = n;
            indexOmitted = false;
            indexClamped = true;
        } else {
            insertIndex = requestedIndex.intValue();
            indexOmitted = false;
            indexClamped = false;
        }

        List<MetroStation> newLineStations = new ArrayList<MetroStation>(n + 1);
        Set<UUID> shiftedStationIds = new HashSet<UUID>();
        for (int i = 0; i < insertIndex; i++) {
            newLineStations.add(existingStations.get(i));
        }
        MetroStation newStation = new MetroStation(stationId, line.id(), insertIndex, stationName);
        newLineStations.add(newStation);
        builder.putStation(newStation);
        delta.putStation(newStation);

        for (int i = insertIndex; i < n; i++) {
            MetroStation shifted = existingStations.get(i).withIndex(i + 1);
            newLineStations.add(shifted);
            shiftedStationIds.add(shifted.id());
            builder.putStation(shifted);
            delta.putStation(shifted);
        }

        MetroStation defaultDest = DestinationPlanner.defaultDestination(
                line.mode(), bound, newLineStations, insertIndex);
        UUID defaultDestId = defaultDest == null ? null : defaultDest.id();
        MetroPlatform newPlatform = new MetroPlatform(
                platformId,
                stationId,
                1,
                signPos,
                signFacing,
                launchDirection,
                bound,
                defaultDestId);
        builder.putPlatform(newPlatform);
        delta.putPlatform(newPlatform);
        delta.refreshPlatformSign(newPlatform);

        reconcilePlatformDestinations(builder, delta, line, newLineStations, shiftedStationIds, newStation.id());

        for (MetroRouter router : routers(line.id())) {
            MetroRouter shifted = router.shiftOnInsert(insertIndex);
            if (!shifted.equals(router)) {
                builder.putRouter(shifted);
                delta.putRouter(shifted);
                delta.refreshRouterSign(shifted);
            }
        }

        PlatformPlaceOutcome outcome = new PlatformPlaceOutcome(
                line,
                newStation,
                newPlatform,
                lineCreated,
                false,
                requestedIndex,
                insertIndex,
                indexOmitted,
                indexClamped,
                false);
        return new MutationResult<PlatformPlaceOutcome>(detached(builder.build()), outcome, delta.build());
    }

    /**
     * Pure: removes a station and all its platforms.
     * <ul>
     *     <li>If the line becomes empty (0 stations remaining), the line is automatically deleted
     *     and all routers belonging to that line are cascade-deleted (included in both the delta and
     *     the returned {@link StationRemoveOutcome}).</li>
     *     <li>Otherwise, later stations shift down by 1, line routers shift via
     *     {@link MetroRouter#shiftOnDelete(int)}, and platforms whose selected destination became
     *     invalid reset to the default candidate (or {@code null} if arrival-only).</li>
     * </ul>
     */
    public MutationResult<StationRemoveOutcome> planRemoveStation(UUID stationId) {
        MetroStation removed = requireStation(stationId);
        MetroLine line = requireLine(removed.lineId());
        int removedIndex = removed.index();

        StateBuilder builder = new StateBuilder(state);
        RegistryDelta.Builder delta = RegistryDelta.builder();

        List<MetroPlatform> removedPlatforms = new ArrayList<MetroPlatform>(platforms(stationId));
        for (MetroPlatform p : removedPlatforms) {
            builder.removePlatform(p);
            delta.removePlatform(p);
        }
        builder.removeStation(removed);
        delta.removeStation(removed);

        List<MetroStation> oldStations = stations(line.id());
        if (oldStations.size() <= 1) {
            List<MetroRouter> cascadeRouters = new ArrayList<MetroRouter>(routers(line.id()));
            for (MetroRouter router : cascadeRouters) {
                builder.removeRouter(router);
                delta.removeRouter(router);
            }
            builder.removeLine(line);
            delta.removeLine(line);
            StationRemoveOutcome outcome = new StationRemoveOutcome(
                    line,
                    removed,
                    Collections.unmodifiableList(removedPlatforms),
                    true,
                    Collections.unmodifiableList(cascadeRouters));
            return new MutationResult<StationRemoveOutcome>(detached(builder.build()), outcome, delta.build());
        }

        List<MetroStation> newLineStations = new ArrayList<MetroStation>(oldStations.size() - 1);
        Set<UUID> shiftedStationIds = new HashSet<UUID>();
        for (MetroStation s : oldStations) {
            if (s.id().equals(stationId)) {
                continue;
            }
            if (s.index() > removedIndex) {
                MetroStation shifted = s.withIndex(s.index() - 1);
                newLineStations.add(shifted);
                shiftedStationIds.add(shifted.id());
                builder.putStation(shifted);
                delta.putStation(shifted);
            } else {
                newLineStations.add(s);
            }
        }

        reconcilePlatformDestinations(builder, delta, line, newLineStations, shiftedStationIds, null);

        for (MetroRouter router : routers(line.id())) {
            MetroRouter shifted = router.shiftOnDelete(removedIndex);
            if (!shifted.equals(router)) {
                builder.putRouter(shifted);
                delta.putRouter(shifted);
                delta.refreshRouterSign(shifted);
            }
        }

        StationRemoveOutcome outcome = new StationRemoveOutcome(
                line,
                removed,
                Collections.unmodifiableList(removedPlatforms),
                false,
                Collections.<MetroRouter>emptyList());
        return new MutationResult<StationRemoveOutcome>(detached(builder.build()), outcome, delta.build());
    }

    /**
     * Pure: removes a platform.
     * <p>
     * If this is the station's last platform:
     * <ul>
     *     <li>When {@code allowRemoveLastPlatform} is {@code false} (command path), throws
     *     {@link MetroException} with {@link ErrorCode#PLATFORM_IS_LAST}.</li>
     *     <li>When {@code allowRemoveLastPlatform} is {@code true} (physical sign break), removes the
     *     station via {@link #planRemoveStation(UUID)} (including shifting and empty-line cascade deletion).</li>
     * </ul>
     */
    public MutationResult<PlatformRemoveOutcome> planRemovePlatform(UUID platformId, boolean allowRemoveLastPlatform) {
        MetroPlatform platform = requirePlatform(platformId);
        MetroStation station = requireStation(platform.stationId());
        MetroLine line = requireLine(station.lineId());
        List<MetroPlatform> stationPlatforms = platforms(station.id());

        if (stationPlatforms.size() <= 1) {
            if (!allowRemoveLastPlatform) {
                throw new MetroException(ErrorCode.PLATFORM_IS_LAST, station.name(), platform.tag());
            }
            MutationResult<StationRemoveOutcome> stationResult = planRemoveStation(station.id());
            StationRemoveOutcome stOutcome = stationResult.value();
            PlatformRemoveOutcome outcome = new PlatformRemoveOutcome(
                    line,
                    station,
                    platform,
                    true,
                    stOutcome.removedStation(),
                    stOutcome.lineAutoDeleted(),
                    stOutcome.cascadeRemovedRouters());
            return new MutationResult<PlatformRemoveOutcome>(
                    stationResult.nextState(), outcome, stationResult.delta());
        }

        StateBuilder builder = new StateBuilder(state);
        builder.removePlatform(platform);
        RegistryDelta delta = RegistryDelta.builder().removePlatform(platform).build();
        PlatformRemoveOutcome outcome = new PlatformRemoveOutcome(
                line,
                station,
                platform,
                false,
                null,
                false,
                Collections.<MetroRouter>emptyList());
        return new MutationResult<PlatformRemoveOutcome>(detached(builder.build()), outcome, delta);
    }

    /**
     * Pure: creates a new router on an existing line, reusing the lowest free {@code tagNumber >= 1}.
     */
    public MutationResult<MetroRouter> planCreateRouter(
            UUID routerId,
            UUID lineId,
            BlockPos signPos,
            Direction facing,
            List<RouterRule> rules) {
        Objects.requireNonNull(routerId, "routerId");
        Objects.requireNonNull(signPos, "signPos");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(rules, "rules");

        requireLine(lineId);
        if (isMetroSignPosition(signPos)) {
            throw new MetroException(ErrorCode.SIGN_POSITION_TAKEN, signPos);
        }
        int tagNumber = lowestFreeRouterTag(routers(lineId));
        MetroRouter router = new MetroRouter(routerId, lineId, tagNumber, signPos, facing, rules);

        StateBuilder builder = new StateBuilder(state);
        builder.putRouter(router);
        RegistryDelta delta = RegistryDelta.builder()
                .putRouter(router)
                .refreshRouterSign(router)
                .build();
        return new MutationResult<MetroRouter>(detached(builder.build()), router, delta);
    }

    /**
     * Pure: updates a router's rules.
     */
    public MutationResult<MetroRouter> planUpdateRouterRules(UUID routerId, List<RouterRule> newRules) {
        MetroRouter router = requireRouter(routerId);
        MetroRouter updated = router.withRules(newRules);
        if (updated.equals(router)) {
            return new MutationResult<MetroRouter>(this, router, RegistryDelta.empty());
        }
        StateBuilder builder = new StateBuilder(state);
        builder.putRouter(updated);
        RegistryDelta delta = RegistryDelta.builder()
                .putRouter(updated)
                .refreshRouterSign(updated)
                .build();
        return new MutationResult<MetroRouter>(detached(builder.build()), updated, delta);
    }

    /**
     * Pure: removes a router.
     */
    public MutationResult<MetroRouter> planRemoveRouter(UUID routerId) {
        MetroRouter router = requireRouter(routerId);
        StateBuilder builder = new StateBuilder(state);
        builder.removeRouter(router);
        RegistryDelta delta = RegistryDelta.builder().removeRouter(router).build();
        return new MutationResult<MetroRouter>(detached(builder.build()), router, delta);
    }

    /**
     * Pure: sets a platform's selected destination (validated against {@link DestinationPlanner}).
     */
    public MutationResult<MetroPlatform> planSelectDestination(UUID platformId, UUID destStationId) {
        Objects.requireNonNull(destStationId, "destStationId");
        MetroPlatform platform = requirePlatform(platformId);
        MetroStation station = requireStation(platform.stationId());
        MetroLine line = requireLine(station.lineId());
        List<MetroStation> lineStations = stations(line.id());

        List<MetroStation> candidates = DestinationPlanner.candidates(
                line.mode(), platform.bound(), lineStations, station.index());
        if (candidates.isEmpty()) {
            throw new MetroException(ErrorCode.ARRIVAL_ONLY);
        }
        boolean valid = false;
        for (MetroStation candidate : candidates) {
            if (candidate.id().equals(destStationId)) {
                valid = true;
                break;
            }
        }
        if (!valid) {
            throw new MetroException(ErrorCode.DESTINATION_NOT_CANDIDATE, destStationId);
        }
        if (destStationId.equals(platform.selectedDestStationId())) {
            return new MutationResult<MetroPlatform>(this, platform, RegistryDelta.empty());
        }
        MetroPlatform updated = platform.withSelectedDestStationId(destStationId);
        State nextState = state.withUpdatedPlatformDestination(platform, updated);
        RegistryDelta delta = RegistryDelta.builder()
                .putPlatform(updated)
                .refreshPlatformSign(updated)
                .build();
        return new MutationResult<MetroPlatform>(detached(nextState), updated, delta);
    }

    /**
     * Pure: cycles a platform's selected destination forward (or backward) using {@link DestinationPlanner}.
     * Throws {@link MetroException} with {@link ErrorCode#ARRIVAL_ONLY} if no candidates exist.
     */
    public MutationResult<DestinationCycleOutcome> planCycleDestination(UUID platformId, boolean forward) {
        MetroPlatform platform = requirePlatform(platformId);
        MetroStation station = requireStation(platform.stationId());
        MetroLine line = requireLine(station.lineId());
        List<MetroStation> lineStations = stations(line.id());

        MetroStation nextDest = forward
                ? DestinationPlanner.nextDestination(
                        line.mode(), platform.bound(), lineStations, station.index(), platform.selectedDestStationId())
                : DestinationPlanner.previousDestination(
                        line.mode(), platform.bound(), lineStations, station.index(), platform.selectedDestStationId());
        if (nextDest == null) {
            throw new MetroException(ErrorCode.ARRIVAL_ONLY);
        }
        MetroPlatform updated = platform.withSelectedDestStationId(nextDest.id());
        if (updated.equals(platform)) {
            DestinationCycleOutcome outcome = new DestinationCycleOutcome(platform, nextDest, false);
            return new MutationResult<DestinationCycleOutcome>(this, outcome, RegistryDelta.empty());
        }
        State nextState = state.withUpdatedPlatformDestination(platform, updated);
        RegistryDelta delta = RegistryDelta.builder()
                .putPlatform(updated)
                .refreshPlatformSign(updated)
                .build();
        DestinationCycleOutcome outcome = new DestinationCycleOutcome(updated, nextDest, true);
        return new MutationResult<DestinationCycleOutcome>(detached(nextState), outcome, delta);
    }

    /**
     * Pure: lazily records a platform's resolved sign facing (e.g. after legacy migration on first chunk load).
     */
    public MutationResult<MetroPlatform> planSetPlatformFacing(UUID platformId, Direction signFacing) {
        MetroPlatform platform = requirePlatform(platformId);
        if (platform.signFacing() == signFacing) {
            return new MutationResult<MetroPlatform>(this, platform, RegistryDelta.empty());
        }
        MetroPlatform updated = platform.withSignFacing(signFacing);
        StateBuilder builder = new StateBuilder(state);
        builder.putPlatform(updated);
        RegistryDelta delta = RegistryDelta.builder().putPlatform(updated).build();
        return new MutationResult<MetroPlatform>(detached(builder.build()), updated, delta);
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private void reconcilePlatformDestinations(
            StateBuilder builder,
            RegistryDelta.Builder delta,
            MetroLine line,
            List<MetroStation> lineStations,
            Set<UUID> shiftedStationIds,
            UUID skipStationId) {
        for (MetroStation station : lineStations) {
            if (skipStationId != null && skipStationId.equals(station.id())) {
                continue;
            }
            boolean indexShifted = shiftedStationIds.contains(station.id());
            for (MetroPlatform p : platforms(station.id())) {
                MetroStation resolved = DestinationPlanner.resolveDestination(
                        line.mode(), p.bound(), lineStations, station.index(), p.selectedDestStationId());
                UUID nextDestId = resolved == null ? null : resolved.id();
                if (!Objects.equals(p.selectedDestStationId(), nextDestId)) {
                    MetroPlatform updated = p.withSelectedDestStationId(nextDestId);
                    builder.putPlatform(updated);
                    delta.putPlatform(updated);
                    delta.refreshPlatformSign(updated);
                } else if (indexShifted) {
                    delta.refreshPlatformSign(p);
                }
            }
        }
    }

    private void validateNewPlatformPlacement(BlockPos signPos, Direction signFacing, Direction launchDirection) {
        if (signFacing != null && signFacing.isSloped()) {
            throw new MetroException(ErrorCode.PLATFORM_FACING_SLOPED, signFacing);
        }
        if (!launchDirection.isCardinal()) {
            throw new MetroException(ErrorCode.PLATFORM_LAUNCH_NOT_CARDINAL, launchDirection);
        }
        if (isMetroSignPosition(signPos)) {
            throw new MetroException(ErrorCode.SIGN_POSITION_TAKEN, signPos);
        }
    }

    private MetroLine requireLine(UUID lineId) {
        MetroLine line = line(lineId);
        if (line == null) {
            throw new MetroException(ErrorCode.LINE_NOT_FOUND, lineId);
        }
        return line;
    }

    private MetroStation requireStation(UUID stationId) {
        MetroStation station = station(stationId);
        if (station == null) {
            throw new MetroException(ErrorCode.STATION_NOT_FOUND, stationId);
        }
        return station;
    }

    private MetroPlatform requirePlatform(UUID platformId) {
        MetroPlatform platform = platform(platformId);
        if (platform == null) {
            throw new MetroException(ErrorCode.PLATFORM_NOT_FOUND, platformId);
        }
        return platform;
    }

    private MetroRouter requireRouter(UUID routerId) {
        MetroRouter router = router(routerId);
        if (router == null) {
            throw new MetroException(ErrorCode.ROUTER_NOT_FOUND, routerId);
        }
        return router;
    }

    private static int lowestFreePlatformTag(List<MetroPlatform> orderedPlatforms) {
        int candidate = 1;
        for (MetroPlatform p : orderedPlatforms) {
            if (p.tagNumber() == candidate) {
                candidate++;
            } else if (p.tagNumber() > candidate) {
                break;
            }
        }
        return candidate;
    }

    private static int lowestFreeRouterTag(List<MetroRouter> orderedRouters) {
        int candidate = 1;
        for (MetroRouter r : orderedRouters) {
            if (r.tagNumber() == candidate) {
                candidate++;
            } else if (r.tagNumber() > candidate) {
                break;
            }
        }
        return candidate;
    }

    private MetroRegistry detached(State nextState) {
        return new MetroRegistry(nextState, asyncSnapshot, topologyVersion);
    }

    // -------------------------------------------------------------------------
    // Mutation outcome value classes
    // -------------------------------------------------------------------------

    /**
     * Detailed outcome of station/platform placement ({@link #planInsertStation} /
     * {@link #planCreateOrAttachPlatform}).
     */
    public static final class PlatformPlaceOutcome {
        private final MetroLine line;
        private final MetroStation station;
        private final MetroPlatform platform;
        private final boolean lineCreated;
        private final boolean attachedToExistingStation;
        private final Integer requestedIndex;
        private final int effectiveIndex;
        private final boolean indexOmitted;
        private final boolean indexClamped;
        private final boolean existingIndexKept;

        public PlatformPlaceOutcome(
                MetroLine line,
                MetroStation station,
                MetroPlatform platform,
                boolean lineCreated,
                boolean attachedToExistingStation,
                Integer requestedIndex,
                int effectiveIndex,
                boolean indexOmitted,
                boolean indexClamped,
                boolean existingIndexKept) {
            this.line = line;
            this.station = station;
            this.platform = platform;
            this.lineCreated = lineCreated;
            this.attachedToExistingStation = attachedToExistingStation;
            this.requestedIndex = requestedIndex;
            this.effectiveIndex = effectiveIndex;
            this.indexOmitted = indexOmitted;
            this.indexClamped = indexClamped;
            this.existingIndexKept = existingIndexKept;
        }

        public MetroLine line() {
            return line;
        }

        public MetroStation station() {
            return station;
        }

        public MetroPlatform platform() {
            return platform;
        }

        public boolean lineCreated() {
            return lineCreated;
        }

        public boolean attachedToExistingStation() {
            return attachedToExistingStation;
        }

        public Integer requestedIndex() {
            return requestedIndex;
        }

        public int effectiveIndex() {
            return effectiveIndex;
        }

        public boolean indexOmitted() {
            return indexOmitted;
        }

        public boolean indexClamped() {
            return indexClamped;
        }

        /**
         * True when attaching to an existing station while the sign requested a different index.
         */
        public boolean existingIndexKept() {
            return existingIndexKept;
        }
    }

    /**
     * Detailed outcome of {@link #planRemoveStation(UUID)}.
     */
    public static final class StationRemoveOutcome {
        private final MetroLine line;
        private final MetroStation removedStation;
        private final List<MetroPlatform> removedPlatforms;
        private final boolean lineAutoDeleted;
        private final List<MetroRouter> cascadeRemovedRouters;

        public StationRemoveOutcome(
                MetroLine line,
                MetroStation removedStation,
                List<MetroPlatform> removedPlatforms,
                boolean lineAutoDeleted,
                List<MetroRouter> cascadeRemovedRouters) {
            this.line = line;
            this.removedStation = removedStation;
            this.removedPlatforms = removedPlatforms;
            this.lineAutoDeleted = lineAutoDeleted;
            this.cascadeRemovedRouters = cascadeRemovedRouters;
        }

        public MetroLine line() {
            return line;
        }

        public MetroStation removedStation() {
            return removedStation;
        }

        public List<MetroPlatform> removedPlatforms() {
            return removedPlatforms;
        }

        public boolean lineAutoDeleted() {
            return lineAutoDeleted;
        }

        public List<MetroRouter> cascadeRemovedRouters() {
            return cascadeRemovedRouters;
        }
    }

    /**
     * Detailed outcome of {@link #planRemovePlatform(UUID, boolean)}.
     */
    public static final class PlatformRemoveOutcome {
        private final MetroLine line;
        private final MetroStation station;
        private final MetroPlatform removedPlatform;
        private final boolean stationRemoved;
        private final MetroStation removedStation;
        private final boolean lineAutoDeleted;
        private final List<MetroRouter> cascadeRemovedRouters;

        public PlatformRemoveOutcome(
                MetroLine line,
                MetroStation station,
                MetroPlatform removedPlatform,
                boolean stationRemoved,
                MetroStation removedStation,
                boolean lineAutoDeleted,
                List<MetroRouter> cascadeRemovedRouters) {
            this.line = line;
            this.station = station;
            this.removedPlatform = removedPlatform;
            this.stationRemoved = stationRemoved;
            this.removedStation = removedStation;
            this.lineAutoDeleted = lineAutoDeleted;
            this.cascadeRemovedRouters = cascadeRemovedRouters;
        }

        public MetroLine line() {
            return line;
        }

        public MetroStation station() {
            return station;
        }

        public MetroPlatform removedPlatform() {
            return removedPlatform;
        }

        public boolean stationRemoved() {
            return stationRemoved;
        }

        public MetroStation removedStation() {
            return removedStation;
        }

        public boolean lineAutoDeleted() {
            return lineAutoDeleted;
        }

        public List<MetroRouter> cascadeRemovedRouters() {
            return cascadeRemovedRouters;
        }
    }

    /**
     * Outcome of {@link #planCycleDestination(UUID, boolean)}.
     */
    public static final class DestinationCycleOutcome {
        private final MetroPlatform platform;
        private final MetroStation selectedDestination;
        private final boolean changed;

        public DestinationCycleOutcome(
                MetroPlatform platform, MetroStation selectedDestination, boolean changed) {
            this.platform = platform;
            this.selectedDestination = selectedDestination;
            this.changed = changed;
        }

        public MetroPlatform platform() {
            return platform;
        }

        public MetroStation selectedDestination() {
            return selectedDestination;
        }

        public boolean changed() {
            return changed;
        }
    }

    // -------------------------------------------------------------------------
    // Immutable internal State & Builder
    // -------------------------------------------------------------------------

    private static final class State {
        static final State EMPTY = new State(
                Collections.<UUID, MetroLine>emptyMap(),
                Collections.<String, MetroLine>emptyMap(),
                Collections.<MetroLine>emptyList(),
                Collections.<UUID, MetroStation>emptyMap(),
                Collections.<UUID, List<MetroStation>>emptyMap(),
                Collections.<UUID, Map<String, MetroStation>>emptyMap(),
                Collections.<UUID, MetroPlatform>emptyMap(),
                Collections.<UUID, List<MetroPlatform>>emptyMap(),
                Collections.<BlockPos, MetroPlatform>emptyMap(),
                Collections.<BlockPos, MetroPlatform>emptyMap(),
                Collections.<UUID, PackedPosMap<MetroPlatform>>emptyMap(),
                Collections.<UUID, MetroRouter>emptyMap(),
                Collections.<UUID, List<MetroRouter>>emptyMap(),
                Collections.<BlockPos, MetroRouter>emptyMap(),
                Collections.<UUID, PackedPosMap<MetroRouter>>emptyMap(),
                Collections.<UUID, Map<Long, Set<BlockPos>>>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap(),
                Collections.<UUID, Set<Long>>emptyMap());

        final Map<UUID, MetroLine> linesById;
        final Map<String, MetroLine> lineByName;
        final List<MetroLine> orderedLines;
        final Map<UUID, MetroStation> stationsById;
        final Map<UUID, List<MetroStation>> stationsByLine;
        final Map<UUID, Map<String, MetroStation>> stationByLineAndName;
        final Map<UUID, MetroPlatform> platformsById;
        final Map<UUID, List<MetroPlatform>> platformsByStation;
        final Map<BlockPos, MetroPlatform> platformBySignPos;
        final Map<BlockPos, MetroPlatform> platformByRailPos;
        final Map<UUID, PackedPosMap<MetroPlatform>> platformByPackedRailPos;
        final Map<UUID, MetroRouter> routersById;
        final Map<UUID, List<MetroRouter>> routersByLine;
        final Map<BlockPos, MetroRouter> routerBySignPos;
        final Map<UUID, PackedPosMap<MetroRouter>> routerByPackedSignPos;
        final Map<UUID, Map<Long, Set<BlockPos>>> metroPositionsByChunk;
        final Map<UUID, Set<Long>> packedPositionsByWorld;
        final Map<UUID, Set<Long>> packedSignPositionsByWorld;
        final Map<UUID, Set<Long>> packedSupportPositionsByWorld;

        State(
                Map<UUID, MetroLine> linesById,
                Map<String, MetroLine> lineByName,
                List<MetroLine> orderedLines,
                Map<UUID, MetroStation> stationsById,
                Map<UUID, List<MetroStation>> stationsByLine,
                Map<UUID, Map<String, MetroStation>> stationByLineAndName,
                Map<UUID, MetroPlatform> platformsById,
                Map<UUID, List<MetroPlatform>> platformsByStation,
                Map<BlockPos, MetroPlatform> platformBySignPos,
                Map<BlockPos, MetroPlatform> platformByRailPos,
                Map<UUID, PackedPosMap<MetroPlatform>> platformByPackedRailPos,
                Map<UUID, MetroRouter> routersById,
                Map<UUID, List<MetroRouter>> routersByLine,
                Map<BlockPos, MetroRouter> routerBySignPos,
                Map<UUID, PackedPosMap<MetroRouter>> routerByPackedSignPos,
                Map<UUID, Map<Long, Set<BlockPos>>> metroPositionsByChunk,
                Map<UUID, Set<Long>> packedPositionsByWorld,
                Map<UUID, Set<Long>> packedSignPositionsByWorld,
                Map<UUID, Set<Long>> packedSupportPositionsByWorld) {
            this.linesById = linesById;
            this.lineByName = lineByName;
            this.orderedLines = orderedLines;
            this.stationsById = stationsById;
            this.stationsByLine = stationsByLine;
            this.stationByLineAndName = stationByLineAndName;
            this.platformsById = platformsById;
            this.platformsByStation = platformsByStation;
            this.platformBySignPos = platformBySignPos;
            this.platformByRailPos = platformByRailPos;
            this.platformByPackedRailPos = platformByPackedRailPos;
            this.routersById = routersById;
            this.routersByLine = routersByLine;
            this.routerBySignPos = routerBySignPos;
            this.routerByPackedSignPos = routerByPackedSignPos;
            this.metroPositionsByChunk = metroPositionsByChunk;
            this.packedPositionsByWorld = packedPositionsByWorld;
            this.packedSignPositionsByWorld = packedSignPositionsByWorld;
            this.packedSupportPositionsByWorld = packedSupportPositionsByWorld;
        }

        /**
         * Lightweight copy-on-write transition when only a single platform's selected destination
         * changes. Topology, lines, stations, routers, and spatial/chunk indexes are shared
         * directly by reference with zero copying or sorting.
         */
        State withUpdatedPlatformDestination(MetroPlatform previous, MetroPlatform updated) {
            Map<UUID, MetroPlatform> nextPlatformsById = new HashMap<UUID, MetroPlatform>(platformsById);
            nextPlatformsById.put(updated.id(), updated);

            Map<BlockPos, MetroPlatform> nextPlatformBySignPos = new HashMap<BlockPos, MetroPlatform>(platformBySignPos);
            nextPlatformBySignPos.put(updated.signPos(), updated);

            Map<BlockPos, MetroPlatform> nextPlatformByRailPos = new HashMap<BlockPos, MetroPlatform>(platformByRailPos);
            nextPlatformByRailPos.put(updated.railPos(), updated);

            Map<UUID, List<MetroPlatform>> nextPlatformsByStation =
                    new HashMap<UUID, List<MetroPlatform>>(platformsByStation);
            List<MetroPlatform> existingList = platformsByStation.get(updated.stationId());
            if (existingList != null) {
                List<MetroPlatform> replacedList = new ArrayList<MetroPlatform>(existingList.size());
                for (int i = 0; i < existingList.size(); i++) {
                    MetroPlatform entry = existingList.get(i);
                    replacedList.add(entry.id().equals(updated.id()) ? updated : entry);
                }
                nextPlatformsByStation.put(updated.stationId(), Collections.unmodifiableList(replacedList));
            }

            Map<UUID, PackedPosMap<MetroPlatform>> nextPackedRail = platformByPackedRailPos;
            UUID railWorldId = updated.railPos().worldId();
            PackedPosMap<MetroPlatform> worldPacked = platformByPackedRailPos.get(railWorldId);
            if (worldPacked != null) {
                PackedPosMap<MetroPlatform> updatedWorldPacked =
                        worldPacked.withReplacedValue(updated.railPos().packed(), previous, updated);
                if (updatedWorldPacked != worldPacked) {
                    Map<UUID, PackedPosMap<MetroPlatform>> copyPacked =
                            new HashMap<UUID, PackedPosMap<MetroPlatform>>(platformByPackedRailPos);
                    copyPacked.put(railWorldId, updatedWorldPacked);
                    nextPackedRail = Collections.unmodifiableMap(copyPacked);
                }
            }

            return new State(
                    linesById,
                    lineByName,
                    orderedLines,
                    stationsById,
                    stationsByLine,
                    stationByLineAndName,
                    Collections.unmodifiableMap(nextPlatformsById),
                    Collections.unmodifiableMap(nextPlatformsByStation),
                    Collections.unmodifiableMap(nextPlatformBySignPos),
                    Collections.unmodifiableMap(nextPlatformByRailPos),
                    nextPackedRail,
                    routersById,
                    routersByLine,
                    routerBySignPos,
                    routerByPackedSignPos,
                    metroPositionsByChunk,
                    packedPositionsByWorld,
                    packedSignPositionsByWorld,
                    packedSupportPositionsByWorld);
        }
    }

    private static final class StateBuilder {
        final Map<UUID, MetroLine> linesById;
        final Map<String, MetroLine> lineByName;
        final Map<UUID, MetroStation> stationsById;
        final Map<UUID, Map<UUID, MetroStation>> stationsByLine;
        final Map<UUID, Map<String, MetroStation>> stationByLineAndName;
        final Map<UUID, MetroPlatform> platformsById;
        final Map<UUID, Map<UUID, MetroPlatform>> platformsByStation;
        final Map<BlockPos, MetroPlatform> platformBySignPos;
        final Map<BlockPos, MetroPlatform> platformByRailPos;
        final Map<UUID, MetroRouter> routersById;
        final Map<UUID, Map<UUID, MetroRouter>> routersByLine;
        final Map<BlockPos, MetroRouter> routerBySignPos;
        final Set<UUID> dirtyLineStations = new HashSet<UUID>();
        final Set<UUID> dirtyStationPlatforms = new HashSet<UUID>();
        final Set<UUID> dirtyLineRouters = new HashSet<UUID>();
        boolean spatialDirty;
        final State base;

        StateBuilder() {
            this.base = null;
            this.linesById = new HashMap<UUID, MetroLine>();
            this.lineByName = new HashMap<String, MetroLine>();
            this.stationsById = new HashMap<UUID, MetroStation>();
            this.stationsByLine = new HashMap<UUID, Map<UUID, MetroStation>>();
            this.stationByLineAndName = new HashMap<UUID, Map<String, MetroStation>>();
            this.platformsById = new HashMap<UUID, MetroPlatform>();
            this.platformsByStation = new HashMap<UUID, Map<UUID, MetroPlatform>>();
            this.platformBySignPos = new HashMap<BlockPos, MetroPlatform>();
            this.platformByRailPos = new HashMap<BlockPos, MetroPlatform>();
            this.routersById = new HashMap<UUID, MetroRouter>();
            this.routersByLine = new HashMap<UUID, Map<UUID, MetroRouter>>();
            this.routerBySignPos = new HashMap<BlockPos, MetroRouter>();
            this.spatialDirty = true;
        }

        StateBuilder(State base) {
            this.base = base;
            this.linesById = new HashMap<UUID, MetroLine>(base.linesById);
            this.lineByName = new HashMap<String, MetroLine>(base.lineByName);
            this.stationsById = new HashMap<UUID, MetroStation>(base.stationsById);
            this.stationsByLine = new HashMap<UUID, Map<UUID, MetroStation>>();
            this.stationByLineAndName = new HashMap<UUID, Map<String, MetroStation>>();
            this.platformsById = new HashMap<UUID, MetroPlatform>(base.platformsById);
            this.platformsByStation = new HashMap<UUID, Map<UUID, MetroPlatform>>();
            this.platformBySignPos = new HashMap<BlockPos, MetroPlatform>(base.platformBySignPos);
            this.platformByRailPos = new HashMap<BlockPos, MetroPlatform>(base.platformByRailPos);
            this.routersById = new HashMap<UUID, MetroRouter>(base.routersById);
            this.routersByLine = new HashMap<UUID, Map<UUID, MetroRouter>>();
            this.routerBySignPos = new HashMap<BlockPos, MetroRouter>(base.routerBySignPos);
            this.spatialDirty = false;
        }

        boolean isSignPositionTaken(BlockPos signPos) {
            return platformBySignPos.containsKey(signPos) || routerBySignPos.containsKey(signPos);
        }

        void putLine(MetroLine line) {
            MetroLine previous = linesById.put(line.id(), line);
            if (previous != null && !previous.nameKey().equals(line.nameKey())) {
                lineByName.remove(previous.nameKey());
            }
            lineByName.put(line.nameKey(), line);
        }

        void removeLine(MetroLine line) {
            linesById.remove(line.id());
            lineByName.remove(line.nameKey());
            stationsByLine.remove(line.id());
            stationByLineAndName.remove(line.id());
            routersByLine.remove(line.id());
            dirtyLineStations.add(line.id());
            dirtyLineRouters.add(line.id());
        }

        void putStation(MetroStation station) {
            MetroStation previous = stationsById.put(station.id(), station);
            Map<UUID, MetroStation> lineMap = mutableStationsForLine(station.lineId());
            lineMap.put(station.id(), station);
            Map<String, MetroStation> nameMap = mutableStationNamesForLine(station.lineId());
            if (previous != null && !previous.name().equals(station.name())) {
                nameMap.remove(previous.name());
            }
            nameMap.put(station.name(), station);
            dirtyLineStations.add(station.lineId());
        }

        void removeStation(MetroStation station) {
            stationsById.remove(station.id());
            Map<UUID, MetroStation> lineMap = mutableStationsForLine(station.lineId());
            lineMap.remove(station.id());
            Map<String, MetroStation> nameMap = mutableStationNamesForLine(station.lineId());
            nameMap.remove(station.name());
            platformsByStation.remove(station.id());
            dirtyLineStations.add(station.lineId());
            dirtyStationPlatforms.add(station.id());
        }

        void putPlatform(MetroPlatform platform) {
            MetroPlatform previous = platformsById.put(platform.id(), platform);
            Map<UUID, MetroPlatform> stationMap = mutablePlatformsForStation(platform.stationId());
            stationMap.put(platform.id(), platform);
            dirtyStationPlatforms.add(platform.stationId());

            if (previous == null
                    || !previous.signPos().equals(platform.signPos())
                    || previous.signFacing() != platform.signFacing()) {
                if (previous != null && !previous.signPos().equals(platform.signPos())) {
                    platformBySignPos.remove(previous.signPos());
                    platformByRailPos.remove(previous.railPos());
                }
                spatialDirty = true;
            }
            platformBySignPos.put(platform.signPos(), platform);
            platformByRailPos.put(platform.railPos(), platform);
        }

        void removePlatform(MetroPlatform platform) {
            platformsById.remove(platform.id());
            Map<UUID, MetroPlatform> stationMap = mutablePlatformsForStation(platform.stationId());
            stationMap.remove(platform.id());
            dirtyStationPlatforms.add(platform.stationId());
            platformBySignPos.remove(platform.signPos());
            platformByRailPos.remove(platform.railPos());
            spatialDirty = true;
        }

        void putRouter(MetroRouter router) {
            MetroRouter previous = routersById.put(router.id(), router);
            Map<UUID, MetroRouter> lineMap = mutableRoutersForLine(router.lineId());
            lineMap.put(router.id(), router);
            dirtyLineRouters.add(router.lineId());

            if (previous == null
                    || !previous.signPos().equals(router.signPos())
                    || previous.facing() != router.facing()) {
                if (previous != null && !previous.signPos().equals(router.signPos())) {
                    routerBySignPos.remove(previous.signPos());
                }
                spatialDirty = true;
            }
            routerBySignPos.put(router.signPos(), router);
        }

        void removeRouter(MetroRouter router) {
            routersById.remove(router.id());
            Map<UUID, MetroRouter> lineMap = mutableRoutersForLine(router.lineId());
            lineMap.remove(router.id());
            dirtyLineRouters.add(router.lineId());
            routerBySignPos.remove(router.signPos());
            spatialDirty = true;
        }

        private Map<UUID, MetroStation> mutableStationsForLine(UUID lineId) {
            Map<UUID, MetroStation> map = stationsByLine.get(lineId);
            if (map == null) {
                map = new LinkedHashMap<UUID, MetroStation>();
                if (base != null) {
                    List<MetroStation> existing = base.stationsByLine.get(lineId);
                    if (existing != null) {
                        for (MetroStation s : existing) {
                            map.put(s.id(), s);
                        }
                    }
                }
                stationsByLine.put(lineId, map);
            }
            return map;
        }

        private Map<String, MetroStation> mutableStationNamesForLine(UUID lineId) {
            Map<String, MetroStation> map = stationByLineAndName.get(lineId);
            if (map == null) {
                map = new HashMap<String, MetroStation>();
                if (base != null) {
                    Map<String, MetroStation> existing = base.stationByLineAndName.get(lineId);
                    if (existing != null) {
                        map.putAll(existing);
                    }
                }
                stationByLineAndName.put(lineId, map);
            }
            return map;
        }

        private Map<UUID, MetroPlatform> mutablePlatformsForStation(UUID stationId) {
            Map<UUID, MetroPlatform> map = platformsByStation.get(stationId);
            if (map == null) {
                map = new LinkedHashMap<UUID, MetroPlatform>();
                if (base != null) {
                    List<MetroPlatform> existing = base.platformsByStation.get(stationId);
                    if (existing != null) {
                        for (MetroPlatform p : existing) {
                            map.put(p.id(), p);
                        }
                    }
                }
                platformsByStation.put(stationId, map);
            }
            return map;
        }

        private Map<UUID, MetroRouter> mutableRoutersForLine(UUID lineId) {
            Map<UUID, MetroRouter> map = routersByLine.get(lineId);
            if (map == null) {
                map = new LinkedHashMap<UUID, MetroRouter>();
                if (base != null) {
                    List<MetroRouter> existing = base.routersByLine.get(lineId);
                    if (existing != null) {
                        for (MetroRouter r : existing) {
                            map.put(r.id(), r);
                        }
                    }
                }
                routersByLine.put(lineId, map);
            }
            return map;
        }

        State build() {
            List<MetroLine> orderedLines = new ArrayList<MetroLine>(linesById.values());
            Collections.sort(orderedLines, LINE_BY_NAME_COMPARATOR);

            Map<UUID, List<MetroStation>> finalStationsByLine = base == null
                    ? new HashMap<UUID, List<MetroStation>>()
                    : new HashMap<UUID, List<MetroStation>>(base.stationsByLine);
            Map<UUID, Map<String, MetroStation>> finalStationByLineAndName = base == null
                    ? new HashMap<UUID, Map<String, MetroStation>>()
                    : new HashMap<UUID, Map<String, MetroStation>>(base.stationByLineAndName);
            for (UUID lineId : dirtyLineStations) {
                Map<UUID, MetroStation> map = stationsByLine.get(lineId);
                if (map == null || map.isEmpty()) {
                    finalStationsByLine.remove(lineId);
                    finalStationByLineAndName.remove(lineId);
                } else {
                    List<MetroStation> sorted = new ArrayList<MetroStation>(map.values());
                    Collections.sort(sorted, STATION_BY_INDEX_COMPARATOR);
                    finalStationsByLine.put(lineId, Collections.unmodifiableList(sorted));
                    Map<String, MetroStation> names = stationByLineAndName.get(lineId);
                    finalStationByLineAndName.put(
                            lineId, Collections.unmodifiableMap(new HashMap<String, MetroStation>(names)));
                }
            }

            Map<UUID, List<MetroPlatform>> finalPlatformsByStation = base == null
                    ? new HashMap<UUID, List<MetroPlatform>>()
                    : new HashMap<UUID, List<MetroPlatform>>(base.platformsByStation);
            for (UUID stationId : dirtyStationPlatforms) {
                Map<UUID, MetroPlatform> map = platformsByStation.get(stationId);
                if (map == null || map.isEmpty()) {
                    finalPlatformsByStation.remove(stationId);
                } else {
                    List<MetroPlatform> sorted = new ArrayList<MetroPlatform>(map.values());
                    Collections.sort(sorted, PLATFORM_BY_TAG_COMPARATOR);
                    finalPlatformsByStation.put(stationId, Collections.unmodifiableList(sorted));
                }
            }

            Map<UUID, List<MetroRouter>> finalRoutersByLine = base == null
                    ? new HashMap<UUID, List<MetroRouter>>()
                    : new HashMap<UUID, List<MetroRouter>>(base.routersByLine);
            for (UUID lineId : dirtyLineRouters) {
                Map<UUID, MetroRouter> map = routersByLine.get(lineId);
                if (map == null || map.isEmpty()) {
                    finalRoutersByLine.remove(lineId);
                } else {
                    List<MetroRouter> sorted = new ArrayList<MetroRouter>(map.values());
                    Collections.sort(sorted, ROUTER_BY_TAG_COMPARATOR);
                    finalRoutersByLine.put(lineId, Collections.unmodifiableList(sorted));
                }
            }

            Map<UUID, Map<Long, Set<BlockPos>>> finalChunkIndex;
            Map<UUID, Set<Long>> finalPackedIndex;
            Map<UUID, Set<Long>> finalPackedSignIndex;
            Map<UUID, Set<Long>> finalPackedSupportIndex;
            if (!spatialDirty && base != null) {
                finalChunkIndex = base.metroPositionsByChunk;
                finalPackedIndex = base.packedPositionsByWorld;
                finalPackedSignIndex = base.packedSignPositionsByWorld;
                finalPackedSupportIndex = base.packedSupportPositionsByWorld;
            } else {
                Map<UUID, Map<Long, Set<BlockPos>>> mutableChunks = new HashMap<UUID, Map<Long, Set<BlockPos>>>();
                Map<UUID, Set<Long>> mutablePacked = new HashMap<UUID, Set<Long>>();
                Map<UUID, Set<Long>> mutablePackedSigns = new HashMap<UUID, Set<Long>>();
                Map<UUID, Set<Long>> mutablePackedSupports = new HashMap<UUID, Set<Long>>();
                for (MetroPlatform platform : platformBySignPos.values()) {
                    BlockPos pos = platform.signPos();
                    addSpatial(mutableChunks, mutablePacked, pos);
                    addPacked(mutablePackedSigns, pos);
                    Direction facing = platform.signFacing();
                    if (facing != null && facing.isCardinal()) {
                        addPacked(mutablePackedSupports, pos.relative(facing.opposite()));
                    } else {
                        addPacked(mutablePackedSupports, pos.up(1));
                    }
                }
                for (BlockPos pos : platformByRailPos.keySet()) {
                    addSpatial(mutableChunks, mutablePacked, pos);
                }
                for (MetroRouter router : routerBySignPos.values()) {
                    BlockPos pos = router.signPos();
                    addSpatial(mutableChunks, mutablePacked, pos);
                    addPacked(mutablePackedSigns, pos);
                    Direction facing = router.facing();
                    if (facing != null && facing.isCardinal()) {
                        addPacked(mutablePackedSupports, pos.relative(facing.opposite()));
                    }
                }
                Map<UUID, Map<Long, Set<BlockPos>>> frozenChunks = new HashMap<UUID, Map<Long, Set<BlockPos>>>();
                for (Map.Entry<UUID, Map<Long, Set<BlockPos>>> worldEntry : mutableChunks.entrySet()) {
                    Map<Long, Set<BlockPos>> perChunk = new HashMap<Long, Set<BlockPos>>();
                    for (Map.Entry<Long, Set<BlockPos>> chunkEntry : worldEntry.getValue().entrySet()) {
                        perChunk.put(chunkEntry.getKey(), Collections.unmodifiableSet(chunkEntry.getValue()));
                    }
                    frozenChunks.put(worldEntry.getKey(), Collections.unmodifiableMap(perChunk));
                }
                finalChunkIndex = Collections.unmodifiableMap(frozenChunks);
                finalPackedIndex = freezePacked(mutablePacked);
                finalPackedSignIndex = freezePacked(mutablePackedSigns);
                finalPackedSupportIndex = freezePacked(mutablePackedSupports);
            }

            Map<UUID, PackedPosMap<MetroPlatform>> finalPlatformByPackedRail;
            if (!spatialDirty && dirtyStationPlatforms.isEmpty() && base != null) {
                finalPlatformByPackedRail = base.platformByPackedRailPos;
            } else {
                finalPlatformByPackedRail = buildPackedByWorld(platformByRailPos);
            }

            Map<UUID, PackedPosMap<MetroRouter>> finalRouterByPackedSign;
            if (!spatialDirty && dirtyLineRouters.isEmpty() && base != null) {
                finalRouterByPackedSign = base.routerByPackedSignPos;
            } else {
                finalRouterByPackedSign = buildPackedByWorld(routerBySignPos);
            }

            return new State(
                    Collections.unmodifiableMap(linesById),
                    Collections.unmodifiableMap(lineByName),
                    Collections.unmodifiableList(orderedLines),
                    Collections.unmodifiableMap(stationsById),
                    Collections.unmodifiableMap(finalStationsByLine),
                    Collections.unmodifiableMap(finalStationByLineAndName),
                    Collections.unmodifiableMap(platformsById),
                    Collections.unmodifiableMap(finalPlatformsByStation),
                    Collections.unmodifiableMap(platformBySignPos),
                    Collections.unmodifiableMap(platformByRailPos),
                    finalPlatformByPackedRail,
                    Collections.unmodifiableMap(routersById),
                    Collections.unmodifiableMap(finalRoutersByLine),
                    Collections.unmodifiableMap(routerBySignPos),
                    finalRouterByPackedSign,
                    finalChunkIndex,
                    finalPackedIndex,
                    finalPackedSignIndex,
                    finalPackedSupportIndex);
        }

        private static <V> Map<UUID, PackedPosMap<V>> buildPackedByWorld(Map<BlockPos, V> source) {
            if (source.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<UUID, List<Map.Entry<BlockPos, V>>> grouped =
                    new HashMap<UUID, List<Map.Entry<BlockPos, V>>>();
            for (Map.Entry<BlockPos, V> entry : source.entrySet()) {
                UUID worldId = entry.getKey().worldId();
                List<Map.Entry<BlockPos, V>> list = grouped.get(worldId);
                if (list == null) {
                    list = new ArrayList<Map.Entry<BlockPos, V>>();
                    grouped.put(worldId, list);
                }
                list.add(entry);
            }
            Map<UUID, PackedPosMap<V>> result = new HashMap<UUID, PackedPosMap<V>>(grouped.size());
            for (Map.Entry<UUID, List<Map.Entry<BlockPos, V>>> entry : grouped.entrySet()) {
                result.put(entry.getKey(), PackedPosMap.build(entry.getValue()));
            }
            return Collections.unmodifiableMap(result);
        }

        private static Map<UUID, Set<Long>> freezePacked(Map<UUID, Set<Long>> mutable) {
            Map<UUID, Set<Long>> frozen = new HashMap<UUID, Set<Long>>(mutable.size());
            for (Map.Entry<UUID, Set<Long>> entry : mutable.entrySet()) {
                frozen.put(entry.getKey(), Collections.unmodifiableSet(entry.getValue()));
            }
            return Collections.unmodifiableMap(frozen);
        }

        private static void addPacked(Map<UUID, Set<Long>> packedIndex, BlockPos pos) {
            UUID worldId = pos.worldId();
            Set<Long> packedSet = packedIndex.get(worldId);
            if (packedSet == null) {
                packedSet = new HashSet<Long>();
                packedIndex.put(worldId, packedSet);
            }
            packedSet.add(Long.valueOf(pos.packed()));
        }

        private static void addSpatial(
                Map<UUID, Map<Long, Set<BlockPos>>> chunkIndex,
                Map<UUID, Set<Long>> packedIndex,
                BlockPos pos) {
            UUID worldId = pos.worldId();
            Map<Long, Set<BlockPos>> byChunk = chunkIndex.get(worldId);
            if (byChunk == null) {
                byChunk = new HashMap<Long, Set<BlockPos>>();
                chunkIndex.put(worldId, byChunk);
            }
            Long ck = Long.valueOf(pos.chunkKey());
            Set<BlockPos> set = byChunk.get(ck);
            if (set == null) {
                set = new HashSet<BlockPos>();
                byChunk.put(ck, set);
            }
            set.add(pos);
            addPacked(packedIndex, pos);
        }
    }

    /**
     * Compact immutable open-addressed primitive {@code long -> V} map keyed by
     * {@link BlockPos#pack(int, int, int)} for zero-allocation hot-path lookups.
     */
    private static final class PackedPosMap<V> {
        private final long[] keys;
        private final Object[] values;
        private final int mask;
        private final V zeroValue;
        final boolean hasCollision;

        private PackedPosMap(long[] keys, Object[] values, V zeroValue, boolean hasCollision) {
            this.keys = keys;
            this.values = values;
            this.mask = keys.length - 1;
            this.zeroValue = zeroValue;
            this.hasCollision = hasCollision;
        }

        static <V> PackedPosMap<V> build(List<Map.Entry<BlockPos, V>> entries) {
            int size = entries.size();
            int capacity = 4;
            int minCap = Math.max(4, size * 2 + 1);
            while (capacity < minCap) {
                capacity <<= 1;
            }
            long[] keys = new long[capacity];
            Object[] values = new Object[capacity];
            int mask = capacity - 1;
            V zeroVal = null;
            boolean hasZero = false;
            boolean collision = false;

            for (int i = 0; i < size; i++) {
                Map.Entry<BlockPos, V> entry = entries.get(i);
                long packed = entry.getKey().packed();
                V val = entry.getValue();
                if (packed == 0L) {
                    if (hasZero) {
                        collision = true;
                    } else {
                        hasZero = true;
                        zeroVal = val;
                    }
                    continue;
                }
                int slot = mix(packed) & mask;
                while (true) {
                    long existing = keys[slot];
                    if (existing == 0L) {
                        keys[slot] = packed;
                        values[slot] = val;
                        break;
                    }
                    if (existing == packed) {
                        collision = true;
                        break;
                    }
                    slot = (slot + 1) & mask;
                }
            }
            return new PackedPosMap<V>(keys, values, zeroVal, collision);
        }

        @SuppressWarnings("unchecked")
        V get(long packedKey) {
            if (packedKey == 0L) {
                return zeroValue;
            }
            int slot = mix(packedKey) & mask;
            while (true) {
                long k = keys[slot];
                if (k == 0L) {
                    return null;
                }
                if (k == packedKey) {
                    return (V) values[slot];
                }
                slot = (slot + 1) & mask;
            }
        }

        PackedPosMap<V> withReplacedValue(long packedKey, V expectedOld, V replacement) {
            if (packedKey == 0L) {
                if (zeroValue != null && zeroValue.equals(expectedOld)) {
                    return new PackedPosMap<V>(keys, values, replacement, hasCollision);
                }
                return this;
            }
            int slot = mix(packedKey) & mask;
            while (true) {
                long k = keys[slot];
                if (k == 0L) {
                    return this;
                }
                if (k == packedKey) {
                    if (values[slot] != null && values[slot].equals(expectedOld)) {
                        Object[] nextValues = values.clone();
                        nextValues[slot] = replacement;
                        return new PackedPosMap<V>(keys, nextValues, zeroValue, hasCollision);
                    }
                    return this;
                }
                slot = (slot + 1) & mask;
            }
        }

        private static int mix(long key) {
            long h = key * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32));
        }
    }
}
