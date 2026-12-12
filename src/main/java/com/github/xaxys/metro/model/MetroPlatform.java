package com.github.xaxys.metro.model;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable platform belonging to a {@link MetroStation} (spec 2.1).
 * <p>
 * {@code tagNumber} is 1-based and displayed as {@code P1}, {@code P2}, ... (lowest free number reused).
 * {@code signFacing} may be {@code null} on migrated legacy platforms until resolved lazily from the world.
 * {@code launchDirection} is always cardinal ({@code N, S, E, W}).
 */
public final class MetroPlatform {

    private final UUID id;
    private final UUID stationId;
    private final int tagNumber;
    private final BlockPos signPos;
    private final Direction signFacing;
    private final Direction launchDirection;
    private final PlatformBound bound;
    private final UUID selectedDestStationId;

    public MetroPlatform(
            UUID id,
            UUID stationId,
            int tagNumber,
            BlockPos signPos,
            Direction signFacing,
            Direction launchDirection,
            PlatformBound bound,
            UUID selectedDestStationId) {
        this.id = Objects.requireNonNull(id, "id");
        this.stationId = Objects.requireNonNull(stationId, "stationId");
        this.signPos = Objects.requireNonNull(signPos, "signPos");
        this.launchDirection = Objects.requireNonNull(launchDirection, "launchDirection");
        this.bound = Objects.requireNonNull(bound, "bound");
        if (tagNumber < 1) {
            throw new MetroException(ErrorCode.PLATFORM_TAG_INVALID, tagNumber);
        }
        if (signFacing != null && signFacing.isSloped()) {
            throw new MetroException(ErrorCode.PLATFORM_FACING_SLOPED, signFacing);
        }
        if (!launchDirection.isCardinal()) {
            throw new MetroException(ErrorCode.PLATFORM_LAUNCH_NOT_CARDINAL, launchDirection);
        }
        this.tagNumber = tagNumber;
        this.signFacing = signFacing;
        this.selectedDestStationId = selectedDestStationId;
    }

    public UUID id() {
        return id;
    }

    public UUID stationId() {
        return stationId;
    }

    public int tagNumber() {
        return tagNumber;
    }

    /**
     * Display tag such as {@code P1}, {@code P2}.
     */
    public String tag() {
        return formatTag(tagNumber);
    }

    public static String formatTag(int tagNumber) {
        return String.format(Locale.ROOT, "P%d", tagNumber);
    }

    /**
     * Parses a platform tag such as {@code P1} or {@code p2}; returns {@code -1} if invalid.
     */
    public static int parseTagNumber(String raw) {
        if (raw == null) {
            return -1;
        }
        String s = raw.trim();
        if (s.length() < 2) {
            return -1;
        }
        char prefix = s.charAt(0);
        if (prefix != 'P' && prefix != 'p') {
            return -1;
        }
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        try {
            int n = Integer.parseInt(s.substring(1));
            return n >= 1 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public BlockPos signPos() {
        return signPos;
    }

    /**
     * Rail block directly below the platform sign ({@code signPos - 1 Y}).
     */
    public BlockPos railPos() {
        return signPos.down(1);
    }

    /**
     * Facing of the sign block, or {@code null} if unresolved (e.g. freshly migrated legacy data).
     */
    public Direction signFacing() {
        return signFacing;
    }

    public Direction launchDirection() {
        return launchDirection;
    }

    public PlatformBound bound() {
        return bound;
    }

    /**
     * Persisted destination station id, or {@code null} when none selected / arrival-only.
     */
    public UUID selectedDestStationId() {
        return selectedDestStationId;
    }

    public MetroPlatform withTagNumber(int newTagNumber) {
        if (newTagNumber == tagNumber) {
            return this;
        }
        return new MetroPlatform(
                id, stationId, newTagNumber, signPos, signFacing, launchDirection, bound, selectedDestStationId);
    }

    public MetroPlatform withSignFacing(Direction newSignFacing) {
        if (signFacing == newSignFacing) {
            return this;
        }
        return new MetroPlatform(
                id, stationId, tagNumber, signPos, newSignFacing, launchDirection, bound, selectedDestStationId);
    }

    public MetroPlatform withLaunchDirection(Direction newLaunchDirection) {
        if (launchDirection == newLaunchDirection) {
            return this;
        }
        return new MetroPlatform(
                id, stationId, tagNumber, signPos, signFacing, newLaunchDirection, bound, selectedDestStationId);
    }

    public MetroPlatform withBound(PlatformBound newBound) {
        if (bound == newBound) {
            return this;
        }
        return new MetroPlatform(
                id, stationId, tagNumber, signPos, signFacing, launchDirection, newBound, selectedDestStationId);
    }

    public MetroPlatform withSelectedDestStationId(UUID newSelectedDestStationId) {
        if (Objects.equals(selectedDestStationId, newSelectedDestStationId)) {
            return this;
        }
        return new MetroPlatform(
                id, stationId, tagNumber, signPos, signFacing, launchDirection, bound, newSelectedDestStationId);
    }

    /**
     * Parses line 2 of a {@code [Metro]} platform sign: {@code <index><dir><bound>}
     * (e.g. {@code 1E}, {@code 1E+}, {@code 1W-}, {@code W-}).
     */
    public static SignCode parseSignCode(String raw) {
        if (raw == null) {
            throw new MetroException(ErrorCode.PLATFORM_CODE_INVALID, raw);
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new MetroException(ErrorCode.PLATFORM_CODE_INVALID, raw);
        }
        PlatformBound bound = PlatformBound.BOTH;
        String rest = trimmed;
        char last = trimmed.charAt(trimmed.length() - 1);
        if (last == '+') {
            bound = PlatformBound.FORWARD;
            rest = trimmed.substring(0, trimmed.length() - 1);
        } else if (last == '-') {
            bound = PlatformBound.BACKWARD;
            rest = trimmed.substring(0, trimmed.length() - 1);
        }
        if (rest.isEmpty()) {
            throw new MetroException(ErrorCode.PLATFORM_CODE_INVALID, raw);
        }
        String dirPart = rest.substring(rest.length() - 1);
        Direction dir = Direction.parseCardinalShort(dirPart);
        if (dir == null) {
            throw new MetroException(ErrorCode.PLATFORM_CODE_INVALID, raw);
        }
        String indexPart = rest.substring(0, rest.length() - 1);
        Integer index = null;
        if (!indexPart.isEmpty()) {
            for (int i = 0; i < indexPart.length(); i++) {
                char c = indexPart.charAt(i);
                if (c < '0' || c > '9') {
                    throw new MetroException(ErrorCode.PLATFORM_CODE_INVALID, raw);
                }
            }
            try {
                index = Integer.valueOf(Integer.parseInt(indexPart));
            } catch (NumberFormatException e) {
                throw new MetroException(ErrorCode.PLATFORM_CODE_INVALID, raw);
            }
        }
        return new SignCode(index, dir, bound);
    }

    /**
     * Parsed representation of line 2 of a platform sign ({@code <index><dir><bound>}).
     */
    public static final class SignCode {
        private final Integer index;
        private final Direction launchDirection;
        private final PlatformBound bound;

        public SignCode(Integer index, Direction launchDirection, PlatformBound bound) {
            this.index = index;
            this.launchDirection = Objects.requireNonNull(launchDirection, "launchDirection");
            this.bound = Objects.requireNonNull(bound, "bound");
        }

        /**
         * Requested station index, or {@code null} when omitted on the sign.
         */
        public Integer index() {
            return index;
        }

        public Direction launchDirection() {
            return launchDirection;
        }

        public PlatformBound bound() {
            return bound;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof SignCode)) {
                return false;
            }
            SignCode other = (SignCode) o;
            return Objects.equals(index, other.index)
                    && launchDirection == other.launchDirection
                    && bound == other.bound;
        }

        @Override
        public int hashCode() {
            return Objects.hash(index, launchDirection, bound);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MetroPlatform)) {
            return false;
        }
        MetroPlatform other = (MetroPlatform) o;
        return id.equals(other.id)
                && stationId.equals(other.stationId)
                && tagNumber == other.tagNumber
                && signPos.equals(other.signPos)
                && signFacing == other.signFacing
                && launchDirection == other.launchDirection
                && bound == other.bound
                && Objects.equals(selectedDestStationId, other.selectedDestStationId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, stationId, tagNumber, signPos, signFacing, launchDirection, bound, selectedDestStationId);
    }

    @Override
    public String toString() {
        return String.format(
                "MetroPlatform{id=%s, station=%s, tag=%s, signPos=%s, facing=%s, launch=%s, bound=%s, dest=%s}",
                id, stationId, tag(), signPos, signFacing, launchDirection, bound, selectedDestStationId);
    }
}
