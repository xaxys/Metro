package com.github.xaxys.metro.runtime;

import java.util.Objects;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Minecart;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.PlatformBound;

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
        return lastBlockPos;
    }

    public void setLastBlockPos(BlockPos lastBlockPos) {
        this.lastBlockPos = lastBlockPos;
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
        this.lastBlockPos = initialBlockPos;
        this.lastWatchdogLocation = initialLocation == null ? null : initialLocation.clone();
        this.stallTicks = 0;
        cancelIdleTimeout();
    }

    /** Marks the trip as arrived at {@code platformId}. */
    public void markArrived(UUID platformId) {
        this.arrived = true;
        this.arrivedPlatformId = platformId;
        this.currentDirection = null;
        this.stallTicks = 0;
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
