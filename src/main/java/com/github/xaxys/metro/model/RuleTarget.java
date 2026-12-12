package com.github.xaxys.metro.model;

import java.util.Locale;
import java.util.Objects;

/**
 * Single target item inside a {@link RouterRule} (spec 2.4):
 * <ul>
 *     <li>{@link Kind#EXACT}: exact station index {@code k} ({@code k >= 0})</li>
 *     <li>{@link Kind#RANGE}: closed interval {@code a-b} ({@code 0 <= a < b})</li>
 *     <li>{@link Kind#OPEN_RANGE}: open upper interval {@code a-} ({@code a >= 0}, matches {@code >= a};
 *     only allowed as the last item in a rule)</li>
 * </ul>
 */
public final class RuleTarget {

    public enum Kind {
        EXACT,
        RANGE,
        OPEN_RANGE
    }

    private final Kind kind;
    private final int min;
    private final int max;

    private RuleTarget(Kind kind, int min, int max) {
        this.kind = kind;
        this.min = min;
        this.max = max;
    }

    public static RuleTarget exact(int index) {
        if (index < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, index);
        }
        return new RuleTarget(Kind.EXACT, index, index);
    }

    public static RuleTarget range(int min, int max) {
        if (min < 0 || max < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, min < 0 ? min : max);
        }
        if (min >= max) {
            throw new MetroException(ErrorCode.RULE_INVALID_RANGE, min, max);
        }
        return new RuleTarget(Kind.RANGE, min, max);
    }

    public static RuleTarget openRange(int min) {
        if (min < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, min);
        }
        return new RuleTarget(Kind.OPEN_RANGE, min, Integer.MAX_VALUE);
    }

    public Kind kind() {
        return kind;
    }

    public boolean isExact() {
        return kind == Kind.EXACT;
    }

    public boolean isRange() {
        return kind == Kind.RANGE;
    }

    public boolean isOpenRange() {
        return kind == Kind.OPEN_RANGE;
    }

    /**
     * Lower bound (or exact value for {@link Kind#EXACT}). Always {@code >= 0}.
     */
    public int min() {
        return min;
    }

    /**
     * Upper bound for {@link Kind#RANGE}, exact value for {@link Kind#EXACT}, or
     * {@link Integer#MAX_VALUE} for {@link Kind#OPEN_RANGE}.
     */
    public int max() {
        return max;
    }

    public boolean matches(int stationIndex) {
        if (stationIndex < 0) {
            return false;
        }
        switch (kind) {
            case EXACT:
                return stationIndex == min;
            case RANGE:
                return stationIndex >= min && stationIndex <= max;
            case OPEN_RANGE:
                return stationIndex >= min;
            default:
                throw new IllegalStateException(kind.name());
        }
    }

    /**
     * Shifts this target after inserting a new station at {@code insertIndex} (spec 2.4):
     * <ul>
     *     <li>exact {@code v >= k -> v + 1}; else unchanged</li>
     *     <li>range {@code [a, b]}: {@code a >= k -> [a + 1, b + 1]}; {@code a < k <= b -> [a, b + 1]}; else unchanged</li>
     *     <li>open {@code [a, )}: {@code k <= a -> [a + 1, )}; else unchanged</li>
     * </ul>
     */
    public RuleTarget shiftOnInsert(int insertIndex) {
        if (insertIndex < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, insertIndex);
        }
        switch (kind) {
            case EXACT:
                if (min < insertIndex || min == Integer.MAX_VALUE) {
                    return this;
                }
                return exact(min + 1);
            case RANGE:
                if (insertIndex > max) {
                    return this;
                }
                int nextMin = min >= insertIndex ? min + 1 : min;
                int nextMax = max == Integer.MAX_VALUE ? Integer.MAX_VALUE : max + 1;
                if (nextMin == nextMax) {
                    return exact(nextMin);
                }
                if (nextMin == min && nextMax == max) {
                    return this;
                }
                return range(nextMin, nextMax);
            case OPEN_RANGE:
                if (insertIndex > min || min == Integer.MAX_VALUE) {
                    return this;
                }
                return openRange(min + 1);
            default:
                throw new IllegalStateException(kind.name());
        }
    }

    /**
     * Shifts this target after removing the station at {@code deleteIndex} (spec 2.4):
     * <ul>
     *     <li>exact: {@code k == v -> null} (removed); {@code v > k -> v - 1}; else unchanged</li>
     *     <li>range {@code [a, b]}: shrink/shift, collapsing width-1 interval to {@link Kind#EXACT}</li>
     *     <li>open {@code [a, )}: {@code k < a -> [a - 1, )}; else unchanged</li>
     * </ul>
     *
     * @return the shifted target, or {@code null} if this target vanished
     */
    public RuleTarget shiftOnDelete(int deleteIndex) {
        if (deleteIndex < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, deleteIndex);
        }
        switch (kind) {
            case EXACT:
                if (deleteIndex == min) {
                    return null;
                }
                return deleteIndex < min ? exact(min - 1) : this;
            case RANGE:
                if (deleteIndex > max) {
                    return this;
                }
                int newMin = deleteIndex < min ? min - 1 : min;
                int newMax = max - 1;
                if (newMin == newMax) {
                    return exact(newMin);
                }
                return range(newMin, newMax);
            case OPEN_RANGE:
                return deleteIndex < min ? openRange(min - 1) : this;
            default:
                throw new IllegalStateException(kind.name());
        }
    }

    /**
     * Renders this target using canonical syntax ({@code 3}, {@code 1-4}, {@code 9-}).
     */
    public String format() {
        switch (kind) {
            case EXACT:
                return Integer.toString(min);
            case RANGE:
                return String.format(Locale.ROOT, "%d-%d", min, max);
            case OPEN_RANGE:
                return String.format(Locale.ROOT, "%d-", min);
            default:
                throw new IllegalStateException(kind.name());
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof RuleTarget)) {
            return false;
        }
        RuleTarget other = (RuleTarget) o;
        return kind == other.kind && min == other.min && max == other.max;
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, min, max);
    }

    @Override
    public String toString() {
        return format();
    }
}
