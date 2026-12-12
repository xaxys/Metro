package com.github.xaxys.metro.state;

import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;

/**
 * Immutable thread-safe snapshot of a player's active trip, published into {@link RegistrySnapshot}
 * for async readers such as PlaceholderAPI (spec 3, 7).
 */
public final class TripSnapshot {

    private final UUID lineId;
    private final String lineName;
    private final LineMode lineMode;
    private final String originStationName;
    private final String destinationStationName;
    private final String currentStationName;
    private final String nextStationName;
    private final Direction direction;
    private final double speed;

    public TripSnapshot(
            UUID lineId,
            String lineName,
            LineMode lineMode,
            String originStationName,
            String destinationStationName,
            String currentStationName,
            String nextStationName,
            Direction direction,
            double speed) {
        this.lineId = Objects.requireNonNull(lineId, "lineId");
        this.lineName = Objects.requireNonNull(lineName, "lineName");
        this.lineMode = Objects.requireNonNull(lineMode, "lineMode");
        this.originStationName = Objects.requireNonNull(originStationName, "originStationName");
        this.destinationStationName = Objects.requireNonNull(destinationStationName, "destinationStationName");
        this.currentStationName = currentStationName;
        this.nextStationName = nextStationName;
        this.direction = direction;
        this.speed = speed;
    }

    public UUID lineId() {
        return lineId;
    }

    public String lineName() {
        return lineName;
    }

    public LineMode lineMode() {
        return lineMode;
    }

    public String originStationName() {
        return originStationName;
    }

    public String destinationStationName() {
        return destinationStationName;
    }

    /**
     * Last passed or origin station name (nullable if not yet associated).
     */
    public String currentStationName() {
        return currentStationName;
    }

    /**
     * Next expected station name along the line, or {@code null} if none/unknown.
     */
    public String nextStationName() {
        return nextStationName;
    }

    /**
     * Current travel direction, or {@code null} when stationary.
     */
    public Direction direction() {
        return direction;
    }

    public double speed() {
        return speed;
    }

    public TripSnapshot withProgress(String newCurrentStation, String newNextStation, Direction newDirection) {
        return new TripSnapshot(
                lineId,
                lineName,
                lineMode,
                originStationName,
                destinationStationName,
                newCurrentStation,
                newNextStation,
                newDirection,
                speed);
    }

    public TripSnapshot withDirection(Direction newDirection) {
        if (direction == newDirection) {
            return this;
        }
        return new TripSnapshot(
                lineId,
                lineName,
                lineMode,
                originStationName,
                destinationStationName,
                currentStationName,
                nextStationName,
                newDirection,
                speed);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TripSnapshot)) {
            return false;
        }
        TripSnapshot other = (TripSnapshot) o;
        return lineId.equals(other.lineId)
                && lineName.equals(other.lineName)
                && lineMode == other.lineMode
                && originStationName.equals(other.originStationName)
                && destinationStationName.equals(other.destinationStationName)
                && Objects.equals(currentStationName, other.currentStationName)
                && Objects.equals(nextStationName, other.nextStationName)
                && direction == other.direction
                && Double.compare(speed, other.speed) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                lineId,
                lineName,
                lineMode,
                originStationName,
                destinationStationName,
                currentStationName,
                nextStationName,
                direction,
                speed);
    }
}
