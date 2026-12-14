package com.github.xaxys.metro.runtime;

import java.util.Objects;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Minecart;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RailShape;

/**
 * Main-thread mutable runtime state of a single Metro-managed minecart.
 */
public final class ActiveTrip {

    private final UUID cartId;
    private final Minecart cart;
    private final UUID lineId;
    private final UUID originStationId;
    private final UUID originPlatformId;
    private final PlatformBound originBound;
    private final UUID destStationId;
    private final Direction launchDirection;
    private final long spawnedAtMillis;
    private final UUID spawnerId;

    private BoardingDecision pendingBoardingDecision;
    private boolean started;
    private boolean arrived;
    private boolean ended;
    private boolean autoBoarding;
    private boolean snapping;
    private UUID riderId;
    private UUID waitingPlatformId;
    private UUID arrivedPlatformId;
    private UUID lastAnnouncedStationId;
    private Direction currentDirection;
    private BlockPos lastBlockPos;
    private Location lastWatchdogLocation;
    private int stallTicks;
    private long lastStallCountedTick;
    private SchedulerAdapter.ScheduledHandle idleTimeoutHandle;

    // Hot-path VehicleMoveEvent primitive caches (zero allocations on steady ticks).
    private boolean hasProcessedBlock;
    private UUID lastProcessedWorldId;
    private int lastProcessedBlockX;
    private int lastProcessedBlockY;
    private int lastProcessedBlockZ;
    private boolean cachedPoweredBoost;
    private boolean cachedDiagonalBoost;
    private double cachedTargetSpeed;
    private double cachedLineSpeed;

    private boolean hasBoundaryBlock;
    private UUID lastBoundaryWorldId;
    private int lastBoundaryX;
    private int lastBoundaryY;
    private int lastBoundaryZ;

    private boolean lookaheadCached;
    private UUID lookaheadWorldId;
    private int lookaheadRailX;
    private int lookaheadRailY;
    private int lookaheadRailZ;
    private Direction lookaheadDirection;
    private RailShape lookaheadShape;
    private int lookaheadFlatLength;
    private int lookaheadMax;
    private int lookaheadDestIndex;
    private long lookaheadTopologyVersion;

    public ActiveTrip(
            Minecart cart,
            UUID lineId,
            UUID originStationId,
            UUID originPlatformId,
            PlatformBound originBound,
            UUID destStationId,
            Direction launchDirection,
            long spawnedAtMillis) {
        this(
                cart,
                lineId,
                originStationId,
                originPlatformId,
                originBound,
                destStationId,
                launchDirection,
                spawnedAtMillis,
                null,
                null);
    }

    public ActiveTrip(
            Minecart cart,
            UUID lineId,
            UUID originStationId,
            UUID originPlatformId,
            PlatformBound originBound,
            UUID destStationId,
            Direction launchDirection,
            long spawnedAtMillis,
            UUID spawnerId,
            BoardingDecision pendingBoardingDecision) {
        this.cart = Objects.requireNonNull(cart, "cart");
        this.cartId = Objects.requireNonNull(cart.getUniqueId(), "cartId");
        this.lineId = Objects.requireNonNull(lineId, "lineId");
        this.originStationId = Objects.requireNonNull(originStationId, "originStationId");
        this.originPlatformId = Objects.requireNonNull(originPlatformId, "originPlatformId");
        this.originBound = Objects.requireNonNull(originBound, "originBound");
        this.destStationId = Objects.requireNonNull(destStationId, "destStationId");
        this.launchDirection = Objects.requireNonNull(launchDirection, "launchDirection");
        this.spawnedAtMillis = spawnedAtMillis;
        this.spawnerId = spawnerId;
        this.pendingBoardingDecision = pendingBoardingDecision;
        this.waitingPlatformId = originPlatformId;
        this.lastAnnouncedStationId = originStationId;
        this.lastStallCountedTick = -1L;
        this.idleTimeoutHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
    }

    public UUID cartId() {
        return cartId;
    }

    public Minecart cart() {
        return cart;
    }

    public UUID lineId() {
        return lineId;
    }

    public UUID originStationId() {
        return originStationId;
    }

    public UUID originPlatformId() {
        return originPlatformId;
    }

    public PlatformBound originBound() {
        return originBound;
    }

    public UUID destStationId() {
        return destStationId;
    }

    public Direction launchDirection() {
        return launchDirection;
    }

    public long spawnedAtMillis() {
        return spawnedAtMillis;
    }

    /** UUID of the player who spawned this waiting cart, or {@code null} if unspecified. */
    public UUID spawnerId() {
        return spawnerId;
    }

    /**
     * Atomically detaches and returns the pending {@link BoardingDecision} if the trip has not
     * started yet, so unstarted waiting carts can refund fares exactly once.
     */
    BoardingDecision takePendingBoardingIfUnstarted() {
        if (started) {
            return null;
        }
        BoardingDecision pending = this.pendingBoardingDecision;
        this.pendingBoardingDecision = null;
        return pending;
    }

    public boolean isStarted() {
        return started;
    }

    public boolean isArrived() {
        return arrived;
    }

    public boolean isEnded() {
        return ended;
    }

    public boolean isAutoBoarding() {
        return autoBoarding;
    }

    public void setAutoBoarding(boolean autoBoarding) {
        this.autoBoarding = autoBoarding;
    }

    public boolean isSnapping() {
        return snapping;
    }

    public void setSnapping(boolean snapping) {
        this.snapping = snapping;
    }

    public UUID riderId() {
        return riderId;
    }

    public UUID waitingPlatformId() {
        return waitingPlatformId;
    }

    public UUID arrivedPlatformId() {
        return arrivedPlatformId;
    }

    public UUID lastAnnouncedStationId() {
        return lastAnnouncedStationId;
    }

    public void setLastAnnouncedStationId(UUID stationId) {
        this.lastAnnouncedStationId = stationId;
    }

    public Direction currentDirection() {
        return currentDirection;
    }

    public void setCurrentDirection(Direction currentDirection) {
        this.currentDirection = currentDirection;
    }

    public BlockPos lastBlockPos() {
        if (lastBlockPos == null && hasBoundaryBlock && lastBoundaryWorldId != null) {
            lastBlockPos = new BlockPos(lastBoundaryWorldId, lastBoundaryX, lastBoundaryY, lastBoundaryZ);
        }
        return lastBlockPos;
    }

    public void setLastBlockPos(BlockPos lastBlockPos) {
        this.lastBlockPos = lastBlockPos;
        if (lastBlockPos != null) {
            this.hasBoundaryBlock = true;
            this.lastBoundaryWorldId = lastBlockPos.worldId();
            this.lastBoundaryX = lastBlockPos.x();
            this.lastBoundaryY = lastBlockPos.y();
            this.lastBoundaryZ = lastBlockPos.z();
        } else {
            this.hasBoundaryBlock = false;
            this.lastBoundaryWorldId = null;
        }
    }

    boolean matchesLastBoundaryBlock(UUID worldId, int x, int y, int z) {
        return hasBoundaryBlock
                && lastBoundaryX == x
                && lastBoundaryY == y
                && lastBoundaryZ == z
                && worldId != null
                && worldId.equals(lastBoundaryWorldId);
    }

    void setLastBoundaryBlock(UUID worldId, int x, int y, int z) {
        this.lastBlockPos = null;
        this.hasBoundaryBlock = worldId != null;
        this.lastBoundaryWorldId = worldId;
        this.lastBoundaryX = x;
        this.lastBoundaryY = y;
        this.lastBoundaryZ = z;
    }

    boolean matchesProcessedBlock(UUID worldId, int x, int y, int z) {
        return hasProcessedBlock
                && lastProcessedBlockX == x
                && lastProcessedBlockY == y
                && lastProcessedBlockZ == z
                && worldId != null
                && worldId.equals(lastProcessedWorldId);
    }

    void recordProcessedBlock(
            UUID worldId,
            int x,
            int y,
            int z,
            boolean poweredBoost,
            double targetSpeed,
            double lineSpeed) {
        recordProcessedBlock(worldId, x, y, z, poweredBoost, false, targetSpeed, lineSpeed);
    }

    void recordProcessedBlock(
            UUID worldId,
            int x,
            int y,
            int z,
            boolean poweredBoost,
            boolean diagonalBoost,
            double targetSpeed,
            double lineSpeed) {
        this.hasProcessedBlock = worldId != null;
        this.lastProcessedWorldId = worldId;
        this.lastProcessedBlockX = x;
        this.lastProcessedBlockY = y;
        this.lastProcessedBlockZ = z;
        this.cachedPoweredBoost = poweredBoost;
        this.cachedDiagonalBoost = poweredBoost && diagonalBoost;
        this.cachedTargetSpeed = targetSpeed;
        this.cachedLineSpeed = lineSpeed;
    }

    boolean hasCachedPoweredBoost() {
        return cachedPoweredBoost;
    }

    boolean hasCachedDiagonalBoost() {
        return cachedDiagonalBoost;
    }

    double cachedTargetSpeed() {
        return cachedTargetSpeed;
    }

    double cachedLineSpeed() {
        return cachedLineSpeed;
    }

    void invalidateProcessedBlock() {
        this.hasProcessedBlock = false;
        this.cachedPoweredBoost = false;
        this.cachedDiagonalBoost = false;
    }

    /**
     * Checks whether the cached straightaway lookahead can be advanced incrementally to
     * {@code (worldId, railX, railY, railZ)} along {@code dir}. Returns the strictly positive step
     * count {@code 1..lookaheadFlatLength} when reusable, or {@code -1} on cache miss.
     */
    int tryComputeCachedLookaheadSteps(
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Direction dir,
            RailShape shape,
            int maxLookahead,
            int destIndex,
            long topologyVersion) {
        if (!lookaheadCached
                || dir != lookaheadDirection
                || shape != lookaheadShape
                || maxLookahead != lookaheadMax
                || destIndex != lookaheadDestIndex
                || topologyVersion != lookaheadTopologyVersion
                || worldId == null
                || !worldId.equals(lookaheadWorldId)) {
            return -1;
        }
        int dx = dir.dx();
        int dy = dir.dy();
        int dz = dir.dz();
        int steps;
        if (dx != 0) {
            int diff = railX - lookaheadRailX;
            steps = dx > 0 ? diff : -diff;
        } else if (dz != 0) {
            int diff = railZ - lookaheadRailZ;
            steps = dz > 0 ? diff : -diff;
        } else {
            return -1;
        }
        if (steps < 1 || steps > lookaheadFlatLength) {
            return -1;
        }
        if (lookaheadRailX + steps * dx != railX
                || lookaheadRailY + steps * dy != railY
                || lookaheadRailZ + steps * dz != railZ) {
            return -1;
        }
        return steps;
    }

    int cachedLookaheadFlatLength() {
        return lookaheadFlatLength;
    }

    void cacheLookahead(
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Direction dir,
            RailShape shape,
            int flatLength,
            int maxLookahead,
            int destIndex,
            long topologyVersion) {
        this.lookaheadCached = worldId != null && dir != null && shape != null;
        this.lookaheadWorldId = worldId;
        this.lookaheadRailX = railX;
        this.lookaheadRailY = railY;
        this.lookaheadRailZ = railZ;
        this.lookaheadDirection = dir;
        this.lookaheadShape = shape;
        this.lookaheadFlatLength = flatLength;
        this.lookaheadMax = maxLookahead;
        this.lookaheadDestIndex = destIndex;
        this.lookaheadTopologyVersion = topologyVersion;
    }

    void invalidateLookaheadCache() {
        this.lookaheadCached = false;
    }

    public Location lastWatchdogLocation() {
        return lastWatchdogLocation;
    }

    public void setLastWatchdogLocation(Location location) {
        this.lastWatchdogLocation = location == null ? null : location.clone();
    }

    public int stallTicks() {
        return stallTicks;
    }

    public void resetStall() {
        this.stallTicks = 0;
    }

    /**
     * Increments the stall counter once per watchdog tick (or on direct move calls when no
     * repeating watchdog tick has occurred yet).
     */
    public int recordStallObservation(long watchdogTick) {
        if (watchdogTick > 0L) {
            if (lastStallCountedTick == watchdogTick) {
                return stallTicks;
            }
            lastStallCountedTick = watchdogTick;
        }
        stallTicks++;
        return stallTicks;
    }

    public void setIdleTimeoutHandle(SchedulerAdapter.ScheduledHandle handle) {
        this.idleTimeoutHandle = handle == null ? SchedulerAdapter.ScheduledHandle.NO_OP : handle;
    }

    public void cancelIdleTimeout() {
        SchedulerAdapter.ScheduledHandle handle = this.idleTimeoutHandle;
        this.idleTimeoutHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
        if (handle != null) {
            handle.cancel();
        }
    }

    /** Marks the trip as started with {@code riderId} and clears the waiting platform slot. */
    public void markStarted(UUID riderId, BlockPos initialBlockPos, Location initialLocation) {
        this.started = true;
        this.pendingBoardingDecision = null;
        this.riderId = Objects.requireNonNull(riderId, "riderId");
        this.waitingPlatformId = null;
        this.currentDirection = launchDirection;
        setLastBlockPos(initialBlockPos);
        this.lastWatchdogLocation = initialLocation == null ? null : initialLocation.clone();
        this.stallTicks = 0;
        invalidateProcessedBlock();
        invalidateLookaheadCache();
        cancelIdleTimeout();
    }

    /** Marks the trip as arrived at {@code platformId}. */
    public void markArrived(UUID platformId) {
        this.arrived = true;
        this.arrivedPlatformId = platformId;
        this.currentDirection = null;
        this.stallTicks = 0;
        invalidateProcessedBlock();
        invalidateLookaheadCache();
    }

    /** Marks the trip as ended (idempotent). Returns true on the first transition to ended. */
    public boolean markEnded() {
        if (ended) {
            return false;
        }
        ended = true;
        cancelIdleTimeout();
        return true;
    }
}
