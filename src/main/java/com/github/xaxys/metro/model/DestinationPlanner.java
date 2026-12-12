package com.github.xaxys.metro.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure domain logic for bidirectional platform destinations and launch directions (spec 2.2).
 * <p>
 * Candidate order for station index {@code i} on a line of size {@code n}:
 * <pre>
 *   mode \ bound | BOTH                    | FORWARD (+)             | BACKWARD (-)
 *   -------------|-------------------------|-------------------------|-----------------------
 *   NORMAL       | i+1..n-1 then i-1..0    | i+1..n-1                | i-1..0
 *   ONEWAY       | i+1..n-1                | i+1..n-1                | none (arrival only)
 *   LOOP         | i+1..n-1, 0..i-1        | i+1..n-1, 0..i-1        | i-1..0, n-1..i+1
 * </pre>
 * Launch direction:
 * <ul>
 *     <li>{@link PlatformBound#FORWARD} / {@link PlatformBound#BACKWARD}: always {@code platform.launchDirection()}.</li>
 *     <li>{@link PlatformBound#BOTH}: {@link LineMode#LOOP} -&gt; {@code launchDirection};
 *     {@link LineMode#NORMAL} / {@link LineMode#ONEWAY} -&gt; {@code launchDirection} if {@code destIndex > originIndex}
 *     else {@code launchDirection.opposite()}.</li>
 * </ul>
 */
public final class DestinationPlanner {

    private DestinationPlanner() {
    }

    /**
     * Ordered candidate destination indices (never includes {@code originIndex}).
     */
    public static List<Integer> candidateIndices(
            LineMode mode, PlatformBound bound, int originIndex, int stationCount) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(bound, "bound");
        if (stationCount <= 1 || originIndex < 0 || originIndex >= stationCount) {
            return Collections.emptyList();
        }
        List<Integer> result = new ArrayList<Integer>(stationCount - 1);
        switch (mode) {
            case NORMAL:
                if (bound == PlatformBound.BOTH) {
                    addIncreasing(result, originIndex + 1, stationCount - 1);
                    addDecreasing(result, originIndex - 1, 0);
                } else if (bound == PlatformBound.FORWARD) {
                    addIncreasing(result, originIndex + 1, stationCount - 1);
                } else {
                    addDecreasing(result, originIndex - 1, 0);
                }
                break;
            case ONEWAY:
                if (bound == PlatformBound.BOTH || bound == PlatformBound.FORWARD) {
                    addIncreasing(result, originIndex + 1, stationCount - 1);
                }
                // ONEWAY + BACKWARD: empty (arrival only)
                break;
            case LOOP:
                if (bound == PlatformBound.BACKWARD) {
                    addDecreasing(result, originIndex - 1, 0);
                    addDecreasing(result, stationCount - 1, originIndex + 1);
                } else {
                    // BOTH or FORWARD
                    addIncreasing(result, originIndex + 1, stationCount - 1);
                    addIncreasing(result, 0, originIndex - 1);
                }
                break;
            default:
                throw new IllegalStateException(mode.name());
        }
        return Collections.unmodifiableList(result);
    }

    private static void addIncreasing(List<Integer> out, int fromInclusive, int toInclusive) {
        for (int i = fromInclusive; i <= toInclusive; i++) {
            out.add(Integer.valueOf(i));
        }
    }

    private static void addDecreasing(List<Integer> out, int fromInclusive, int toInclusive) {
        for (int i = fromInclusive; i >= toInclusive; i--) {
            out.add(Integer.valueOf(i));
        }
    }

    /**
     * Ordered candidate destination stations for {@code originIndex} within {@code lineStations}
     * (which must be ordered by index {@code 0..n-1}).
     */
    public static List<MetroStation> candidates(
            LineMode mode, PlatformBound bound, List<MetroStation> lineStations, int originIndex) {
        Objects.requireNonNull(lineStations, "lineStations");
        List<Integer> indices = candidateIndices(mode, bound, originIndex, lineStations.size());
        if (indices.isEmpty()) {
            return Collections.emptyList();
        }
        List<MetroStation> stations = new ArrayList<MetroStation>(indices.size());
        for (Integer idx : indices) {
            stations.add(lineStations.get(idx.intValue()));
        }
        return Collections.unmodifiableList(stations);
    }

    /**
     * Returns {@code true} iff no destination candidates exist (arrival-only platform).
     */
    public static boolean isArrivalOnly(
            LineMode mode, PlatformBound bound, int originIndex, int stationCount) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(bound, "bound");
        if (stationCount <= 1 || originIndex < 0 || originIndex >= stationCount) {
            return true;
        }
        switch (mode) {
            case NORMAL:
                if (bound == PlatformBound.BOTH) {
                    return false;
                }
                if (bound == PlatformBound.FORWARD) {
                    return originIndex >= stationCount - 1;
                }
                return originIndex <= 0;
            case ONEWAY:
                if (bound == PlatformBound.BACKWARD) {
                    return true;
                }
                return originIndex >= stationCount - 1;
            case LOOP:
                return false;
            default:
                throw new IllegalStateException(mode.name());
        }
    }

    /**
     * First candidate destination, or {@code null} if arrival-only.
     */
    public static MetroStation defaultDestination(
            LineMode mode, PlatformBound bound, List<MetroStation> lineStations, int originIndex) {
        List<MetroStation> list = candidates(mode, bound, lineStations, originIndex);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * Resolves a platform's effective destination: keeps {@code selectedDestStationId} if it is still
     * a valid candidate, otherwise falls back to the default (first) candidate, or {@code null} if arrival-only.
     */
    public static MetroStation resolveDestination(
            LineMode mode,
            PlatformBound bound,
            List<MetroStation> lineStations,
            int originIndex,
            UUID selectedDestStationId) {
        List<MetroStation> list = candidates(mode, bound, lineStations, originIndex);
        if (list.isEmpty()) {
            return null;
        }
        if (selectedDestStationId != null) {
            for (MetroStation candidate : list) {
                if (candidate.id().equals(selectedDestStationId)) {
                    return candidate;
                }
            }
        }
        return list.get(0);
    }

    /**
     * Next destination in cyclic candidate order, or {@code null} if arrival-only.
     * If {@code currentSelectedId} is null or invalid, advances from the displayed default (index 0).
     */
    public static MetroStation nextDestination(
            LineMode mode,
            PlatformBound bound,
            List<MetroStation> lineStations,
            int originIndex,
            UUID currentSelectedId) {
        return cycleDestination(mode, bound, lineStations, originIndex, currentSelectedId, 1);
    }

    /**
     * Previous destination in cyclic candidate order, or {@code null} if arrival-only.
     * If {@code currentSelectedId} is null or invalid, steps back from the displayed default (index 0).
     */
    public static MetroStation previousDestination(
            LineMode mode,
            PlatformBound bound,
            List<MetroStation> lineStations,
            int originIndex,
            UUID currentSelectedId) {
        return cycleDestination(mode, bound, lineStations, originIndex, currentSelectedId, -1);
    }

    private static MetroStation cycleDestination(
            LineMode mode,
            PlatformBound bound,
            List<MetroStation> lineStations,
            int originIndex,
            UUID currentSelectedId,
            int step) {
        List<MetroStation> list = candidates(mode, bound, lineStations, originIndex);
        if (list.isEmpty()) {
            return null;
        }
        int currentPos = 0;
        if (currentSelectedId != null) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id().equals(currentSelectedId)) {
                    currentPos = i;
                    break;
                }
            }
        }
        int size = list.size();
        int nextPos = ((currentPos + step) % size + size) % size;
        return list.get(nextPos);
    }

    /**
     * Resolves the launch direction of a cart departing from a platform (spec 2.2).
     *
     * @throws MetroException with {@link ErrorCode#PLATFORM_LAUNCH_NOT_CARDINAL} if {@code platformLaunchDirection}
     *                        is not cardinal, or {@link ErrorCode#DESTINATION_NOT_CANDIDATE} if
     *                        {@code destIndex == originIndex}
     */
    public static Direction launchDirection(
            LineMode mode,
            PlatformBound bound,
            Direction platformLaunchDirection,
            int originIndex,
            int destIndex) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(bound, "bound");
        Objects.requireNonNull(platformLaunchDirection, "platformLaunchDirection");
        if (!platformLaunchDirection.isCardinal()) {
            throw new MetroException(ErrorCode.PLATFORM_LAUNCH_NOT_CARDINAL, platformLaunchDirection);
        }
        if (originIndex == destIndex) {
            throw new MetroException(ErrorCode.DESTINATION_NOT_CANDIDATE, destIndex);
        }
        if (bound == PlatformBound.FORWARD || bound == PlatformBound.BACKWARD) {
            return platformLaunchDirection;
        }
        // PlatformBound.BOTH
        if (mode == LineMode.LOOP) {
            return platformLaunchDirection;
        }
        // NORMAL or ONEWAY with BOTH
        return destIndex > originIndex ? platformLaunchDirection : platformLaunchDirection.opposite();
    }

    /**
     * Convenience overload validating that {@code destination} is a valid candidate for the platform.
     */
    public static Direction launchDirection(
            MetroLine line,
            List<MetroStation> lineStations,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination) {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(lineStations, "lineStations");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(destination, "destination");
        List<MetroStation> list = candidates(line.mode(), platform.bound(), lineStations, origin.index());
        if (list.isEmpty()) {
            throw new MetroException(ErrorCode.ARRIVAL_ONLY);
        }
        boolean found = false;
        for (MetroStation candidate : list) {
            if (candidate.id().equals(destination.id())) {
                found = true;
                break;
            }
        }
        if (!found) {
            throw new MetroException(ErrorCode.DESTINATION_NOT_CANDIDATE, destination.name());
        }
        return launchDirection(
                line.mode(), platform.bound(), platform.launchDirection(), origin.index(), destination.index());
    }
}
