package com.github.xaxys.metro.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable metro line. The registry swaps instances on change ({@code withX} copy methods).
 * <p>
 * The constructor only checks structural invariants (non-null, finite positive speed); user input
 * must additionally pass {@link NameRules#checkLineName(String)} and {@link #checkSpeed(double, double)}.
 */
public final class MetroLine {

    public static final double DEFAULT_SPEED = 0.4;
    public static final double MIN_SPEED = 0.1;
    public static final double DEFAULT_MAX_SPEED = 2.0;

    private final UUID id;
    private final String name;
    private final LineMode mode;
    private final double speed;
    private final UUID creatorUuid;

    public MetroLine(UUID id, String name, LineMode mode, double speed, UUID creatorUuid) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.mode = Objects.requireNonNull(mode, "mode");
        if (name.isEmpty()) {
            throw new MetroException(ErrorCode.LINE_NAME_EMPTY, name);
        }
        if (Double.isNaN(speed) || Double.isInfinite(speed)) {
            throw new MetroException(ErrorCode.SPEED_NOT_FINITE, speed);
        }
        if (speed <= 0) {
            throw new MetroException(ErrorCode.SPEED_TOO_LOW, speed, MIN_SPEED);
        }
        this.speed = speed;
        this.creatorUuid = creatorUuid;
    }

    /**
     * Returns the error of a user-supplied speed, or null when {@code MIN_SPEED <= speed <= maxSpeed}.
     */
    public static ErrorCode checkSpeed(double speed, double maxSpeed) {
        if (Double.isNaN(speed) || Double.isInfinite(speed)) {
            return ErrorCode.SPEED_NOT_FINITE;
        }
        if (speed < MIN_SPEED) {
            return ErrorCode.SPEED_TOO_LOW;
        }
        if (speed > maxSpeed) {
            return ErrorCode.SPEED_TOO_HIGH;
        }
        return null;
    }

    /**
     * Validates a user-supplied speed against {@code [MIN_SPEED, maxSpeed]}, throwing a
     * {@link MetroException} with the exact positional arguments for the error template.
     */
    public static double requireSpeed(double speed, double maxSpeed) {
        if (Double.isNaN(speed) || Double.isInfinite(speed)) {
            throw new MetroException(ErrorCode.SPEED_NOT_FINITE, Double.valueOf(speed));
        }
        if (speed < MIN_SPEED) {
            throw new MetroException(ErrorCode.SPEED_TOO_LOW, Double.valueOf(speed), Double.valueOf(MIN_SPEED));
        }
        if (speed > maxSpeed) {
            throw new MetroException(ErrorCode.SPEED_TOO_HIGH, Double.valueOf(speed), Double.valueOf(maxSpeed));
        }
        return speed;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    /**
     * Case-insensitive lookup key of the name.
     */
    public String nameKey() {
        return NameRules.lineKey(name);
    }

    public LineMode mode() {
        return mode;
    }

    public double speed() {
        return speed;
    }

    /**
     * Player who created the line, or null (legacy data, console).
     */
    public UUID creatorUuid() {
        return creatorUuid;
    }

    public boolean isCreator(UUID playerId) {
        return creatorUuid != null && creatorUuid.equals(playerId);
    }

    public MetroLine withName(String newName) {
        return new MetroLine(id, newName, mode, speed, creatorUuid);
    }

    public MetroLine withMode(LineMode newMode) {
        return new MetroLine(id, name, newMode, speed, creatorUuid);
    }

    public MetroLine withSpeed(double newSpeed) {
        return new MetroLine(id, name, mode, newSpeed, creatorUuid);
    }

    public MetroLine withCreator(UUID newCreator) {
        return new MetroLine(id, name, mode, speed, newCreator);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MetroLine)) {
            return false;
        }
        MetroLine other = (MetroLine) o;
        return id.equals(other.id)
                && name.equals(other.name)
                && mode == other.mode
                && Double.compare(speed, other.speed) == 0
                && Objects.equals(creatorUuid, other.creatorUuid);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, mode, speed, creatorUuid);
    }

    @Override
    public String toString() {
        return String.format("MetroLine{id=%s, name=%s, mode=%s, speed=%s, creator=%s}",
                id, name, mode, speed, creatorUuid);
    }
}
