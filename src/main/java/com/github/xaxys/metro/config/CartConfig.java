package com.github.xaxys.metro.config;

import java.util.Objects;

/**
 * Immutable minecart physics, lifecycle and announcement settings from {@code config.yml}.
 */
public final class CartConfig {

    public enum AnnounceMode {
        TITLE,
        ACTIONBAR,
        NONE
    }

    public static final double MIN_SPEED = 0.1;
    public static final double MAX_ALLOWED_SPEED = 10.0;
    public static final double DEFAULT_SPEED = 0.4;
    public static final double DEFAULT_MAX_SPEED = 2.0;
    public static final double DEFAULT_ASCENDING_MAX_SPEED = 0.6;
    public static final double DEFAULT_DESCENDING_MAX_SPEED = 1.2;
    public static final int DEFAULT_ADJUST_LENGTH = 12;
    public static final int DEFAULT_BUFFER_LENGTH = 3;
    public static final int DEFAULT_IDLE_TIMEOUT_SECONDS = 15;
    public static final int DEFAULT_STALL_TIMEOUT_TICKS = 40;
    public static final boolean DEFAULT_AUTO_BOARD = false;
    public static final AnnounceMode DEFAULT_ANNOUNCE_MODE = AnnounceMode.ACTIONBAR;

    private final double defaultSpeed;
    private final double maxSpeed;
    private final double ascendingMaxSpeed;
    private final double descendingMaxSpeed;
    private final int adjustLength;
    private final int bufferLength;
    private final int idleTimeoutSeconds;
    private final int stallTimeoutTicks;
    private final boolean autoBoard;
    private final AnnounceMode announceMode;

    public CartConfig(
            double defaultSpeed,
            double maxSpeed,
            double ascendingMaxSpeed,
            double descendingMaxSpeed,
            int adjustLength,
            int bufferLength,
            int idleTimeoutSeconds,
            int stallTimeoutTicks,
            boolean autoBoard,
            AnnounceMode announceMode) {
        this.defaultSpeed = defaultSpeed;
        this.maxSpeed = maxSpeed;
        this.ascendingMaxSpeed = ascendingMaxSpeed;
        this.descendingMaxSpeed = descendingMaxSpeed;
        this.adjustLength = adjustLength;
        this.bufferLength = bufferLength;
        this.idleTimeoutSeconds = idleTimeoutSeconds;
        this.stallTimeoutTicks = stallTimeoutTicks;
        this.autoBoard = autoBoard;
        this.announceMode = Objects.requireNonNull(announceMode, "announceMode");
    }

    public static CartConfig defaults() {
        return new CartConfig(
                DEFAULT_SPEED,
                DEFAULT_MAX_SPEED,
                DEFAULT_ASCENDING_MAX_SPEED,
                DEFAULT_DESCENDING_MAX_SPEED,
                DEFAULT_ADJUST_LENGTH,
                DEFAULT_BUFFER_LENGTH,
                DEFAULT_IDLE_TIMEOUT_SECONDS,
                DEFAULT_STALL_TIMEOUT_TICKS,
                DEFAULT_AUTO_BOARD,
                DEFAULT_ANNOUNCE_MODE);
    }

    public double minSpeed() {
        return MIN_SPEED;
    }

    public double defaultSpeed() {
        return defaultSpeed;
    }

    public double maxSpeed() {
        return maxSpeed;
    }

    public double ascendingMaxSpeed() {
        return ascendingMaxSpeed;
    }

    public double descendingMaxSpeed() {
        return descendingMaxSpeed;
    }

    public int adjustLength() {
        return adjustLength;
    }

    public int bufferLength() {
        return bufferLength;
    }

    public int idleTimeoutSeconds() {
        return idleTimeoutSeconds;
    }

    public int stallTimeoutTicks() {
        return stallTimeoutTicks;
    }

    public boolean autoBoard() {
        return autoBoard;
    }

    public AnnounceMode announceMode() {
        return announceMode;
    }
}
