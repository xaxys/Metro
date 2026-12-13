package com.github.xaxys.metro.model;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable metro line. The registry swaps instances on change ({@code withX} copy methods).
 * <p>
 * The constructor only checks structural invariants (non-null, finite positive speed, non-negative
 * fare override); user input must additionally pass {@link NameRules#checkLineName(String)} and
 * {@link #checkSpeed(double, double)}.
 */
public final class MetroLine {

    public static final double DEFAULT_SPEED = 0.4;
    public static final double MIN_SPEED = 0.1;
    public static final double DEFAULT_MAX_SPEED = 2.0;
    public static final int MAX_FARE_SCALE = 4;
    public static final BigDecimal MAX_FARE_OVERRIDE = BigDecimal.valueOf(1_000_000_000L);
    private static final int MAX_FARE_TEXT_LENGTH = 32;

    private final UUID id;
    private final String name;
    private final LineMode mode;
    private final double speed;
    private final UUID creatorUuid;
    private final Set<UUID> managers;
    private final BigDecimal fareOverride;
    private final boolean publicLine;

    public MetroLine(UUID id, String name, LineMode mode, double speed, UUID creatorUuid) {
        this(id, name, mode, speed, creatorUuid, Collections.<UUID>emptySet(), null, creatorUuid == null);
    }

    public MetroLine(
            UUID id,
            String name,
            LineMode mode,
            double speed,
            UUID creatorUuid,
            Set<UUID> managers,
            BigDecimal fareOverride,
            boolean publicLine) {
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
        this.managers = copyManagers(managers);
        this.fareOverride = normalizeFareOverride(fareOverride);
        this.publicLine = publicLine;
    }

    private static Set<UUID> copyManagers(Set<UUID> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptySet();
        }
        Set<UUID> copy = new LinkedHashSet<UUID>(raw.size());
        for (UUID managerId : raw) {
            copy.add(Objects.requireNonNull(managerId, "manager"));
        }
        return Collections.unmodifiableSet(copy);
    }

    private static BigDecimal normalizeFareOverride(BigDecimal raw) {
        if (raw == null) {
            return null;
        }
        if (raw.signum() < 0) {
            throw new IllegalArgumentException("fareOverride must be non-negative: " + raw);
        }
        if (raw.signum() == 0) {
            return BigDecimal.ZERO;
        }
        if (raw.compareTo(MAX_FARE_OVERRIDE) > 0) {
            throw new IllegalArgumentException("fareOverride exceeds maximum: " + raw);
        }
        BigDecimal stripped = raw.stripTrailingZeros();
        if (stripped.scale() > MAX_FARE_SCALE) {
            throw new IllegalArgumentException(
                    "fareOverride exceeds maximum decimal scale (" + MAX_FARE_SCALE + "): " + raw);
        }
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0);
        }
        return stripped;
    }

    /**
     * Returns {@code true} when {@code raw} is a valid non-negative fare override within
     * {@code [0, MAX_FARE_OVERRIDE]} and at most {@value #MAX_FARE_SCALE} significant decimal
     * places (evaluated in O(1) without calling {@link BigDecimal#toPlainString()}).
     */
    public static boolean isValidFareOverride(BigDecimal raw) {
        if (raw == null || raw.signum() < 0) {
            return false;
        }
        if (raw.signum() == 0) {
            return true;
        }
        if (raw.compareTo(MAX_FARE_OVERRIDE) > 0) {
            return false;
        }
        return raw.stripTrailingZeros().scale() <= MAX_FARE_SCALE;
    }

    /**
     * Strictly parses a plain non-negative decimal fare override string (ASCII digits and at most
     * one decimal point, no scientific notation, max {@value #MAX_FARE_SCALE} significant decimal
     * places, value in {@code [0, MAX_FARE_OVERRIDE]}).
     *
     * @throws IllegalArgumentException if the text is malformed or out of bounds
     */
    public static BigDecimal parseFareOverride(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("fareOverride text is null");
        }
        String trimmed = raw.trim();
        int len = trimmed.length();
        if (len == 0 || len > MAX_FARE_TEXT_LENGTH) {
            throw new IllegalArgumentException("Invalid fareOverride text length: " + raw);
        }
        boolean seenDot = false;
        boolean seenDigit = false;
        for (int i = 0; i < len; i++) {
            char c = trimmed.charAt(i);
            if (c >= '0' && c <= '9') {
                seenDigit = true;
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else {
                throw new IllegalArgumentException("Invalid plain decimal fareOverride: " + raw);
            }
        }
        if (!seenDigit) {
            throw new IllegalArgumentException("Invalid plain decimal fareOverride: " + raw);
        }
        return normalizeFareOverride(new BigDecimal(trimmed));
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

    /**
     * Unmodifiable set of collaborator/manager player UUIDs permitted to edit and manage this line.
     */
    public Set<UUID> managers() {
        return managers;
    }

    public boolean isManager(UUID playerId) {
        return playerId != null && managers.contains(playerId);
    }

    /**
     * Per-line unit fare override (non-negative), or {@code null} to inherit config pricing.
     */
    public BigDecimal fareOverride() {
        return fareOverride;
    }

    /**
     * Whether this line is marked public (revenue goes to the server rather than the creator).
     */
    public boolean publicLine() {
        return publicLine;
    }

    public MetroLine withName(String newName) {
        return new MetroLine(id, newName, mode, speed, creatorUuid, managers, fareOverride, publicLine);
    }

    public MetroLine withMode(LineMode newMode) {
        return new MetroLine(id, name, newMode, speed, creatorUuid, managers, fareOverride, publicLine);
    }

    public MetroLine withSpeed(double newSpeed) {
        return new MetroLine(id, name, mode, newSpeed, creatorUuid, managers, fareOverride, publicLine);
    }

    public MetroLine withCreator(UUID newCreator) {
        return new MetroLine(id, name, mode, speed, newCreator, managers, fareOverride, publicLine);
    }

    public MetroLine withManagers(Set<UUID> newManagers) {
        return new MetroLine(id, name, mode, speed, creatorUuid, newManagers, fareOverride, publicLine);
    }

    public MetroLine withAddedManager(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        if (managers.contains(playerId)) {
            return this;
        }
        Set<UUID> next = new LinkedHashSet<UUID>(managers.size() + 1);
        next.addAll(managers);
        next.add(playerId);
        return new MetroLine(id, name, mode, speed, creatorUuid, next, fareOverride, publicLine);
    }

    public MetroLine withRemovedManager(UUID playerId) {
        if (playerId == null || !managers.contains(playerId)) {
            return this;
        }
        Set<UUID> next = new LinkedHashSet<UUID>(managers.size());
        for (UUID existing : managers) {
            if (!existing.equals(playerId)) {
                next.add(existing);
            }
        }
        return new MetroLine(id, name, mode, speed, creatorUuid, next, fareOverride, publicLine);
    }

    public MetroLine withFareOverride(BigDecimal newFareOverride) {
        BigDecimal normalized = normalizeFareOverride(newFareOverride);
        if (Objects.equals(fareOverride, normalized)) {
            return this;
        }
        return new MetroLine(id, name, mode, speed, creatorUuid, managers, normalized, publicLine);
    }

    public MetroLine withPublicLine(boolean newPublicLine) {
        if (publicLine == newPublicLine) {
            return this;
        }
        return new MetroLine(id, name, mode, speed, creatorUuid, managers, fareOverride, newPublicLine);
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
                && Objects.equals(creatorUuid, other.creatorUuid)
                && managers.equals(other.managers)
                && Objects.equals(fareOverride, other.fareOverride)
                && publicLine == other.publicLine;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, mode, speed, creatorUuid, managers, fareOverride, Boolean.valueOf(publicLine));
    }

    @Override
    public String toString() {
        return String.format(
                "MetroLine{id=%s, name=%s, mode=%s, speed=%s, creator=%s, managers=%d, fare=%s, public=%s}",
                id, name, mode, speed, creatorUuid, Integer.valueOf(managers.size()), fareOverride, Boolean.valueOf(publicLine));
    }
}
